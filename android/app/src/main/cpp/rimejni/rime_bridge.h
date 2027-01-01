/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

#pragma once

#include <jni.h>

#include <unistd.h>

#include <rime_api.h>
#include <rime_levers_api.h>
#include "../jni_text.h"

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
