// SPDX-License-Identifier: LGPL-2.1-or-later
#include "ort/onnxruntime_c_api.h"
#include <jni.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <algorithm>
#include <cmath>
#include <memory>
#include <stdexcept>
#include <vector>

namespace {
const OrtApi *api = OrtGetApiBase()->GetApi(ORT_API_VERSION);
void check(OrtStatus *status) {
    if (status) {
        api->ReleaseStatus(status);
        throw std::runtime_error("ORT failure");
    }
}

template<class T> struct Handle {
    T *value = nullptr;
    void (ORT_API_CALL *release)(T *);
    ~Handle() { if (value) release(value); }
};

struct Model {
    int vocab;
    Handle<OrtEnv> env{nullptr, api->ReleaseEnv};
    Handle<OrtSession> session{nullptr, api->ReleaseSession};
    Handle<OrtMemoryInfo> memory{nullptr, api->ReleaseMemoryInfo};

    Model(int fd, int size) : vocab(size) {
        struct stat info{};
        if (size < 5 || size > 16384 || fstat(fd, &info) || !S_ISREG(info.st_mode) ||
            info.st_size <= 0 || info.st_size > 128 * 1024 * 1024) throw std::invalid_argument("model");
        check(api->CreateEnv(ORT_LOGGING_LEVEL_FATAL, "KeyboardLM", &env.value));
        Handle<OrtSessionOptions> options{nullptr, api->ReleaseSessionOptions};
        check(api->CreateSessionOptions(&options.value));
        check(api->SetIntraOpNumThreads(options.value, 2));
        check(api->AddSessionConfigEntry(options.value, "session.intra_op.allow_spinning", "0"));
        check(api->DisableCpuMemArena(options.value));
        check(api->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &memory.value));
        void *data = mmap(nullptr, info.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
        if (data == MAP_FAILED) throw std::runtime_error("map");
        auto status = api->CreateSessionFromArray(env.value, data, info.st_size, options.value, &session.value);
        munmap(data, info.st_size);
        check(status);
    }

    // Reduce causal logits here. Neither the Java heap nor Binder sees a batch of logits.
    std::vector<float> run(std::vector<jlong> &ids, int rows, const std::vector<jint> &labels) {
        const int width = static_cast<int>(ids.size()) / rows;
        const int64_t shape[] = {rows, width};
        for (auto id : ids) if (id < 0 || id >= vocab) throw std::invalid_argument("token");
        Handle<OrtValue> input{nullptr, api->ReleaseValue}, output{nullptr, api->ReleaseValue};
        check(api->CreateTensorWithDataAsOrtValue(memory.value, ids.data(), ids.size() * sizeof(jlong),
                shape, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &input.value));
        const char *names[] = {"input_ids"}, *outputs[] = {"logits"};
        check(api->Run(session.value, nullptr, names, &input.value, 1, outputs, 1, &output.value));
        Handle<OrtTensorTypeAndShapeInfo> type{nullptr, api->ReleaseTensorTypeAndShapeInfo};
        check(api->GetTensorTypeAndShape(output.value, &type.value));
        ONNXTensorElementDataType element;
        size_t rank;
        check(api->GetTensorElementType(type.value, &element));
        check(api->GetDimensionsCount(type.value, &rank));
        if (rank != 3 || element != ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT) throw std::runtime_error("type");
        int64_t dims[3];
        check(api->GetDimensions(type.value, dims, 3));
        if (dims[0] != rows || dims[1] != width || dims[2] != vocab) throw std::runtime_error("shape");
        void *data = nullptr;
        check(api->GetTensorMutableData(output.value, &data));
        auto logits = static_cast<const float *>(data);
        if (labels.empty() && rows == 1) {
            auto last = logits + (width - 1) * vocab;
            return {last, last + vocab};
        }
        auto normalizer = [this](const float *p, float peak) {
            double z = 0;
            for (int k = 0; k < vocab; ++k) {
                if (!std::isfinite(p[k])) throw std::runtime_error("non-finite logit");
                z += std::exp(p[k] - peak);
            }
            return z;
        };
        if (labels.empty()) {
            // Each phrase needs just the best next token and its probability.
            // Keep the rows x vocabulary tensor inside the isolated process.
            std::vector<float> winners(2 * rows);
            for (int i = 0; i < rows; ++i) {
                auto p = logits + ((i + 1) * width - 1) * vocab;
                auto peak = std::max_element(p, p + vocab);
                winners[2 * i] = static_cast<float>(peak - p);
                winners[2 * i + 1] = static_cast<float>(1.0 / normalizer(p, *peak));
            }
            return winners;
        }
        std::vector<float> scores(rows);
        for (int i = 0; i < rows; ++i) {
            double sum = 0;
            int count = 0;
            for (int j = i * width; j < (i + 1) * width; ++j) {
                const int target = labels[j];
                if (!target) continue;
                if (target < 0 || target >= vocab) throw std::invalid_argument("target");
                auto p = logits + j * vocab;
                const float best = *std::max_element(p, p + vocab);
                sum += p[target] - best - std::log(normalizer(p, best));
                ++count;
            }
            if (!count) throw std::invalid_argument("empty");
            scores[i] = static_cast<float>(sum / count);
        }
        return scores;
    }
};
// Access serialized by the isolated service.
std::unique_ptr<Model> model;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_open(JNIEnv *, jobject, jint fd, jint vocab) {
    if (!api) return false;
    model.reset();
    try { model = std::make_unique<Model>(fd, vocab); return true; }
    catch (...) { return false; }
}

extern "C" JNIEXPORT void JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_close(JNIEnv *, jobject) { model.reset(); }

extern "C" JNIEXPORT jfloatArray JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_infer(
        JNIEnv *env, jobject, jlongArray ids, jint rows, jintArray targets) {
    if (!model || !ids || !targets || rows < 1 || rows > 8) return nullptr;
    const int n = env->GetArrayLength(ids), m = env->GetArrayLength(targets);
    if (n < rows || n % rows || n / rows > 128 || (m && m != n)) return nullptr;
    try {
        std::vector<jlong> tokens(n);
        std::vector<jint> labels(m);
        env->GetLongArrayRegion(ids, 0, n, tokens.data());
        if (m) env->GetIntArrayRegion(targets, 0, m, labels.data());
        auto result = model->run(tokens, rows, labels);
        for (float f : result) if (!std::isfinite(f)) return nullptr;
        auto out = env->NewFloatArray(result.size());
        if (out) env->SetFloatArrayRegion(out, 0, result.size(), result.data());
        return out;
    } catch (...) { return nullptr; }
}
