// SPDX-License-Identifier: LGPL-2.1-or-later
#pragma once
#include "accelerator.h"
#include <cmath>
#include <cstddef>
#include <stdexcept>
#include <vector>

namespace keyboard {

// Version 2 accepts exactly the four public architectures. File headers, token
// lookup and ONNX stay in the isolated service. The driver only sees tensors.
constexpr int context = 128, vocabulary = 8192, headSize = 64;
using Half = _Float16;

struct Shape {
    int layers, d;
    explicit Shape(int depth) : layers(depth), d(0) {
        if (depth != 4 && depth != 6 && depth != 8 && depth != 10)
            throw std::invalid_argument("GRAPH_DEPTH");
        d = depth * headSize;
    }
    size_t history() const { return 2 * layers * context * d; }
    size_t embedding() const { return (vocabulary + context) * d; }
    size_t bytes(int backend) const {
        const size_t weights = 12 * d * d * layers + vocabulary * d;
        const size_t channels = 9 * d * layers + vocabulary;
        const size_t norms = 4 * d * (2 * layers + 1);
        if (backend == 1) return norms + 2 * (weights + channels);
        if (backend == 3) return norms + weights + 8 * channels + 8 * (4 * layers + 1);
        throw std::invalid_argument("GRAPH_BACKEND");
    }
};

// One shared arena per model. K and V have [2*layers,128,width] shape;
// only positions before 'past' may influence this forward pass.
struct Sequence {
    Shape shape;
    int past, count, first;
    float *cache, *input, *output;
    Sequence(Shape s, int prefix, int length, int start, uint8_t *base)
        : shape(s), past(prefix), count(length), first(start), cache(reinterpret_cast<float *>(base)),
          input(cache + shape.history()), output(input + context * shape.d) {
        if (past < 0 || past >= context || count < 1 || count > context - past ||
            first < 0 || first >= count) throw std::invalid_argument("GRAPH_SHAPE");
    }
    float *kv(int plane) const { return cache + plane * context * shape.d; }
};
static_assert((2 * 10 * context * 640 + context * 640 + context * vocabulary) * sizeof(float)
              <= 20 * 1024 * 1024);

struct Graph {
    virtual ~Graph() = default;
    virtual void forward(Sequence seq) = 0;
    // Publish a newly compiled context only after numerical verification.
    virtual void verified() {}
};

std::unique_ptr<Graph> vulkanGraph(Accelerator &, Shape, const std::vector<uint8_t> &);
std::unique_ptr<Graph> htpGraph(Accelerator &, Shape, const std::vector<uint8_t> &, const std::string &);
} // namespace keyboard
