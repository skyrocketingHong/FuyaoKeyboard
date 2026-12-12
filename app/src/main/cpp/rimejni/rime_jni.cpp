/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

#include <jni.h>

#include <dlfcn.h>
#include <unistd.h>

#include <rime_api.h>
#include <rime_levers_api.h>
#include <fcitx-utils/utf8.h>

#include <android/log.h>

#include <algorithm>
#include <array>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <string_view>
#include <vector>

#include "../fcitxinstance.h"
#include "../jni-utils.h"
#include "../rime/deployment_outcome.h"
#include "../stderrlog.h"

namespace {

constexpr char kLogTag[] = "rime-native";

constexpr size_t kPathBufferSize = 4096;
constexpr size_t kStringBufferSize = 64 * 1024;

// Guards against runaway recursion, e.g. a map with an empty key.
constexpr int kMaxConfigDepth = 128;

using RimeApiFn = rime_api_t *(*)();

// The on-demand addon is unloaded when fcitx restarts, so resolve its current API.
// Every function in this file is called on the fcitx thread only.
RimeApi *rimeApi() {
    const auto getApi = reinterpret_cast<RimeApiFn>(dlsym(RTLD_DEFAULT, "rime_get_api"));
    return getApi ? getApi() : nullptr;
}

RimeLeversApi *leversApi(RimeApi *api) {
    if (!RIME_API_AVAILABLE(api, find_module)) {
        return nullptr;
    }
    RimeModule *module = api->find_module("levers");
    if (!module || !RIME_STRUCT_HAS_MEMBER(*module, module->get_api) || !module->get_api) {
        return nullptr;
    }
    return reinterpret_cast<RimeLeversApi *>(module->get_api());
}

void logFailure(const char *name, const char *what) {
    __android_log_print(ANDROID_LOG_ERROR, kLogTag, "%s failed: %s", name, what);
}

// Exceptions must not cross the JNI boundary: log them and hand back `neutral` instead.
template<typename T, typename Body>
T rimeGuard(const char *name, T neutral, Body body) {
    try {
        return body();
    } catch (const std::exception &e) {
        logFailure(name, e.what());
    } catch (...) {
        logFailure(name, "unknown error");
    }
    return neutral;
}

template<typename Body>
void rimeGuard(const char *name, Body body) {
    try {
        body();
    } catch (const std::exception &e) {
        logFailure(name, e.what());
    } catch (...) {
        logFailure(name, "unknown error");
    }
}

// ---------------------------------------------------------------- JNI helpers

std::string toStd(JNIEnv *env, jstring string) {
    if (!string) {
        return {};
    }
    const char *chars = env->GetStringUTFChars(string, nullptr);
    if (!chars) {
        return {};
    }
    std::string result(chars);
    env->ReleaseStringUTFChars(string, chars);
    return result;
}

// JNI's modified UTF-8 does not accept the four-byte sequences emitted by librime.
jstring fromUtf8(JNIEnv *env, std::string_view text) {
    std::u16string result;
    result.reserve(text.size());
    const auto end = text.end();
    for (auto i = text.begin(); i != end;) {
        uint32_t code;
        const auto next = fcitx::utf8::getNextChar(i, end, &code);
        i = next == i ? i + 1 : next;
        if (!fcitx::utf8::UCS4IsValid(code)) {
            result.push_back(u'\uFFFD');
        } else if (code <= 0xFFFF) {
            result.push_back(static_cast<char16_t>(code));
        } else {
            code -= 0x10000;
            result.push_back(static_cast<char16_t>(0xD800 + (code >> 10)));
            result.push_back(static_cast<char16_t>(0xDC00 + (code & 0x3FF)));
        }
    }
    return env->NewString(reinterpret_cast<const jchar *>(result.data()),
                          static_cast<jsize>(result.size()));
}

jobjectArray newStringArray(JNIEnv *env, jsize size) {
    return env->NewObjectArray(size, GlobalRef->String, nullptr);
}

jobjectArray newStringRows(JNIEnv *env, jsize size) {
    auto rowClass = JRef<jclass>(env, env->FindClass("[Ljava/lang/String;"));
    return rowClass ? env->NewObjectArray(size, rowClass, nullptr) : nullptr;
}

// The local references are released as soon as the array owns the strings,
// so that a large result cannot overflow the local reference table.
template<size_t N>
void setStringRow(JNIEnv *env, jobjectArray rows, jsize index, const std::array<std::string, N> &values) {
    auto row = JRef<jobjectArray>(env, newStringArray(env, static_cast<jsize>(N)));
    if (!row) {
        return;
    }
    for (size_t i = 0; i < N; i++) {
        auto value = JRef<jstring>(env, fromUtf8(env, values[i]));
        if (env->ExceptionCheck()) {
            return;
        }
        env->SetObjectArrayElement(row, static_cast<jsize>(i), value);
    }
    env->SetObjectArrayElement(rows, index, row);
}

// Returns false when a Java exception is pending.
template<size_t N>
bool setStringRows(JNIEnv *env, jobjectArray rows, const std::vector<std::array<std::string, N>> &values) {
    for (size_t i = 0; i < values.size(); i++) {
        setStringRow(env, rows, static_cast<jsize>(i), values[i]);
        if (env->ExceptionCheck()) {
            return false;
        }
    }
    return true;
}

// ------------------------------------------------------------ librime guards

// SwitcherSettings derives from CustomSettings; the C API only knows the base type.
RimeCustomSettings *asCustom(RimeSwitcherSettings *settings) {
    return reinterpret_cast<RimeCustomSettings *>(settings);
}

struct ConfigGuard {
    RimeApi *api;
    RimeConfig config{nullptr};

    ~ConfigGuard() {
        if (RIME_API_AVAILABLE(api, config_close)) {
            api->config_close(&config);
        }
    }
};

struct ConfigIteratorGuard {
    RimeApi *api;
    RimeConfigIterator *iterator;

    ~ConfigIteratorGuard() {
        if (RIME_API_AVAILABLE(api, config_end)) {
            api->config_end(iterator);
        }
    }
};

struct SessionGuard {
    RimeApi *api;
    RimeSessionId session;

    ~SessionGuard() {
        api->destroy_session(session);
    }
};

struct SwitcherSettingsGuard {
    RimeLeversApi *levers;
    RimeSwitcherSettings *settings;

    ~SwitcherSettingsGuard() {
        if (RIME_API_AVAILABLE(levers, custom_settings_destroy)) {
            levers->custom_settings_destroy(asCustom(settings));
        }
    }
};

// ---------------------------------------------------------------- directories

// The get_*_data_dir_s functions use strncpy() without terminating, hence one spare byte.
std::string readSecureDir(void (*getter)(char *, size_t)) {
    std::array<char, kPathBufferSize + 1> buffer{};
    if (getter) {
        getter(buffer.data(), kPathBufferSize);
    }
    return buffer.data();
}

bool isUserSchema(const std::string &userDir, const char *schemaId) {
    const std::string file = userDir + "/" + schemaId + ".schema.yaml";
    return access(file.c_str(), F_OK) == 0;
}

// ------------------------------------------------------------------ switcher

// Opens and loads the switcher settings; nullptr when they cannot be created.
RimeSwitcherSettings *openSwitcherSettings(RimeLeversApi *levers) {
    if (!RIME_API_AVAILABLE(levers, switcher_settings_init)) {
        return nullptr;
    }
    auto *settings = levers->switcher_settings_init();
    if (!settings) {
        return nullptr;
    }
    // Load() reports a missing default.custom.yaml as a failure while it still
    // fills the schema lists, so its result is of no interest here.
    if (RIME_API_AVAILABLE(levers, load_settings)) {
        levers->load_settings(asCustom(settings));
    }
    return settings;
}

// [version, author, description] of a schema.
std::array<std::string, 3> schemaDetails(
        RimeApi *api, RimeLeversApi *levers, const RimeSchemaListItem &item) {
    std::array<std::string, 3> details{};
    ConfigGuard guard{api};
    if (RIME_API_AVAILABLE(api, schema_open) && api->schema_open(item.schema_id, &guard.config)) {
        if (RIME_API_AVAILABLE(api, config_get_cstring)) {
            static const char *const keys[] = {
                    "schema/version", "schema/author", "schema/description"};
            for (size_t i = 0; i < 3; i++) {
                if (const char *value = api->config_get_cstring(&guard.config, keys[i])) {
                    details[i] = value;
                }
            }
        }
    }
    // schema_open() only sees deployed files and cannot read a list-typed
    // `author`, which most schemas use. The switcher settings read the source
    // file directly, so they fill in what is still missing.
    if (item.reserved && levers) {
        auto *info = reinterpret_cast<RimeSchemaInfo *>(item.reserved);
        const auto fromLevers = [&details](size_t index, const char *value) {
            if (details[index].empty() && value) {
                details[index] = value;
            }
        };
        if (RIME_API_AVAILABLE(levers, get_schema_version)) {
            fromLevers(0, levers->get_schema_version(info));
        }
        if (RIME_API_AVAILABLE(levers, get_schema_author)) {
            fromLevers(1, levers->get_schema_author(info));
        }
        if (RIME_API_AVAILABLE(levers, get_schema_description)) {
            fromLevers(2, levers->get_schema_description(info));
        }
    }
    return details;
}

// -------------------------------------------------------------- config leaves

char asciiLower(char c) {
    return c >= 'A' && c <= 'Z' ? static_cast<char>(c - 'A' + 'a') : c;
}

// `lowercase` must already be lowercase ASCII.
bool equalsIgnoreCase(const std::string &text, const char *lowercase) {
    const size_t length = std::strlen(lowercase);
    if (text.size() != length) {
        return false;
    }
    for (size_t i = 0; i < length; i++) {
        if (asciiLower(text[i]) != lowercase[i]) {
            return false;
        }
    }
    return true;
}

// [begin, end) is a non-empty run of ASCII digits.
bool isDigits(const char *begin, const char *end) {
    return begin != end && std::all_of(begin, end, [](char c) {
        return c >= '0' && c <= '9';
    });
}

bool isHexDigits(const char *begin, const char *end) {
    return begin != end && std::all_of(begin, end, [](char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    });
}

// librime stores every scalar as text and reads an int with std::stoi(), which
// accepts any leading number ("1.5" -> 1, "0.26" -> 0). Only a complete literal
// is reported as an int here, so that doubles and strings keep their value.
bool isIntLiteral(const std::string &text) {
    const char *begin = text.data();
    const char *end = begin + text.size();
    if (end - begin > 2 && begin[0] == '0' && begin[1] == 'x') {
        // hexadecimal, as recognized by librime
        return isHexDigits(begin + 2, end);
    }
    if (begin != end && (*begin == '+' || *begin == '-')) {
        ++begin;
    }
    return isDigits(begin, end);
}

// sign? ( digits [ '.' digits? ] | '.' digits ) ( 'e' sign? digits )?
bool isDoubleLiteral(const std::string &text) {
    const char *p = text.data();
    const char *end = p + text.size();
    if (p != end && (*p == '+' || *p == '-')) {
        ++p;
    }
    const char *integerBegin = p;
    while (p != end && *p >= '0' && *p <= '9') {
        ++p;
    }
    const size_t integerDigits = static_cast<size_t>(p - integerBegin);
    size_t fractionDigits = 0;
    if (p != end && *p == '.') {
        ++p;
        const char *fractionBegin = p;
        while (p != end && *p >= '0' && *p <= '9') {
            ++p;
        }
        fractionDigits = static_cast<size_t>(p - fractionBegin);
    }
    if (integerDigits == 0 && fractionDigits == 0) {
        return false;
    }
    if (p != end && (*p == 'e' || *p == 'E')) {
        ++p;
        if (p != end && (*p == '+' || *p == '-')) {
            ++p;
        }
        const char *exponentBegin = p;
        while (p != end && *p >= '0' && *p <= '9') {
            ++p;
        }
        if (p == exponentBegin) {
            return false;
        }
    }
    return p == end;
}

std::string formatDouble(double value) {
    char buffer[32];
    // the shortest representation that still round-trips
    for (int precision = 15; precision <= 17; precision++) {
        std::snprintf(buffer, sizeof(buffer), "%.*g", precision, value);
        if (std::strtod(buffer, nullptr) == value) {
            break;
        }
    }
    return buffer;
}

// [path, type, value] of a leaf, which is any node that iterates neither as a map nor as a list.
std::array<std::string, 3> readLeaf(
        RimeApi *api, RimeConfig *config, const std::string &path, std::vector<char> &buffer) {
    const char *key = path.c_str();
    if (!RIME_API_AVAILABLE(api, config_get_string) ||
        !api->config_get_string(config, key, buffer.data(), kStringBufferSize)) {
        // not a scalar: null, or a key that cannot be written as a path
        return {path, "null", ""};
    }
    // Every scalar is stored as text and librime converts it loosely, so the
    // text decides the type; the typed accessors only supply the value.
    const std::string text(buffer.data());
    Bool boolean = False;
    if (equalsIgnoreCase(text, "true") || equalsIgnoreCase(text, "false")) {
        if (RIME_API_AVAILABLE(api, config_get_bool) && api->config_get_bool(config, key, &boolean)) {
            return {path, "bool", boolean ? "true" : "false"};
        }
    }
    int integer = 0;
    if (isIntLiteral(text) && RIME_API_AVAILABLE(api, config_get_int) &&
        api->config_get_int(config, key, &integer)) {
        return {path, "int", std::to_string(integer)};
    }
    double number = 0;
    if (isDoubleLiteral(text) && RIME_API_AVAILABLE(api, config_get_double) &&
        api->config_get_double(config, key, &number)) {
        return {path, "double", formatDouble(number)};
    }
    return {path, "string", text};
}

// Depth-first walk of a config.
void appendLeaves(
        RimeApi *api, RimeConfig *config, std::vector<std::array<std::string, 3>> &leaves,
        std::vector<char> &buffer, const std::string &path, int depth) {
    if (depth > kMaxConfigDepth) {
        return;
    }
    RimeConfigIterator iterator{};
    if (RIME_API_AVAILABLE(api, config_begin_map) && api->config_begin_map(&iterator, config, path.c_str())) {
        const ConfigIteratorGuard guard{api, &iterator};
        if (RIME_API_AVAILABLE(api, config_next)) {
            while (api->config_next(&iterator)) {
                if (iterator.key && iterator.key[0] != '\0' && iterator.path) {
                    appendLeaves(api, config, leaves, buffer, iterator.path, depth + 1);
                }
            }
        }
        return;
    }
    if (RIME_API_AVAILABLE(api, config_begin_list) && api->config_begin_list(&iterator, config, path.c_str())) {
        const ConfigIteratorGuard guard{api, &iterator};
        if (RIME_API_AVAILABLE(api, config_next)) {
            while (api->config_next(&iterator)) {
                if (iterator.path) {
                    appendLeaves(api, config, leaves, buffer, iterator.path, depth + 1);
                }
            }
        }
        return;
    }
    leaves.push_back(readLeaf(api, config, path, buffer));
    leaves.back()[0].insert(0, "/");
}

} // namespace

extern "C"
JNIEXPORT jstring JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_getSyncDirectory(JNIEnv *env, jclass) {
    return rimeGuard("getSyncDirectory", static_cast<jstring>(nullptr), [env]() -> jstring {
        auto *api = rimeApi();
        if (!api || !RIME_API_AVAILABLE(api, get_user_data_sync_dir)) return nullptr;
        return fromUtf8(env, readSecureDir(api->get_user_data_sync_dir));
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_restoreUserDictionary(
        JNIEnv *env, jclass, jstring snapshot) {
    return rimeGuard("restoreUserDictionary", JNI_FALSE, [env, snapshot]() -> jboolean {
        auto *api = rimeApi();
        auto *levers = api ? leversApi(api) : nullptr;
        if (!levers || !RIME_API_AVAILABLE(levers, restore_user_dict) ||
            api->is_maintenance_mode()) return JNI_FALSE;
        return levers->restore_user_dict(toStd(env, snapshot).c_str()) ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_isLibrimeLoaded(JNIEnv * /*env*/, jclass /*clazz*/) {
    return rimeGuard("isLibrimeLoaded", JNI_FALSE, []() -> jboolean {
        return rimeApi() ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_isEngineLoaded(JNIEnv * /*env*/, jclass /*clazz*/) {
    return rimeGuard("isEngineLoaded", JNI_FALSE, []() -> jboolean {
        return fcitxAndroidAddon("rime", false) ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_ensureEngine(JNIEnv * /*env*/, jclass /*clazz*/) {
    return rimeGuard("ensureEngine", JNI_FALSE, []() -> jboolean {
        return fcitxAndroidAddon("rime", true) ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C"
JNIEXPORT jstring JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_getVersion(JNIEnv *env, jclass /*clazz*/) {
    return rimeGuard("getVersion", static_cast<jstring>(nullptr), [env]() -> jstring {
        auto *api = rimeApi();
        if (!api || !RIME_API_AVAILABLE(api, get_version)) {
            return nullptr;
        }
        const char *version = api->get_version();
        return version ? env->NewStringUTF(version) : nullptr;
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_isMaintenanceMode(JNIEnv * /*env*/, jclass /*clazz*/) {
    return rimeGuard("isMaintenanceMode", JNI_FALSE, []() -> jboolean {
        auto *api = rimeApi();
        if (!api || !RIME_API_AVAILABLE(api, is_maintenance_mode)) {
            return JNI_FALSE;
        }
        return api->is_maintenance_mode() ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C"
JNIEXPORT jobjectArray JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_getDirectories(JNIEnv *env, jclass /*clazz*/) {
    return rimeGuard("getDirectories", static_cast<jobjectArray>(nullptr), [env]() -> jobjectArray {
        auto *api = rimeApi();
        if (!api || !RIME_API_AVAILABLE(api, get_user_data_dir_s) ||
            !RIME_API_AVAILABLE(api, get_shared_data_dir_s)) {
            return nullptr;
        }
        const std::string userDir = readSecureDir(api->get_user_data_dir_s);
        const std::string sharedDir = readSecureDir(api->get_shared_data_dir_s);
        jobjectArray result = newStringArray(env, 2);
        if (!result) {
            return nullptr;
        }
        auto user = JRef<jstring>(env, fromUtf8(env, userDir));
        if (env->ExceptionCheck()) return nullptr;
        auto shared = JRef<jstring>(env, fromUtf8(env, sharedDir));
        if (env->ExceptionCheck()) return nullptr;
        env->SetObjectArrayElement(result, 0, user);
        env->SetObjectArrayElement(result, 1, shared);
        return result;
    });
}

extern "C"
JNIEXPORT jobjectArray JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_getAvailableSchemas(JNIEnv *env, jclass /*clazz*/) {
    return rimeGuard("getAvailableSchemas", static_cast<jobjectArray>(nullptr), [env]() -> jobjectArray {
        std::vector<std::array<std::string, 6>> rows;
        auto *api = rimeApi();
        auto *levers = api ? leversApi(api) : nullptr;
        auto *settings = (levers && RIME_API_AVAILABLE(levers, get_available_schema_list))
                         ? openSwitcherSettings(levers) : nullptr;
        if (settings) {
            const SwitcherSettingsGuard guard{levers, settings};
            const std::string userDir = readSecureDir(
                    RIME_API_AVAILABLE(api, get_user_data_dir_s) ? api->get_user_data_dir_s : nullptr);
            RimeSchemaList list{};
            if (levers->get_available_schema_list(settings, &list)) {
                rows.reserve(list.size);
                for (size_t i = 0; i < list.size; i++) {
                    const auto &item = list.list[i];
                    if (!item.schema_id) {
                        continue;
                    }
                    const auto details = schemaDetails(api, levers, item);
                    rows.push_back({std::string(item.schema_id), item.name ? item.name : "",
                                    details[0], details[1], details[2],
                                    isUserSchema(userDir, item.schema_id) ? "user" : "shared"});
                }
            }
            // the strings in the list belong to the settings, hence this order
            if (RIME_API_AVAILABLE(levers, schema_list_destroy)) {
                levers->schema_list_destroy(&list);
            }
        }
        jobjectArray result = newStringRows(env, static_cast<jsize>(rows.size()));
        return result && setStringRows(env, result, rows) ? result : nullptr;
    });
}

extern "C"
JNIEXPORT jobjectArray JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_getSelectedSchemas(JNIEnv *env, jclass /*clazz*/) {
    return rimeGuard("getSelectedSchemas", static_cast<jobjectArray>(nullptr), [env]() -> jobjectArray {
        std::vector<std::string> ids;
        auto *api = rimeApi();
        auto *levers = api ? leversApi(api) : nullptr;
        auto *settings = (levers && RIME_API_AVAILABLE(levers, get_selected_schema_list))
                         ? openSwitcherSettings(levers) : nullptr;
        if (settings) {
            const SwitcherSettingsGuard guard{levers, settings};
            RimeSchemaList list{};
            // an empty selection is reported as a failure
            if (levers->get_selected_schema_list(settings, &list)) {
                for (size_t i = 0; i < list.size; i++) {
                    if (list.list[i].schema_id) {
                        ids.emplace_back(list.list[i].schema_id);
                    }
                }
            }
            // the strings in the list belong to the settings, hence this order
            if (RIME_API_AVAILABLE(levers, schema_list_destroy)) {
                levers->schema_list_destroy(&list);
            }
        }
        jobjectArray result = newStringArray(env, static_cast<jsize>(ids.size()));
        if (!result) {
            return nullptr;
        }
        for (size_t i = 0; i < ids.size(); i++) {
            auto id = JRef<jstring>(env, fromUtf8(env, ids[i]));
            if (env->ExceptionCheck()) return nullptr;
            env->SetObjectArrayElement(result, static_cast<jsize>(i), id);
        }
        return result;
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_setSelectedSchemas(
        JNIEnv *env, jclass /*clazz*/, jobjectArray ids) {
    return rimeGuard("setSelectedSchemas", JNI_FALSE, [env, ids]() -> jboolean {
        auto *api = rimeApi();
        auto *levers = api ? leversApi(api) : nullptr;
        if (!levers || !RIME_API_AVAILABLE(levers, select_schemas) ||
            !RIME_API_AVAILABLE(levers, save_settings)) {
            return JNI_FALSE;
        }
        std::vector<std::string> storage;
        const jsize count = env->GetArrayLength(ids);
        for (jsize i = 0; i < count; i++) {
            auto id = JRef<jstring>(env, static_cast<jstring>(env->GetObjectArrayElement(ids, i)));
            storage.push_back(toStd(env, id));
        }
        std::vector<const char *> pointers;
        pointers.reserve(storage.size());
        for (const auto &id: storage) {
            pointers.push_back(id.c_str());
        }
        jboolean saved = JNI_FALSE;
        auto *settings = openSwitcherSettings(levers);
        if (settings) {
            const SwitcherSettingsGuard guard{levers, settings};
            if (levers->select_schemas(settings, pointers.data(), static_cast<int>(pointers.size()))) {
                saved = levers->save_settings(asCustom(settings)) ? JNI_TRUE : JNI_FALSE;
            }
        }
        return saved;
    });
}

extern "C"
JNIEXPORT jstring JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_getPreviousSchema(JNIEnv *env, jclass /*clazz*/) {
    return rimeGuard("getPreviousSchema", static_cast<jstring>(nullptr), [env]() -> jstring {
        auto *api = rimeApi();
        if (!api || !RIME_API_AVAILABLE(api, user_config_open)) {
            return nullptr;
        }
        ConfigGuard guard{api};
        if (!api->user_config_open("user", &guard.config)) {
            return nullptr;
        }
        std::array<char, kPathBufferSize + 1> buffer{};
        if (!RIME_API_AVAILABLE(api, config_get_string) ||
            !api->config_get_string(&guard.config, "var/previously_selected_schema",
                                    buffer.data(), kPathBufferSize) ||
            buffer[0] == '\0') {
            return nullptr;
        }
        return fromUtf8(env, buffer.data());
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_selectSchema(JNIEnv *env, jclass /*clazz*/, jstring jSchemaId) {
    return rimeGuard("selectSchema", JNI_FALSE, [env, jSchemaId]() -> jboolean {
        auto *api = rimeApi();
        if (!api || !RIME_API_AVAILABLE(api, is_maintenance_mode) ||
            !RIME_API_AVAILABLE(api, create_session) || !RIME_API_AVAILABLE(api, select_schema) ||
            !RIME_API_AVAILABLE(api, destroy_session)) {
            return JNI_FALSE;
        }
        // no session can be created while librime is deploying
        if (api->is_maintenance_mode()) {
            return JNI_FALSE;
        }
        const RimeSessionId session = api->create_session();
        if (session == 0) {
            return JNI_FALSE;
        }
        const SessionGuard sessionGuard{api, session};
        const std::string schemaId = toStd(env, jSchemaId);
        return api->select_schema(session, schemaId.c_str()) ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C"
JNIEXPORT jobjectArray JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_getConfigLeaves(JNIEnv *env, jclass /*clazz*/, jstring jConfigId) {
    return rimeGuard("getConfigLeaves", static_cast<jobjectArray>(nullptr), [env, jConfigId]() -> jobjectArray {
        auto *api = rimeApi();
        if (!api || !RIME_API_AVAILABLE(api, schema_open)) {
            return nullptr;
        }
        ConfigGuard guard{api};
        if (!api->schema_open(toStd(env, jConfigId).c_str(), &guard.config)) {
            return nullptr;
        }
        std::vector<std::array<std::string, 3>> leaves;
        // one spare byte: strncpy() inside librime does not terminate
        std::vector<char> buffer(kStringBufferSize + 1, '\0');
        appendLeaves(api, &guard.config, leaves, buffer, "", 0);
        jobjectArray result = newStringRows(env, static_cast<jsize>(leaves.size()));
        return result && setStringRows(env, result, leaves) ? result : nullptr;
    });
}

extern "C"
JNIEXPORT jstring JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_readNativeLog(JNIEnv *env, jclass /*clazz*/) {
    return rimeGuard("readNativeLog", static_cast<jstring>(nullptr), [env]() -> jstring {
        return fromUtf8(env, stderrlog::snapshot());
    });
}

extern "C"
JNIEXPORT void JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_clearNativeLog(JNIEnv * /*env*/, jclass /*clazz*/) {
    rimeGuard("clearNativeLog", [] {
        stderrlog::clear();
        const auto clear = reinterpret_cast<void (*)()>(
                dlsym(RTLD_DEFAULT, "fuyao_rime_clear_deployment_outcome"));
        if (clear) clear();
    });
}

extern "C"
JNIEXPORT jint JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_getDeploymentOutcome(JNIEnv * /*env*/, jclass /*clazz*/) {
    const auto getOutcome = reinterpret_cast<RimeDeploymentOutcome (*)()>(
            dlsym(RTLD_DEFAULT, "fuyao_rime_deployment_outcome"));
    return static_cast<jint>(getOutcome ? getOutcome() : RimeDeploymentOutcome::Failed);
}

extern "C"
JNIEXPORT void JNICALL
Java_org_fcitx_fcitx5_android_rime_RimeNative_setWorkspaceBusy(JNIEnv * /*env*/, jclass /*clazz*/, jboolean busy) {
    const bool locked = busy == JNI_TRUE;
    fcitxAndroidSetRimeWorkspaceBusy(locked);
    const auto setBusy = reinterpret_cast<void (*)(bool)>(
            dlsym(RTLD_DEFAULT, "fuyao_rime_set_workspace_busy"));
    if (setBusy) setBusy(locked);
}
