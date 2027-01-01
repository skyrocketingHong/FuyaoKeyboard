// SPDX-License-Identifier: LGPL-2.1-or-later
#include "jni_text.h"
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

extern "C" {
void *opencc_open(const char *);
int opencc_close(void *);
char *opencc_convert_utf8(void *, const char *, size_t);
void opencc_convert_utf8_free(char *);
}

extern "C"
JNIEXPORT jstring JNICALL
Java_ing_fuyaoskyrocket_keyboard_core_SmartConversion_00024Rules_convertChinese(
        JNIEnv *env, jclass, jstring directory, jstring text, jboolean traditional) {
    return rimeGuard("convertChinese", static_cast<jstring>(nullptr), [&]() -> jstring {
        const auto source = toStd(env, text);
        if (source.empty() || source.size() > 65536 || source.find('\0') != std::string::npos) return nullptr;
        const auto config = toStd(env, directory) + (traditional ? "/s2t.json" : "/t2s.json");
        auto converter = opencc_open(config.c_str());
        if (!converter || converter == reinterpret_cast<void *>(-1)) return nullptr;
        struct Close {
            void *converter;
            ~Close() { opencc_close(converter); }
        } guard{converter};
        std::unique_ptr<char, decltype(&opencc_convert_utf8_free)> result(
            opencc_convert_utf8(converter, source.c_str(), source.size()), opencc_convert_utf8_free);
        return result ? fromUtf8(env, result.get()) : nullptr;
    });
}
