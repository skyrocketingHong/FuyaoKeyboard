/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 FuyaoKeyboard Contributors
 */

#include "rime_bridge.h"
#include <memory>

using namespace fuyao::jni;

namespace {

constexpr int kFirstBatch = 16;
using Word = std::array<std::string, 3>;

std::vector<Word> candidates(RimeSessionId id, int offset, int limit) {
    std::vector<Word> result;
    if (!id || offset < 0 || limit <= 0) return result;
    auto *api = rimeApi();
    RimeCandidateListIterator iter{};
    if (api->candidate_list_from_index(id, &iter, offset)) {
        struct EndIterator {
            RimeCandidateListIterator *value;
            ~EndIterator() { rimeApi()->candidate_list_end(value); }
        } guard{&iter};
        while (static_cast<int>(result.size()) < limit && api->candidate_list_next(&iter)) {
            result.push_back({"", iter.candidate.text ? iter.candidate.text : "",
                              iter.candidate.comment ? iter.candidate.comment : ""});
        }
    }
    return result;
}

std::vector<Word> currentPage(const RimeContext &ctx) {
    std::vector<Word> result;
    const auto &menu = ctx.menu;
    const int keys = menu.select_keys ? static_cast<int>(std::strlen(menu.select_keys)) : 0;
    for (int i = 0; i < menu.num_candidates; ++i) {
        const auto &candidate = menu.candidates[i];
        std::string label;
        if (ctx.select_labels && ctx.select_labels[i]) label = ctx.select_labels[i];
        else if (i < keys) label = menu.select_keys[i];
        else label = std::to_string((i + 1) % 10);
        result.push_back({label + " ", candidate.text ? candidate.text : "",
                          candidate.comment ? candidate.comment : ""});
    }
    return result;
}

jobjectArray words(JNIEnv *env, const std::vector<Word> &items) {
    JRef<jclass> cls(env, env->FindClass("ing/fuyaoskyrocket/keyboard/core/CandidateWord"));
    if (!cls) return nullptr;
    const auto ctor = env->GetMethodID(cls, "<init>", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V");
    if (!ctor) return nullptr;
    auto result = env->NewObjectArray(static_cast<jsize>(items.size()), cls, nullptr);
    if (!result) return nullptr;
    jsize idx = 0;
    for (const auto &item: items) {
        JRef<jstring> label(env, fromUtf8(env, item[0]));
        JRef<jstring> text(env, fromUtf8(env, item[1]));
        JRef<jstring> comment(env, fromUtf8(env, item[2]));
        if (env->ExceptionCheck()) return nullptr;
        JRef<jobject> candidate(env, env->NewObject(cls, ctor, *label, *text, *comment));
        if (!candidate) return nullptr;
        env->SetObjectArrayElement(result, idx++, candidate);
        if (env->ExceptionCheck()) return nullptr;
    }
    return result;
}

// Consume commits and capture the matching menu and preedit on the same engine thread.
jobject snapshot(JNIEnv *env, RimeSessionId id, bool paged, bool handled = false) {
    if (!id) return nullptr;
    auto *api = rimeApi();
    RIME_STRUCT(RimeCommit, commit);
    RIME_STRUCT(RimeContext, ctx);
    RIME_STRUCT(RimeStatus, status);
    struct Output {
        RimeCommit *commit = nullptr;
        RimeContext *context = nullptr;
        RimeStatus *status = nullptr;
        ~Output() {
            if (commit) rimeApi()->free_commit(commit);
            if (context) rimeApi()->free_context(context);
            if (status) rimeApi()->free_status(status);
        }
    } held;
    if (api->get_commit(id, &commit)) held.commit = &commit;
    if (api->get_context(id, &ctx)) held.context = &ctx;
    if (api->get_status(id, &status)) held.status = &status;
    JRef<jclass> cls(env, env->FindClass("ing/fuyaoskyrocket/keyboard/rime/RimeFrame"));
    if (!cls) return nullptr;
    const auto ctor = env->GetMethodID(cls, "<init>",
        "(Ljava/lang/String;Ljava/lang/String;ILjava/lang/String;Ljava/lang/String;ZIZZ"
        "[Ling/fuyaoskyrocket/keyboard/core/CandidateWord;ZZ)V");
    if (!ctor) return nullptr;
    JRef<jstring> text(env, fromUtf8(env, commit.text ? commit.text : ""));
    JRef<jstring> preedit(env, fromUtf8(env, ctx.composition.preedit ? ctx.composition.preedit : ""));
    JRef<jstring> schema(env, fromUtf8(env, status.schema_id ? status.schema_id : ""));
    JRef<jstring> name(env, fromUtf8(env, status.schema_name ? status.schema_name : ""));
    if (env->ExceptionCheck()) return nullptr;
    std::vector<Word> batch;
    if (ctx.menu.num_candidates > 0) {
        batch = paged ? currentPage(ctx) : candidates(id, 0, kFirstBatch + 1);
    }
    const bool more = paged ? ctx.menu.num_candidates > 0 && !ctx.menu.is_last_page
                            : batch.size() > kFirstBatch;
    if (!paged && more) batch.resize(kFirstBatch);
    JRef<jobjectArray> items(env, words(env, batch));
    if (!items) return nullptr;
    // A candidate can cover only a prefix. Rime's commit preview also contains the
    // raw tail and previously selected segments. Never replace these with a conversion.
    const auto &composition = ctx.composition;
    const char *raw = ctx.commit_text_preview ? api->get_input(id) : nullptr;
    const bool whole = raw && *raw && composition.sel_start == 0 &&
                       composition.cursor_pos == composition.length &&
                       ctx.menu.page_no == 0 && ctx.menu.highlighted_candidate_index == 0 &&
                       !batch.empty() && batch.front()[1] == ctx.commit_text_preview &&
                       api->get_caret_pos(id) == std::strlen(raw);
    return env->NewObject(cls, ctor, *text, *preedit, ctx.composition.cursor_pos,
                          *schema, *name, status.is_ascii_mode, ctx.menu.highlighted_candidate_index,
                          ctx.menu.page_no > 0, more, *items, handled, whole);
}

} // namespace

extern "C"
JNIEXPORT jobject JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_snapshot(JNIEnv *env, jclass, jboolean paged) {
    return rimeGuard("snapshot", static_cast<jobject>(nullptr), [&] {
        return snapshot(env, fuyao::session(), paged);
    });
}

extern "C"
JNIEXPORT jobject JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_processKey(
        JNIEnv *env, jclass, jint key, jint modifiers, jboolean paged) {
    return rimeGuard("processKey", static_cast<jobject>(nullptr), [&]() -> jobject {
        const auto id = fuyao::session();
        if (!id) return nullptr;
        const bool handled = rimeApi()->process_key(id, key, modifiers);
        return snapshot(env, id, paged, handled);
    });
}

extern "C"
JNIEXPORT void JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_clearComposition(JNIEnv *, jclass) {
    rimeGuard("clearComposition", [] {
        if (auto id = fuyao::session()) rimeApi()->clear_composition(id);
    });
}

extern "C"
JNIEXPORT void JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_setClient(JNIEnv *env, jclass, jstring name) {
    rimeGuard("setClient", [&] { fuyao::setClient(toStd(env, name)); });
}

// A lookup never processes a key on the editor session or consumes its pending commit.
extern "C"
JNIEXPORT jobjectArray JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_searchWords(
        JNIEnv *env, jclass, jstring schema, jstring input) {
    return rimeGuard("searchWords", static_cast<jobjectArray>(nullptr), [&]() -> jobjectArray {
        auto *api = rimeApi();
        if (!api || api->is_maintenance_mode() || !RIME_API_AVAILABLE(api, set_input)) return nullptr;
        const auto id = api->create_session();
        if (!id) return nullptr;
        struct ScopedSession {
            RimeSessionId id;
            ~ScopedSession() { rimeApi()->destroy_session(id); }
        } session{id};
        const auto target = toStd(env, schema);
        char current[256]{};
        if (!api->get_current_schema(id, current, sizeof(current)) || target != current) {
            if (!api->select_schema(id, target.c_str())) return nullptr;
        }
        api->set_option(id, "incognito", true);
        api->set_option(id, "ascii_mode", false);
        if (!api->set_input(id, toStd(env, input).c_str())) return nullptr;
        return words(env, candidates(id, 0, 8));
    });
}

extern "C"
JNIEXPORT jstring JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_rawInput(JNIEnv *env, jclass) {
    return rimeGuard("rawInput", static_cast<jstring>(nullptr), [&]() -> jstring {
        const auto id = fuyao::session();
        const char *input = id ? rimeApi()->get_input(id) : nullptr;
        return input ? fromUtf8(env, input) : nullptr;
    });
}

extern "C"
JNIEXPORT void JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_setCaret(JNIEnv *, jclass, jint position) {
    rimeGuard("setCaret", [=] {
        if (auto id = fuyao::session()) {
            const char *input = rimeApi()->get_input(id);
            if (input && position >= 0) {
                rimeApi()->set_caret_pos(id, std::min(static_cast<size_t>(position), std::strlen(input)));
            }
        }
    });
}

extern "C"
JNIEXPORT void JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_changePage(JNIEnv *, jclass, jboolean backward) {
    rimeGuard("changePage", [=] {
        if (auto id = fuyao::session()) rimeApi()->change_page(id, backward);
    });
}

extern "C"
JNIEXPORT jobjectArray JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_candidates(JNIEnv *env, jclass, jint offset, jint limit) {
    return rimeGuard("candidates", static_cast<jobjectArray>(nullptr), [&] {
        return words(env, candidates(fuyao::session(), offset, limit));
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_selectCandidate(JNIEnv *, jclass, jint index, jboolean paged) {
    return rimeGuard("selectCandidate", false, [=] {
        auto id = fuyao::session();
        if (!id || index < 0) return false;
        auto select = paged ? rimeApi()->select_candidate_on_current_page : rimeApi()->select_candidate;
        return select(id, index) != 0;
    });
}

extern "C"
JNIEXPORT void JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_deleteCandidate(JNIEnv *, jclass, jint index, jboolean paged) {
    rimeGuard("deleteCandidate", [=] {
        auto id = fuyao::session();
        if (!id || index < 0) return;
        auto forget = paged ? rimeApi()->delete_candidate_on_current_page : rimeApi()->delete_candidate;
        forget(id, index);
    });
}

extern "C"
JNIEXPORT void JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_setOption(JNIEnv *env, jclass, jstring name, jboolean value) {
    rimeGuard("setOption", [&] {
        if (auto id = fuyao::session()) rimeApi()->set_option(id, toStd(env, name).c_str(), value);
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_getOption(JNIEnv *env, jclass, jstring name) {
    return rimeGuard("getOption", false, [&] {
        auto id = fuyao::session();
        return id && rimeApi()->get_option(id, toStd(env, name).c_str());
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_switchSchema(JNIEnv *env, jclass, jstring schema) {
    return rimeGuard("switchSchema", false, [&] {
        auto id = fuyao::session();
        if (!id || !rimeApi()->select_schema(id, toStd(env, schema).c_str())) return false;
        rimeApi()->set_option(id, "fuyao_host_conversion", true);
        return true;
    });
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_commitComposition(JNIEnv *, jclass) {
    return rimeGuard("commitComposition", false, [] {
        auto id = fuyao::session();
        return id && rimeApi()->commit_composition(id);
    });
}

// OpenCC is already linked into librime. Use only the C API and the immutable
// application dictionaries, never a downloaded scheme's converter configuration.
extern "C" {
void *opencc_open(const char *);
int opencc_close(void *);
char *opencc_convert_utf8(void *, const char *, size_t);
void opencc_convert_utf8_free(char *);
}

extern "C"
JNIEXPORT jstring JNICALL
Java_ing_fuyaoskyrocket_keyboard_rime_RimeNative_convertChinese(
        JNIEnv *env, jclass, jstring directory, jstring text, jboolean traditional) {
    return rimeGuard("convertChinese", static_cast<jstring>(nullptr), [&]() -> jstring {
        const auto source = toStd(env, text);
        if (source.empty() || source.size() > 576 || source.find('\0') != std::string::npos) return nullptr;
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
