/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

#include "rime_engine.h"
#include "../stderrlog.h"

#include <atomic>
#include <cstdint>
#include <string_view>
#include <utility>

// RimeTraits::min_log_level maps to this glog flag in the four pinned
// archives. setup() runs only once, including across engine restarts.
namespace fLI { extern std::int32_t FLAGS_minloglevel; }

namespace fuyao {
namespace {

using Outcome = RimeDeploymentOutcome;
std::atomic<Outcome> deployment{Outcome::Pending};
RimeApi *engine = nullptr;
RimeSessionId active = 0;
std::string client;
std::string user;
std::string shared;
bool verboseLog;
bool setupDone;

// librime may deliver these notifications on its maintenance thread.
void notify(void *, RimeSessionId, const char *type, const char *value) {
    if (!type || !value || std::string_view(type) != "deploy") return;
    if (std::string_view(value) == "failure") {
        deployment.store(Outcome::Failed);
    } else if (std::string_view(value) == "success") {
        auto expected = Outcome::Pending;
        deployment.compare_exchange_strong(expected, Outcome::Success);
    }
}

void initialize(bool full) {
    RIME_STRUCT(RimeTraits, traits);
    traits.user_data_dir = user.c_str();
    traits.shared_data_dir = shared.c_str();
    traits.distribution_name = "Fuyao Keyboard";
    traits.distribution_code_name = "fuyao-keyboard";
    traits.distribution_version = FUYAO_VERSION;
    traits.app_name = "rime.fuyao-keyboard";
    traits.log_dir = "";
    traits.min_log_level = verboseLog ? 0 : 2;
    auto *rime = rime_get_api();
    if (!setupDone) {
        rime->setup(&traits);
        setupDone = true;
    }
    rime->initialize(&traits);
    engine = rime;
    engine->set_notification_handler(notify, nullptr);
    clearOutcome();
    if (!engine->start_maintenance(full)) {
        auto expected = Outcome::Pending;
        deployment.compare_exchange_strong(expected, full ? Outcome::Failed : Outcome::NoChanges);
    }
}

} // namespace

RimeApi *api() { return engine; }

void setLogRule(bool verbose) {
    verboseLog = verbose;
    if (setupDone) fLI::FLAGS_minloglevel = verbose ? 0 : 2;
}

bool start(std::string userDir, std::string sharedDir, bool verbose, bool full) {
    if (engine) return true;
    stderrlog::start();
    user = std::move(userDir);
    shared = std::move(sharedDir);
    setLogRule(verbose);
    initialize(full);
    // Startup runs on the engine thread. Publishing READY before maintenance finishes
    // turns the first strokes into unhandled keys and leaks raw Pinyin to the editor.
    engine->join_maintenance_thread();
    if (outcome() == Outcome::Failed) {
        stop();
        return false;
    }
    return true;
}

void stop() {
    if (!engine) return;
    engine->join_maintenance_thread();
    releaseSession();
    engine->set_notification_handler(nullptr, nullptr);
    engine->finalize();
    engine = nullptr;
}

void deploy(bool full) {
    if (!engine || engine->is_maintenance_mode()) {
        deployment.store(Outcome::Failed);
        return;
    }
    // Reload the module registry as well as the schema, including user Lua changes.
    stop();
    initialize(full);
}

void sync() {
    if (!engine || engine->is_maintenance_mode()) {
        deployment.store(Outcome::Failed);
        return;
    }
    releaseSession();
    clearOutcome();
    if (!engine->sync_user_data()) deployment.store(Outcome::Failed);
}

void clearOutcome() { deployment.store(Outcome::Pending); }

RimeDeploymentOutcome outcome() { return deployment.load(); }

RimeSessionId session() {
    if (!engine || engine->is_maintenance_mode()) return 0;
    if (active && engine->find_session(active)) return active;
    active = engine->create_session();
    if (active) {
        engine->set_property(active, "client_app", client.c_str());
        engine->set_option(active, "fuyao_host_conversion", true);
    }
    return active;
}

void releaseSession() {
    if (active && engine) engine->destroy_session(active);
    active = 0;
}

void setClient(std::string packageName) {
    client = std::move(packageName);
    if (active && engine && !engine->is_maintenance_mode()) {
        engine->set_property(active, "client_app", client.c_str());
    }
}

} // namespace fuyao
