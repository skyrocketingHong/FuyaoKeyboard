// SPDX-License-Identifier: LGPL-2.1-or-later
#include "accelerator.h"
#include <android/NeuralNetworks.h>
#include <algorithm>
#include <cmath>
#include <stdexcept>
#include <vector>

namespace keyboard {
namespace {

void checked(int status) {
    if (status != ANEURALNETWORKS_NO_ERROR) throw std::runtime_error("NNAPI accelerator failed");
}

template<class T, void (*release)(T *)> struct Object {
    T *value = nullptr;
    ~Object() { if (value) release(value); }
};

using Half = _Float16;
constexpr uint32_t tile = 64;

// NNAPI can target one named hardware accelerator, without Android's implicit
// CPU fallback. Ask the driver to compile a static FC tile once per projection.
// The operands stay alive until every execution and the model are destroyed.
struct NeuralMatrix final : Projection {
    const int inner, columns;
    std::vector<Half> weight, bias;
    Object<ANeuralNetworksModel, ANeuralNetworksModel_free> model;
    Object<ANeuralNetworksCompilation, ANeuralNetworksCompilation_free> compilation;

    NeuralMatrix(const ANeuralNetworksDevice *device, const int8_t *src, int k, int n)
        : inner(k), columns(n), weight(size_t(k) * n), bias(n, 0) {
        // Multiplication by exact powers of two keeps the dot products within
        // FP16 range. Restore the integer accumulator scale on readback.
        for (int j = 0; j < n; ++j)
            for (int i = 0; i < k; ++i) weight[j * k + i] = src[i * n + j] / 128.f;

        checked(ANeuralNetworksModel_create(&model.value));
        auto tensor = [this](std::initializer_list<uint32_t> dims) {
            ANeuralNetworksOperandType type{ANEURALNETWORKS_TENSOR_FLOAT16, uint32_t(dims.size()), dims.begin(), 0, 0};
            checked(ANeuralNetworksModel_addOperand(model.value, &type));
        };
        tensor({tile, uint32_t(k)});
        tensor({uint32_t(n), uint32_t(k)});
        tensor({uint32_t(n)});
        ANeuralNetworksOperandType scalar{ANEURALNETWORKS_INT32, 0, nullptr, 0, 0};
        checked(ANeuralNetworksModel_addOperand(model.value, &scalar));
        tensor({tile, uint32_t(n)});
        const int32_t activation = ANEURALNETWORKS_FUSED_NONE;
        checked(ANeuralNetworksModel_setOperandValue(model.value, 1, weight.data(), weight.size() * sizeof(Half)));
        checked(ANeuralNetworksModel_setOperandValue(model.value, 2, bias.data(), bias.size() * sizeof(Half)));
        checked(ANeuralNetworksModel_setOperandValue(model.value, 3, &activation, sizeof(activation)));
        const uint32_t inputs[]{0, 1, 2, 3}, outputs[]{4};
        checked(ANeuralNetworksModel_addOperation(model.value, ANEURALNETWORKS_FULLY_CONNECTED, 4, inputs, 1, outputs));
        checked(ANeuralNetworksModel_identifyInputsAndOutputs(model.value, 1, inputs, 1, outputs));
        checked(ANeuralNetworksModel_finish(model.value));
        bool supported = false;
        checked(ANeuralNetworksModel_getSupportedOperationsForDevices(model.value, &device, 1, &supported));
        if (!supported) throw std::runtime_error("unsupported FC tile");
        checked(ANeuralNetworksCompilation_createForDevices(model.value, &device, 1, &compilation.value));
        checked(ANeuralNetworksCompilation_setPreference(compilation.value, ANEURALNETWORKS_PREFER_FAST_SINGLE_ANSWER));
        checked(ANeuralNetworksCompilation_setTimeout(compilation.value, 500000000));
        checked(ANeuralNetworksCompilation_finish(compilation.value));
    }

    void multiply(const uint8_t *src, int rows, int zero, int32_t *dst) override {
        std::vector<Half> input(tile * inner), output(tile * columns);
        for (int start = 0; start < rows; start += tile) {
            int m = std::min(rows - start, int(tile));
            for (int i = 0; i < m * inner; ++i) input[i] = (src[start * inner + i] - zero) / 256.f;
            std::fill(input.begin() + m * inner, input.end(), 0);
            Object<ANeuralNetworksExecution, ANeuralNetworksExecution_free> execution;
            checked(ANeuralNetworksExecution_create(compilation.value, &execution.value));
            checked(ANeuralNetworksExecution_setTimeout(execution.value, 100000000));
            checked(ANeuralNetworksExecution_setInput(execution.value, 0, nullptr, input.data(), input.size() * sizeof(Half)));
            checked(ANeuralNetworksExecution_setOutput(execution.value, 0, nullptr, output.data(), output.size() * sizeof(Half)));
            checked(ANeuralNetworksExecution_compute(execution.value));
            for (int i = 0; i < m * columns; ++i) {
                const float dot = float(output[i]);
                if (!std::isfinite(dot) || std::abs(dot) > inner) throw std::runtime_error("invalid FC output");
                dst[start * columns + i] = static_cast<int32_t>(std::round(dot * 32768.f));
            }
        }
    }
};

struct NeuralDevice final : Accelerator {
    const ANeuralNetworksDevice *device;
    explicit NeuralDevice(const ANeuralNetworksDevice *d) : device(d) {
        const char *label = nullptr;
        checked(ANeuralNetworksDevice_getName(d, &label));
        name = label ? label : "NNAPI";
    }

    std::unique_ptr<Projection> prepare(const int8_t *weights, int k, int n) override {
        return std::make_unique<NeuralMatrix>(device, weights, k, n);
    }
};

} // namespace

std::unique_ptr<Accelerator> neuralNetworks() {
    // NNAPI is optional on modern Android. Do not report an NNAPI CPU, GPU or
    // unknown device as an NPU. Expose the actual accelerator driver name.
    uint32_t count = 0;
    checked(ANeuralNetworks_getDeviceCount(&count));
    for (uint32_t i = 0; i < count; ++i) {
        ANeuralNetworksDevice *device = nullptr;
        int32_t type = 0;
        if (ANeuralNetworks_getDevice(i, &device) == ANEURALNETWORKS_NO_ERROR && device &&
            ANeuralNetworksDevice_getType(device, &type) == ANEURALNETWORKS_NO_ERROR &&
            type == ANEURALNETWORKS_DEVICE_ACCELERATOR) return std::make_unique<NeuralDevice>(device);
    }
    throw std::runtime_error("no dedicated NNAPI accelerator");
}
} // namespace keyboard
