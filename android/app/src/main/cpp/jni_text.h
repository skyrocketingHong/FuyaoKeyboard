/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

#pragma once
#include <jni.h>
#include <android/log.h>
#include <unicode/ustring.h>
#include <exception>
#include <string>
#include <string_view>

namespace fuyao::jni {
inline void logFailure(const char *name, const char *what) {
    __android_log_print(ANDROID_LOG_ERROR, "keyboard-native", "%s failed: %s", name, what);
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
} // namespace fuyao::jni
