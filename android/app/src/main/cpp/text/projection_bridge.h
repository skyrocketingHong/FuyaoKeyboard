// SPDX-License-Identifier: LGPL-2.1-or-later
#pragma once
#include "transformer.h"
#include <jni.h>
#include <stdexcept>

namespace keyboard {

// A weight upload uses the start of the same mapping. During execution
// activations and results are disjoint, including the final partial FP16 tile.
constexpr size_t inputBytes = 1024 * 4096;
constexpr size_t arenaBytes = graphArenaBytes;
static_assert(inputBytes + 1024 * 4096 * sizeof(int32_t) <= arenaBytes);

inline uint8_t *mapped(JNIEnv *env, jobject buffer) {
    if (!buffer || env->GetDirectBufferCapacity(buffer) != arenaBytes)
        throw std::invalid_argument("ARENA_SIZE");
    auto base = static_cast<uint8_t *>(env->GetDirectBufferAddress(buffer));
    if (!base || reinterpret_cast<uintptr_t>(base) % alignof(int32_t))
        throw std::invalid_argument("ARENA_MAPPING");
    return base;
}

std::unique_ptr<Accelerator> remoteDevice(JNIEnv *env, jobject service, jobject memory);

} // namespace keyboard
