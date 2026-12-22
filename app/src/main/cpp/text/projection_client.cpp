// SPDX-License-Identifier: LGPL-2.1-or-later
#include "projection_bridge.h"
#include "decoder.h"
#include <sys/stat.h>
#include <unistd.h>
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

namespace {
void readAt(int fd, void *dst, size_t bytes, off_t offset) {
    auto out = static_cast<uint8_t *>(dst);
    while (bytes) {
        auto n = pread(fd, out, bytes, offset);
        if (n <= 0) throw std::runtime_error("GRAPH_READ");
        bytes -= n;
        offset += n;
        out += n;
    }
}

struct HardwareDecoder final : Decoder {
    Remote host;
    jmethodID forward;
    std::vector<Half> embeddings;
    int dirtyRows = 0;
    int dirtyOutputs = 0;

    HardwareDecoder(JNIEnv *env, jobject service, jobject memory, Shape s, int backend, int fd)
        : Decoder(s), host(env, service, memory), embeddings(s.embedding()) {
        struct stat info{};
        const size_t body = s.bytes(backend);
        const size_t offset = 32 + s.embedding() * sizeof(Half);
        if (fstat(fd, &info) || !S_ISREG(info.st_mode) || info.st_size != off_t(offset + body))
            throw std::invalid_argument("GRAPH_SIZE");
        uint32_t header[8];
        readAt(fd, header, sizeof(header), 0);
        if (std::memcmp(header, s.unified ? "FYKBLM4" : "FYKBLM2", 8) || int(header[2]) != backend ||
            int(header[3]) != s.layers || int(header[4]) != s.d || int(header[5]) != s.vocab ||
            int(header[6]) != s.limit || int(header[7]) != s.heads)
            throw std::invalid_argument("GRAPH_HEADER");
        readAt(fd, embeddings.data(), s.embedding() * sizeof(Half), 32);
        if (std::any_of(embeddings.begin(), embeddings.end(), [](Half x) { return !std::isfinite(float(x)); }))
            throw std::invalid_argument("EMBEDDING");
        auto cls = env->GetObjectClass(service);
        auto upload = env->GetMethodID(cls, "upload", "(I)Z");
        forward = env->GetMethodID(cls, "forward", "(IIIII)Z");
        env->DeleteLocalRef(cls);
        Remote::check(env);
        for (size_t i = 0; i < body; i += arenaBytes) {
            size_t count = std::min(body - i, arenaBytes);
            readAt(fd, host.arena, count, offset + i);
            auto ok = env->CallBooleanMethod(host.device, upload, jint(count));
            Remote::check(env);
            if (!ok) throw std::runtime_error("GRAPH_PREPARE");
        }
        std::memset(host.arena, 0, arenaBytes);
    }

    void clear() override {
        Decoder::clear();
        Sequence seq(shape, 0, 1, 0, host.arena, {1,0});
        for (int i = 0; i < 2 * shape.layers; ++i)
            std::fill_n(seq.kv(i), dirtyRows * shape.kv, 0.f);
        std::fill_n(seq.input, dirtyRows * shape.d, 0.f);
        std::fill_n(seq.output, dirtyOutputs * shape.vocab, 0.f);
        dirtyRows = dirtyOutputs = 0;
    }

    const float *step(const jlong *ids, int past, int count, int first, Branches tree) override {
        Remote::Environment thread(host.vm);
        auto env = thread.env;
        Sequence seq(shape, past, count, first, host.arena, tree);
        dirtyRows = std::max(dirtyRows, past + count);
        dirtyOutputs = std::max(dirtyOutputs, count - first);
        for (int t = 0; t < count; ++t) {
            const Half *token = embeddings.data() + ids[t] * shape.d;
            const Half *position = shape.unified ? nullptr : embeddings.data() + (shape.vocab + tree.position(past+t)) * shape.d;
            for (int j = 0; j < shape.d; ++j)
                seq.input[t * shape.d + j] = float(token[j]) + (position ? float(position[j]) : 0.f);
        }
        auto ok = env->CallBooleanMethod(host.device, forward, past, count, first, tree.shared, tree.span);
        Remote::check(env);
        if (!ok) throw std::runtime_error("GRAPH_EXECUTE");
        if (shape.unified) std::copy_n(seq.input + (count-1)*shape.d, shape.d, lastHidden.begin());
        return seq.output;
    }
};
} // namespace

std::unique_ptr<Decoder> graphDecoder(JNIEnv *env, jobject service, jobject memory, Shape s, int backend, int fd) {
    return std::make_unique<HardwareDecoder>(env, service, memory, s, backend, fd);
}
} // namespace keyboard
