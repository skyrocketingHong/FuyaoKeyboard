// SPDX-License-Identifier: LGPL-2.1-or-later
#pragma once

#include <cstdint>
#include <memory>
#include <string>

namespace keyboard {

// FuyaoKeyboardLM's dynamic INT8 projections have per-output symmetric
// weights and a single dynamic activation zero point. ORT owns the graph,
// quantization, shape propagation, attention and output scoring.
struct Projection {
    virtual ~Projection() = default;
    virtual void multiply(const uint8_t *input, int rows, int zero, int32_t *output) = 0;
};

struct Accelerator {
    std::string name;
    virtual ~Accelerator() = default;
    virtual std::unique_ptr<Projection> prepare(const int8_t *weights, int inner, int columns) = 0;
};

std::unique_ptr<Accelerator> vulkan();
std::unique_ptr<Accelerator> neuralNetworks();
std::unique_ptr<Accelerator> qnnHtp(const std::string &dir);

} // namespace keyboard
