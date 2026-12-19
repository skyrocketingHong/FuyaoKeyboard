// SPDX-License-Identifier: LGPL-2.1-or-later
#include "projection_bridge.h"
#include <cstring>

namespace keyboard {
namespace {

// The service owns the direct buffer until NativeText.close. ORT runs one
// sequential CPU graph, with synchronous, bounded calls to the driver worker.
struct Remote final : Accelerator {
    JavaVM *vm = nullptr;
    jobject device = nullptr;
    jmethodID upload = nullptr, run = nullptr;
    uint8_t *arena;

    Remote(JNIEnv *env, jobject service, jobject memory) : arena(mapped(env, memory)) {
        if (!service || env->GetJavaVM(&vm) != JNI_OK) throw std::runtime_error("PROJECTION_BIND");
        jclass type = env->GetObjectClass(service);
        upload = env->GetMethodID(type, "prepare", "(II)I");
        run = env->GetMethodID(type, "multiply", "(III)Z");
        env->DeleteLocalRef(type);
        check(env);
        device = env->NewGlobalRef(service);
        if (!device) throw std::bad_alloc();
    }

    ~Remote() override {
        JNIEnv *env = nullptr;
        if (device && vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK)
            env->DeleteGlobalRef(device);
    }

    static void check(JNIEnv *env) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            throw std::runtime_error("PROJECTION_IPC");
        }
    }

    struct Environment {
        JavaVM *vm;
        JNIEnv *env = nullptr;
        bool attached = false;
        explicit Environment(JavaVM *vm) : vm(vm) {
            auto status = vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6);
            if (status == JNI_EDETACHED) {
#ifdef __ANDROID__
                status = vm->AttachCurrentThread(&env, nullptr);
#else
                status = vm->AttachCurrentThread(reinterpret_cast<void **>(&env), nullptr);
#endif
                attached = status == JNI_OK;
            }
            if (status != JNI_OK) throw std::runtime_error("PROJECTION_THREAD");
        }
        ~Environment() { if (attached) vm->DetachCurrentThread(); }
    };

    struct Matrix final : Projection {
        Remote &host;
        int slot, inner, columns;
        Matrix(Remote &host, int slot, int k, int n) : host(host), slot(slot), inner(k), columns(n) {}

        void multiply(const uint8_t *input, int rows, int zero, int32_t *output) override {
            if (rows < 1 || rows > 1024) throw std::invalid_argument("INPUT_LIMIT");
            Environment thread(host.vm);
            auto *env = thread.env;
            std::memcpy(host.arena, input, size_t(rows) * inner);
            auto ok = env->CallBooleanMethod(host.device, host.run, slot, rows, zero);
            check(env);
            if (!ok) throw std::runtime_error("PROJECTION_RUN");
            std::memcpy(output, host.arena + inputBytes, size_t(rows) * columns * sizeof(int32_t));
        }
    };

    std::unique_ptr<Projection> prepare(const int8_t *weights, int k, int n) override {
        if (k < 4 || k > 4096 || n <= 0 || n > 4096) throw std::invalid_argument("WEIGHT_LIMIT");
        Environment thread(vm);
        auto *env = thread.env;
        std::memcpy(arena, weights, size_t(k) * n);
        int slot = env->CallIntMethod(device, upload, k, n);
        check(env);
        if (slot < 0) throw std::runtime_error("PROJECTION_PREPARE");
        return std::make_unique<Matrix>(*this, slot, k, n);
    }
};
} // namespace

std::unique_ptr<Accelerator> remoteDevice(JNIEnv *env, jobject service, jobject memory) {
    return std::make_unique<Remote>(env, service, memory);
}
} // namespace keyboard
