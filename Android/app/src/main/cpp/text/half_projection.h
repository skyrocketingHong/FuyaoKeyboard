// SPDX-License-Identifier: LGPL-2.1-or-later
#pragma once
#include "accelerator.h"
#include <algorithm>
#include <cmath>
#include <stdexcept>
#include <vector>

namespace keyboard {

// A fixed tile works on drivers without dynamic batch support. Both HTP and
// NNAPI accept [outputs, inputs] weights and a zero bias for a dense layer.
struct HalfProjection : Projection {
    using Half = _Float16;
    static constexpr uint32_t tile = 64;
    const int inner, columns;
    std::vector<Half> weight, bias;

    HalfProjection(const int8_t *src, int k, int n)
        : inner(k), columns(n), weight(size_t(k) * n), bias(n, 0) {
        for (int j = 0; j < n; ++j)
            for (int i = 0; i < k; ++i) weight[j * k + i] = src[i * n + j] / 128.f;
    }

    virtual void execute(Half *input, Half *output) = 0;

    void multiply(const uint8_t *src, int rows, int zero, int32_t *dst) final {
        // Scale by exact powers of two to avoid overflowing FP16. Restore the
        // integer accumulator scale before ORT applies its quantization scales.
        std::vector<Half> input(tile * inner), output(tile * columns);
        for (int start = 0; start < rows; start += tile) {
            int m = std::min(rows - start, int(tile));
            for (int i = 0; i < m * inner; ++i) input[i] = (src[start * inner + i] - zero) / 256.f;
            std::fill(input.begin() + m * inner, input.end(), 0);
            execute(input.data(), output.data());
            for (int i = 0; i < m * columns; ++i) {
                float dot = float(output[i]);
                if (!std::isfinite(dot) || std::abs(dot) > inner) throw std::runtime_error("FC_INVALID_OUTPUT");
                dst[start * columns + i] = static_cast<int32_t>(std::round(dot * 32768.f));
            }
        }
    }
};

} // namespace keyboard
