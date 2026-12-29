// SPDX-License-Identifier: LGPL-2.1-or-later
#include "rime_bridge.h"
#include "Conversion.h"
#include <memory>

using namespace fuyao::jni;

extern "C" JNIEXPORT jstring JNICALL
Java_ing_fuyaoskyrocket_keyboard_core_SmartConversion_00024Rules_convert(
        JNIEnv *env, jclass, jstring text, jboolean manual, jboolean pinyin) {
    return rimeGuard<jstring>("convert", nullptr, [&]() -> jstring {
        auto input = toStd(env, text);
        std::unique_ptr<char, decltype(&free)> result(fy_convert(input.c_str(), manual, pinyin), free);
        return result ? fromUtf8(env, result.get()) : nullptr;
    });
}
