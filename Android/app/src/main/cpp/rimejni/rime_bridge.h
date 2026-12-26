/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

#pragma once

#include <jni.h>

#include <unistd.h>

#include <rime_api.h>
#include <rime_levers_api.h>
#include <unicode/ustring.h>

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

#include "rime_engine.h"
#include "../jni-utils.h"
#include "../rime/deployment_outcome.h"
#include "../stderrlog.h"

namespace fuyao::jni {

constexpr char kLogTag[] = "rime-native";

inline RimeApi *rimeApi() { return fuyao::api(); }

inline void logFailure(const char *name, const char *what) {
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

inline std::string toStd(JNIEnv *env, jstring string) {
    if (!string) {
        return {};
    }
    const int32_t size = env->GetStringLength(string);
    std::string result(static_cast<size_t>(size) * 3, '\0');
    const jchar *chars = env->GetStringChars(string, nullptr);
    if (!chars) return {};
    UErrorCode error = U_ZERO_ERROR;
    int32_t written = 0;
    u_strToUTF8WithSub(result.data(), static_cast<int32_t>(result.size()), &written,
                       reinterpret_cast<const UChar *>(chars), size, 0xFFFD, nullptr, &error);
    env->ReleaseStringChars(string, chars);
    if (U_FAILURE(error)) return {};
    result.resize(written);
    return result;
}

// Use Android ICU for standard UTF-8, including supplementary CJK characters and emoji.
inline jstring fromUtf8(JNIEnv *env, std::string_view text) {
    std::u16string result(text.size(), u'\0');
    UErrorCode error = U_ZERO_ERROR;
    int32_t written = 0;
    u_strFromUTF8WithSub(reinterpret_cast<UChar *>(result.data()), static_cast<int32_t>(result.size()),
                         &written, text.data(), static_cast<int32_t>(text.size()), 0xFFFD, nullptr, &error);
    if (U_FAILURE(error)) return nullptr;
    return env->NewString(reinterpret_cast<const jchar *>(result.data()), written);
}

inline jobjectArray newStringArray(JNIEnv *env, jsize size) {
    auto cls = JRef<jclass>(env, env->FindClass("java/lang/String"));
    return cls ? env->NewObjectArray(size, cls, nullptr) : nullptr;
}

inline jobjectArray newStringRows(JNIEnv *env, jsize size) {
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

} // namespace fuyao::jni
