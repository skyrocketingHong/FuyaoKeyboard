/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

#include "deployment_outcome.h"

#include <rime_api.h>

#include <atomic>
#include <mutex>
#include <string_view>

namespace {

std::atomic outcome{RimeDeploymentOutcome::Pending};
bool workspaceBusy;
RimeApi *realApi;
std::mutex handlerMutex;
RimeNotificationHandler originalHandler;
void *originalContext;

void notify(void *, RimeSessionId session, const char *type, const char *value) {
    if (std::string_view(type) == "deploy") {
        if (std::string_view(value) == "failure") {
            outcome.store(RimeDeploymentOutcome::Failed);
        } else if (std::string_view(value) == "success") {
            auto expected = RimeDeploymentOutcome::Pending;
            outcome.compare_exchange_strong(expected, RimeDeploymentOutcome::Success);
        }
    }

    RimeNotificationHandler handler;
    void *context;
    {
        std::lock_guard<std::mutex> lock(handlerMutex);
        handler = originalHandler;
        context = originalContext;
    }
    if (handler) handler(context, session, type, value);
}

void setNotificationHandler(RimeNotificationHandler handler, void *context) {
    {
        std::lock_guard<std::mutex> lock(handlerMutex);
        originalHandler = handler;
        originalContext = context;
    }
    realApi->set_notification_handler(handler ? notify : nullptr, nullptr);
}

Bool startMaintenance(Bool fullCheck) {
    outcome.store(RimeDeploymentOutcome::Pending);
    const Bool started = realApi->start_maintenance(fullCheck);
    if (!started) {
        auto expected = RimeDeploymentOutcome::Pending;
        outcome.compare_exchange_strong(
                expected, fullCheck ? RimeDeploymentOutcome::Failed : RimeDeploymentOutcome::NoChanges);
    }
    return started;
}

Bool syncUserData() {
    return workspaceBusy ? False : realApi->sync_user_data();
}

} // namespace

extern "C" RimeApi *__real_rime_get_api();

// Only calls linked into the addon see the proxy. librime retains its API and
// fcitx5-rime still owns its lifecycle and receives every original notification.
extern "C" RimeApi *__wrap_rime_get_api() {
    static RimeApi api = [] {
        realApi = __real_rime_get_api();
        auto proxy = *realApi;
        proxy.set_notification_handler = setNotificationHandler;
        proxy.start_maintenance = startMaintenance;
        proxy.sync_user_data = syncUserData;
        return proxy;
    }();
    return &api;
}

extern "C" __attribute__((visibility("default"))) void fuyao_rime_clear_deployment_outcome() {
    outcome.store(RimeDeploymentOutcome::Pending);
}

extern "C" __attribute__((visibility("default"))) RimeDeploymentOutcome fuyao_rime_deployment_outcome() {
    return outcome.load();
}

extern "C" __attribute__((visibility("default"))) void fuyao_rime_set_workspace_busy(bool busy) {
    workspaceBusy = busy;
}
