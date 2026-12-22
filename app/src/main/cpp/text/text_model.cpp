// SPDX-License-Identifier: LGPL-2.1-or-later
#include "ort/onnxruntime_c_api.h"
#include "projection_bridge.h"
#include "decoder.h"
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
std::string failure;

void check(OrtStatus *status) {
    if (status) {
        failure += "_" + std::to_string(api->GetErrorCode(status));
        api->ReleaseStatus(status);
        throw std::runtime_error("ORT failure");
    }
}

template<class T> struct Handle {
    T *value = nullptr;
    void (ORT_API_CALL *release)(T *);
    ~Handle() { if (value) release(value); }
};

// Register a session-local implementation of the existing ONNX operator.
// The original verified ZIP and its vocabulary remain unchanged. A
// different quantization scheme must use the unmodified ORT CPU session.
struct MatrixOp : OrtCustomOp {
    struct Kernel {
        MatrixOp &op;
        int inner, columns;
        std::unique_ptr<keyboard::Projection> matrix;
    };

    std::unique_ptr<keyboard::Accelerator> device;
    Handle<OrtCustomOpDomain> domain{nullptr, api->ReleaseCustomOpDomain};
    size_t weightBytes = 0;
    int prepared = 0;
    int completed = 0;

    static std::vector<int64_t> shape(const OrtValue *value, ONNXTensorElementDataType expected) {
        if (!value) throw std::invalid_argument("missing tensor");
        Handle<OrtTensorTypeAndShapeInfo> type{nullptr, api->ReleaseTensorTypeAndShapeInfo};
        check(api->GetTensorTypeAndShape(value, &type.value));
        ONNXTensorElementDataType element;
        size_t rank;
        check(api->GetTensorElementType(type.value, &element));
        check(api->GetDimensionsCount(type.value, &rank));
        if (element != expected || rank > 3) throw std::invalid_argument("projection tensor");
        std::vector<int64_t> dims(rank);
        if (rank) check(api->GetDimensions(type.value, dims.data(), rank));
        return dims;
    }

    template<class T> static const T *data(const OrtValue *value) {
        void *p = nullptr;
        check(api->GetTensorMutableData(const_cast<OrtValue *>(value), &p));
        if (!p) throw std::invalid_argument("empty tensor");
        return static_cast<const T *>(p);
    }

    static const OrtValue *constant(const OrtKernelInfo *info, size_t index) {
        int fixed = 0;
        const OrtValue *tensor = nullptr;
        check(api->KernelInfoGetConstantInput_tensor(info, index, &fixed, &tensor));
        if (!fixed) throw std::invalid_argument("dynamic weight");
        return tensor;
    }

    Kernel *prepare(const OrtKernelInfo *info) {
        const auto *weight = constant(info, 1);
        auto dims = shape(weight, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT8);
        if (dims.size() != 2 || dims[0] < 4 || dims[0] > 4096 || dims[0] % 4 ||
            dims[1] < 1 || dims[1] > 4096 || ++prepared > 64 ||
            (weightBytes += dims[0] * dims[1]) > 128 * 1024 * 1024) throw std::invalid_argument("weight shape");
        const int k = static_cast<int>(dims[0]), n = static_cast<int>(dims[1]);
        const auto *zeros = constant(info, 3);
        auto z = shape(zeros, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT8);
        if (z.size() != 1 || z[0] != n) throw std::invalid_argument("weight zero points");
        auto p = data<int8_t>(zeros);
        if (std::any_of(p, p + n, [](int8_t x) { return x != 0; }))
            throw std::invalid_argument("asymmetric weights");
        return new Kernel{*this, k, n, device->prepare(data<int8_t>(weight), k, n)};
    }

    static void compute(Kernel &kernel, OrtKernelContext *context) {
        const OrtValue *input = nullptr, *offset = nullptr;
        check(api->KernelContext_GetInput(context, 0, &input));
        check(api->KernelContext_GetInput(context, 2, &offset));
        auto dims = shape(input, ONNX_TENSOR_ELEMENT_DATA_TYPE_UINT8);
        auto z = shape(offset, ONNX_TENSOR_ELEMENT_DATA_TYPE_UINT8);
        if (dims.size() != 3 || dims[0] < 1 || dims[0] > 8 || dims[1] < 1 || dims[1] > 128 ||
            dims[2] != kernel.inner || !(z.empty() || (z.size() == 1 && z[0] == 1)))
            throw std::invalid_argument("activation shape");
        dims[2] = kernel.columns;
        OrtValue *output = nullptr;
        check(api->KernelContext_GetOutput(context, 0, dims.data(), dims.size(), &output));
        void *dst = nullptr;
        check(api->GetTensorMutableData(output, &dst));
        kernel.matrix->multiply(data<uint8_t>(input), static_cast<int>(dims[0] * dims[1]),
                                *data<uint8_t>(offset), static_cast<int32_t *>(dst));
        ++kernel.op.completed;
    }

    explicit MatrixOp(std::unique_ptr<keyboard::Accelerator> accelerator, OrtSessionOptions *options)
        : OrtCustomOp{}, device(std::move(accelerator)) {
        version = ORT_API_VERSION;
        GetName = [](const OrtCustomOp *) { return "MatMulInteger"; };
        GetExecutionProviderType = [](const OrtCustomOp *) -> const char * { return nullptr; };
        GetInputTypeCount = [](const OrtCustomOp *) -> size_t { return 4; };
        GetInputType = [](const OrtCustomOp *, size_t i) {
            return i % 2 ? ONNX_TENSOR_ELEMENT_DATA_TYPE_INT8 : ONNX_TENSOR_ELEMENT_DATA_TYPE_UINT8;
        };
        GetOutputTypeCount = [](const OrtCustomOp *) -> size_t { return 1; };
        GetOutputType = [](const OrtCustomOp *, size_t) { return ONNX_TENSOR_ELEMENT_DATA_TYPE_INT32; };
        GetInputCharacteristic = [](const OrtCustomOp *, size_t i) {
            return i < 2 ? INPUT_OUTPUT_REQUIRED : INPUT_OUTPUT_OPTIONAL;
        };
        GetOutputCharacteristic = [](const OrtCustomOp *, size_t) { return INPUT_OUTPUT_REQUIRED; };
        GetInputMemoryType = [](const OrtCustomOp *, size_t) { return OrtMemTypeDefault; };
        GetStartVersion = [](const OrtCustomOp *) { return 10; };
        GetEndVersion = [](const OrtCustomOp *) { return 18; };
        CreateKernelV2 = [](const OrtCustomOp *op, const OrtApi *, const OrtKernelInfo *info, void **out) -> OrtStatus * {
            try {
                *out = static_cast<MatrixOp *>(const_cast<OrtCustomOp *>(op))->prepare(info);
                return nullptr;
            } catch (...) { failure = "PROJECTION_PREPARE"; return api->CreateStatus(ORT_FAIL, "unsupported projection"); }
        };
        KernelComputeV2 = [](void *kernel, OrtKernelContext *context) -> OrtStatus * {
            try {
                compute(*static_cast<Kernel *>(kernel), context);
                return nullptr;
            } catch (...) { failure = "PROJECTION_RUN"; return api->CreateStatus(ORT_FAIL, "projection execution failed"); }
        };
        KernelDestroy = [](void *kernel) { delete static_cast<Kernel *>(kernel); };
        check(api->CreateCustomOpDomain("", &domain.value));
        check(api->CustomOpDomain_Add(domain.value, this));
        check(api->AddCustomOpDomain(options, domain.value));
        // Preserve MatMulInteger nodes instead of fusing them into CPU-only kernels.
        check(api->SetSessionGraphOptimizationLevel(options, ORT_ENABLE_BASIC));
    }
};

struct Model {
    int vocab;
    Handle<OrtEnv> env{nullptr, api->ReleaseEnv};
    std::unique_ptr<MatrixOp> op;
    Handle<OrtSession> session{nullptr, api->ReleaseSession};
    Handle<OrtMemoryInfo> memory{nullptr, api->ReleaseMemoryInfo};

    Model(int fd, int size, std::unique_ptr<keyboard::Accelerator> accelerator = {}, bool reference = false) : vocab(size) {
        struct stat info{};
        if (size < 5 || size > 16384 || fstat(fd, &info) || !S_ISREG(info.st_mode) ||
            info.st_size <= 0 || info.st_size > 128 * 1024 * 1024) throw std::invalid_argument("model");
        check(api->CreateEnv(ORT_LOGGING_LEVEL_FATAL, "KeyboardLM", &env.value));
        Handle<OrtSessionOptions> options{nullptr, api->ReleaseSessionOptions};
        check(api->CreateSessionOptions(&options.value));
        check(api->SetIntraOpNumThreads(options.value, 2));
        check(api->AddSessionConfigEntry(options.value, "session.intra_op.allow_spinning", "0"));
        check(api->DisableCpuMemArena(options.value));
        if (reference) check(api->SetSessionGraphOptimizationLevel(options.value, ORT_ENABLE_BASIC));
        if (accelerator) op = std::make_unique<MatrixOp>(std::move(accelerator), options.value);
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
        if (op) op->completed = 0;
        check(api->Run(session.value, nullptr, names, &input.value, 1, outputs, 1, &output.value));
        if (op && (!op->completed || op->completed != op->prepared)) {
            failure = "PROJECTION_COUNT_" + std::to_string(op->completed) + "_" + std::to_string(op->prepared);
            throw std::runtime_error("incomplete hardware execution");
        }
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
// The CPU graph consumes only the unmatched suffix. ONNX Runtime owns the
// kernels, but the caller owns and bounds every KV and logit output buffer.
struct CpuDecoder final : keyboard::Decoder {
    Model session;
    std::vector<float> kv, prefix, added, scores;
    explicit CpuDecoder(int fd, keyboard::Shape shape)
        : Decoder(shape), session(fd, shape.vocab), kv(shape.history()) {}

    void clear() override {
        Decoder::clear();
        for (auto *v : {&kv, &prefix, &added, &scores}) std::fill(v->begin(), v->end(), 0.f);
    }

    const float *step(const jlong *ids, int past, int count, int first, keyboard::Branches tree) override {
        constexpr auto f32 = ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT;
        constexpr auto i64 = ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64;
        const int n = 2 * shape.layers, d = shape.kv, out = count - first;
        std::vector<int64_t> position(count), selected(out);
        std::vector<float> mask(count * (past + count), 0);
        for (int i = 0; i < count; ++i) {
            position[i] = tree.position(past + i);
            auto row = mask.begin() + i * (past + count);
            std::fill(row + tree.shared, row + tree.start(past+i), -10000.f);
            std::fill(mask.begin() + i * (past + count) + past + i + 1,
                      mask.begin() + (i + 1) * (past + count), -10000.f);
        }
        for (int i = 0; i < out; ++i) selected[i] = first + i;
        prefix.resize(std::max(1, n * past * d));
        added.resize(n * count * d);
        scores.resize(out * shape.vocab);
        for (int i = 0; i < n; ++i)
            std::copy_n(kv.data() + i * shape.limit * d, past * d, prefix.data() + i * past * d);

        struct Values {
            OrtValue *data[8]{};
            ~Values() { for (auto *v : data) if (v) api->ReleaseValue(v); }
        } values;
        auto bind = [&](int slot, void *ptr, std::initializer_list<int64_t> dims, ONNXTensorElementDataType type) {
            size_t bytes = type == f32 ? 4 : 8;
            for (auto dim : dims) bytes *= dim;
            check(api->CreateTensorWithDataAsOrtValue(session.memory.value, ptr, bytes, dims.begin(),
                                                      dims.size(), type, &values.data[slot]));
        };
        bind(0, const_cast<jlong *>(ids), {count}, i64);
        bind(1, position.data(), {count}, i64);
        bind(2, prefix.data(), {n,past,d}, f32);
        bind(3, mask.data(), {count,past+count}, f32);
        bind(4, selected.data(), {out}, i64);
        bind(5, scores.data(), {out,shape.vocab}, f32);
        bind(6, added.data(), {n,count,d}, f32);
        const char *names[] = {"input_ids","positions","past","mask","selected"};
        const char *outputs[] = {"logits","present","state"};
        std::vector<float> state;
        if (shape.unified) {
            state.resize(out*shape.d);
            bind(7,state.data(),{out,shape.d},f32);
        }
        check(api->Run(session.session.value, nullptr, names, values.data, 5, outputs, shape.unified ? 3 : 2, values.data+5));
        if (shape.unified) std::copy_n(state.end()-shape.d,shape.d,lastHidden.begin());
        if (!std::all_of(added.begin(), added.end(), [](float x){ return std::isfinite(x); }))
            throw std::runtime_error("KV_NONFINITE");
        for (int i = 0; i < n; ++i)
            std::copy_n(added.data() + i * count * d, count * d,
                        kv.data() + (i * shape.limit + past) * d);
        return scores.data();
    }
};

std::unique_ptr<keyboard::Decoder> decoder;
// Access serialized by the isolated service.
std::unique_ptr<Model> model, joint, draft;
int jointWidth() { return decoder && decoder->shape.unified ? 1120 : 530; }
std::vector<float> rankJoint(Model &graph, jlong *packed) {
    const int width=jointWidth();
    for (int i = 0; i < width; ++i) {
        if (width == 1120) {
            const bool feature=i>=352 && (i-352)%48>=32;
            int maximum=i<64 ? 16383 : i<192 ? 31 : i<224 ? 511 : i<352 ? 32 : 16383;
            if (packed[i] < (feature ? -3200 : 0) || packed[i] > maximum)
                throw std::invalid_argument("alignment range");
            continue;
        }
        bool fields = i >= 146 && (i - 146) % 24 >= 16;
        int upper = i >= 65 && i < 146 ? 27 : 8191;
        if (packed[i] < (fields ? -3200 : 0) || packed[i] > upper)
            throw std::invalid_argument("joint range");
    }
    const int64_t dims[] = {1, width};
    Handle<OrtValue> input{nullptr, api->ReleaseValue}, output{nullptr, api->ReleaseValue};
    check(api->CreateTensorWithDataAsOrtValue(graph.memory.value, packed, width * sizeof(jlong),
            dims, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &input.value));
    const char *names[] = {"packed"}, *outputs[] = {"scores"};
    check(api->Run(graph.session.value, nullptr, names, &input.value, 1, outputs, 1, &output.value));
    if (MatrixOp::shape(output.value, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT) != std::vector<int64_t>{1,16,3})
        throw std::runtime_error("joint output");
    const float *scores = MatrixOp::data<float>(output.value);
    if (!std::all_of(scores, scores + 48, [](float x) { return std::isfinite(x); }))
        throw std::runtime_error("joint nonfinite");
    return {scores, scores + 48};
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_open(
        JNIEnv *env, jobject, jint fd, jint vocab, jint layers, jint backend, jobject device, jobject arena) {
    failure = "ORT_API";
    if (!api) return false;
    draft.reset(); joint.reset();
    model.reset();
    decoder.reset();
    try {
        std::unique_ptr<keyboard::Accelerator> accelerator;
        if (backend != 0) {
            failure = "PROJECTION_BIND";
            if (backend < 1 || backend > 3 || layers < 1 || layers > 16) return false;
            accelerator = keyboard::remoteDevice(env, device, arena);
        }
        // Synthetic input only. Never hold two sets of ORT model allocations.
        std::vector<jlong> sample{2, 4};
        std::vector<float> expected;
        if (accelerator) {
            failure = "CPU_REFERENCE";
            expected = Model(fd, vocab, nullptr, true).run(sample, 1, {});
        }
        failure = "ORT_SESSION";
        auto candidate = std::make_unique<Model>(fd, vocab, std::move(accelerator));
        failure = "MODEL_RUN";
        auto actual = candidate->run(sample, 1, {});
        failure = "NON_FINITE";
        if (!std::all_of(actual.begin(), actual.end(), [](float x) { return std::isfinite(x); })) return false;
        if (candidate->op) {
            failure = "PROJECTION_LAYERS_" + std::to_string(candidate->op->completed);
            if (candidate->op->completed != 4 * layers || actual.size() != expected.size()) return false;
            // Check integer-exact Vulkan and bounded-error FP16 NPU execution.
            failure = "VERIFY_MAX";
            double squared = 0;
            for (size_t i = 0; i < actual.size(); ++i) {
                double delta = double(actual[i]) - expected[i];
                if (!std::isfinite(delta) || std::abs(delta) > (backend == 1 ? 0.001 : 0.75)) return false;
                squared += delta * delta;
            }
            failure = "VERIFY_RMS";
            if (squared > actual.size() * 0.15 * 0.15) return false;
        }
        model = std::move(candidate);
        failure.clear();
        return true;
    } catch (...) { return false; }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_openDevices(
        JNIEnv *env, jobject, jint cpu, jint hardware, jint layers, jint backend, jobject device, jobject arena) {
    draft.reset(); joint.reset();
    model.reset();
    decoder.reset();
    failure = "ORT_API";
    if (!api) return false;
    try {
        const keyboard::Shape shape(layers);
        failure = "CPU_REFERENCE";
        std::unique_ptr<keyboard::Decoder> reference = std::make_unique<CpuDecoder>(cpu, shape);
        // Use both short and long requests, then a one-token continuation. Do
        // not let benchmark or verification inputs prime a live editor.
        // IDs 4..127 are reserved in the mixed vocabulary, followed by byte fallback.
        const jlong first = shape.unified ? 512 : 4;
        std::vector<jlong> ids{2,first,first+3,first+12};
        std::vector<std::vector<float>> expected;
        for (int length : {4,16,32,33}) {
            while (int(ids.size()) < length) ids.push_back(first + (ids.size() * 37) % 991);
            reference->clear();
            expected.push_back(reference->run(ids, 1, {}));
        }
        if (!backend) {
            reference->clear();
            decoder = std::move(reference);
        } else {
            reference.reset();
            failure = "GRAPH_LOAD";
            auto candidate = keyboard::graphDecoder(env, device, arena, shape, backend, hardware);
            int sample = 0;
            for (int length : {4,16,32,33}) {
                if (length != 33) candidate->clear();
                failure = "GRAPH_RUN";
                auto result = candidate->run(std::vector<jlong>(ids.begin(), ids.begin()+length), 1, {});
                const auto &baseline = expected[sample++];
                double square = 0;
                failure = "GRAPH_VERIFY_MAX";
                for (int i = 0; i < shape.vocab; ++i) {
                    double diff = double(result[i]) - baseline[i];
                    if (!std::isfinite(diff) || std::abs(diff) > (backend == 1 ? 1.2 : 3.0)) return false;
                    square += diff * diff;
                }
                failure = "GRAPH_VERIFY_RMS";
                const double limit = backend == 1 ? .25 : .55;
                if (square > result.size() * limit * limit) return false;
            }
            candidate->clear();
            decoder = std::move(candidate);
        }
        failure.clear();
        return true;
    } catch (...) { return false; }
}

static std::vector<float> proposals(Model &graph, std::vector<float> &hidden) {
    const int64_t dims[]={1,512};
    if (hidden.size()!=512 || !std::all_of(hidden.begin(),hidden.end(),[](float x){return std::isfinite(x);}))
        throw std::invalid_argument("draft state");
    Handle<OrtValue> x{nullptr,api->ReleaseValue}, y{nullptr,api->ReleaseValue};
    check(api->CreateTensorWithDataAsOrtValue(graph.memory.value, hidden.data(), 512*sizeof(float),
            dims, 2, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &x.value));
    const char *names[]={"state"}, *outputs[]={"draft"};
    check(api->Run(graph.session.value,nullptr,names,&x.value,1,outputs,1,&y.value));
    if (MatrixOp::shape(y.value, ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT)!=std::vector<int64_t>{1,34})
        throw std::invalid_argument("draft output");
    const float *data=MatrixOp::data<float>(y.value);
    for (int i=0;i<34;++i)
        if (!std::isfinite(data[i]) || data[i]<0 || (i<16 ? (data[i]>=16384 || std::floor(data[i])!=data[i]) : data[i]>1))
            throw std::invalid_argument("draft value");
    return {data,data+34};
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_openDraft(JNIEnv *, jobject, jint fd) {
    draft.reset();
    failure = "ORT_SESSION";
    struct stat info{};
    if (!decoder || !decoder->shape.unified || !joint || fstat(fd,&info) || info.st_size > 12*1024*1024) return false;
    try {
        auto graph = std::make_unique<Model>(fd,decoder->shape.vocab);
        proposals(*graph,decoder->lastHidden);
        draft=std::move(graph);
        failure.clear();
        return true;
    } catch (...) { return false; }
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_draft(JNIEnv *env,jobject) {
    if (!decoder || !draft || !decoder->used) return nullptr;
    failure = "ORT_INFER";
    try {
        auto scores=proposals(*draft,decoder->lastHidden);
        auto array=env->NewFloatArray(scores.size());
        if (array) env->SetFloatArrayRegion(array,0,scores.size(),scores.data());
        failure.clear();
        return array;
    } catch (...) { return nullptr; }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_openJoint(JNIEnv *, jobject, jint fd) {
    draft.reset(); joint.reset();
    failure = "ORT_SESSION";
    struct stat info{};
    if (!decoder || fstat(fd, &info) || info.st_size > 8 * 1024 * 1024) return false;
    try {
        auto graph = std::make_unique<Model>(fd, keyboard::vocabulary);
        jlong sample[1120]{};
        sample[0] = 2;
        if (decoder->shape.unified) { sample[64]=1; sample[192]=2; sample[224]=1; sample[352]=500; }
        else { sample[65]=27; sample[146]=4; }
        rankJoint(*graph, sample);
        joint = std::move(graph);
        failure.clear();
        return true;
    } catch (...) { return false; }
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_rank(JNIEnv *env, jobject, jlongArray input) {
    failure = "INPUT_SHAPE";
    if (!joint || !input || env->GetArrayLength(input) != jointWidth()) return nullptr;
    jlong packed[1120];
    env->GetLongArrayRegion(input, 0, jointWidth(), packed);
    try {
        failure = "ORT_INFER";
        auto scores = rankJoint(*joint, packed);
        auto array = env->NewFloatArray(scores.size());
        if (array) env->SetFloatArrayRegion(array, 0, scores.size(), scores.data());
        failure.clear();
        return array;
    } catch (...) { return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_resetHistory(JNIEnv *, jobject) {
    if (decoder) decoder->clear();
}

extern "C" JNIEXPORT jstring JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_failure(JNIEnv *env, jobject) {
    return env->NewStringUTF(failure.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_close(JNIEnv *, jobject) { draft.reset(); joint.reset(); model.reset(); decoder.reset(); }

extern "C" JNIEXPORT jfloatArray JNICALL
Java_ing_fuyaoskyrocket_keyboard_lm_NativeText_infer(
        JNIEnv *env, jobject, jlongArray ids, jint rows, jintArray targets) {
    failure = "INPUT_SHAPE";
    if ((!model && !decoder) || !ids || !targets || rows < 1 || rows > 8) return nullptr;
    const int n = env->GetArrayLength(ids), m = env->GetArrayLength(targets);
    if (n < rows || n % rows || n / rows > (decoder ? decoder->shape.limit : 128) || (m && m != n)) return nullptr;
    try {
        std::vector<jlong> tokens(n);
        std::vector<jint> labels(m);
        env->GetLongArrayRegion(ids, 0, n, tokens.data());
        if (m) env->GetIntArrayRegion(targets, 0, m, labels.data());
        failure = "ORT_INFER";
        auto result = decoder ? decoder->run(tokens, rows, labels, joint != nullptr) : model->run(tokens, rows, labels);
        for (float f : result) if (!std::isfinite(f)) return nullptr;
        auto out = env->NewFloatArray(result.size());
        if (out) env->SetFloatArrayRegion(out, 0, result.size(), result.data());
        failure.clear();
        return out;
    } catch (...) { return nullptr; }
}
