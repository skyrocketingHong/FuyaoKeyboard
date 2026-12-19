// SPDX-License-Identifier: LGPL-2.1-or-later
#include "projection_bridge.h"
#include <vector>
#include <cstring>

namespace {
// All entry points are serialized by ProjectionService. This process has the
// app UID needed for vendor drivers but no model parser or text interface.
struct Session {
    uint8_t *arena;
    std::unique_ptr<keyboard::Accelerator> device;
    std::vector<std::unique_ptr<keyboard::Projection>> slots;
    size_t weightBytes = 0;
};

std::unique_ptr<Session> current;
std::string failure;

void failed(const std::exception &e) {
    // Only internally assigned stage tags and numeric result codes may travel
    // back to the diagnostic UI, never vendor error strings or paths.
    std::string id = e.what();
    failure = !id.empty() && id.size() <= 64 &&
              id.find_first_not_of("ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-") == std::string::npos
              ? id : "DRIVER_FAILURE";
}
} // namespace

#define BRIDGE(method) Java_ing_fuyaoskyrocket_keyboard_lm_NativeProjection_##method

extern "C" JNIEXPORT jstring JNICALL BRIDGE(open)(
        JNIEnv *env, jobject, jint backend, jstring directory, jobject arena) {
    current.reset();
    failure.clear();
    try {
        auto next = std::make_unique<Session>();
        next->arena = keyboard::mapped(env, arena);
        switch (backend) {
            case 1: next->device = keyboard::vulkan(); break;
            case 2: next->device = keyboard::neuralNetworks(); break;
            case 3: {
                const char *path = env->GetStringUTFChars(directory, nullptr);
                if (!path) return nullptr;
                std::string dir(path);
                env->ReleaseStringUTFChars(directory, path);
                next->device = keyboard::qnnHtp(dir);
                break;
            }
            default: throw std::invalid_argument("BACKEND_ID");
        }
        std::string label = next->device->name.substr(0, 96);
        for (auto &c : label) if (c < 32 || c > 126) c = ' ';
        current = std::move(next);
        return env->NewStringUTF(label.c_str());
    } catch (const std::exception &e) { failed(e); return nullptr; }
}

extern "C" JNIEXPORT jint JNICALL BRIDGE(prepare)(JNIEnv *, jobject, jint k, jint n) {
    try {
        if (!current || k < 4 || k > 4096 || k % 4 || n < 1 || n > 4096 ||
            current->slots.size() >= 64 || current->weightBytes + size_t(k) * n > 128 * 1024 * 1024)
            throw std::invalid_argument("WEIGHT_LIMIT");
        auto weights = reinterpret_cast<const int8_t *>(current->arena);
        auto matrix = current->device->prepare(weights, k, n);
        current->slots.push_back(std::move(matrix));
        current->weightBytes += size_t(k) * n;
        return static_cast<jint>(current->slots.size() - 1);
    } catch (const std::exception &e) { failed(e); return -1; }
}

extern "C" JNIEXPORT jboolean JNICALL BRIDGE(multiply)(JNIEnv *, jobject, jint slot, jint rows, jint zero) {
    try {
        if (!current || slot < 0 || size_t(slot) >= current->slots.size() ||
            rows < 1 || rows > 1024 || zero < 0 || zero > 255)
            throw std::invalid_argument("PROJECTION_LIMIT");
        auto &op = current->slots[slot];
        auto dst = reinterpret_cast<int32_t *>(current->arena + keyboard::inputBytes);
        op->multiply(current->arena, rows, zero, dst);
        return true;
    } catch (const std::exception &e) { failed(e); return false; }
}

extern "C" JNIEXPORT jstring JNICALL BRIDGE(failure)(JNIEnv *env, jobject) {
    return env->NewStringUTF(failure.c_str());
}

extern "C" JNIEXPORT void JNICALL BRIDGE(close)(JNIEnv *, jobject) { current.reset(); }
