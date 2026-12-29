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
    // GQA uses code 4000 + depth. Legacy depth 6 still means 384-wide MHA.
    bool unified;
    int layers, d, limit, vocab, kv, heads, ffn;

    explicit Shape(int depth) : unified(depth == 4006 || depth == 4012 || depth == 4016) {
        if (unified) depth -= 4000;
        else if (depth != 4 && depth != 6 && depth != 8 && depth != 10)
            throw std::invalid_argument("GRAPH_DEPTH");
        layers = depth;
        d = unified ? 512 : depth * headSize;
        heads = d / headSize;
        kv = unified ? d/2 : d;
        ffn = !unified ? 4*d : depth == 6 ? 1408 : depth == 12 ? 1344 : 1472;
        limit = unified ? 256 : context;
        vocab = unified ? 16384 : vocabulary;
    }
    int code() const { return unified ? 4000 + layers : layers; }
    size_t history() const { return 2 * layers * limit * kv; }
    size_t embedding() const { return (vocab + (unified ? 0 : limit)) * d; }
    size_t bytes(int backend) const {
        const size_t weights = (d + 2*kv + d + (unified ? 3 : 2)*ffn) * d * layers + vocab * d;
        const size_t channels = (2*d + 2*kv + (unified ? 2 : 1)*ffn + d) * layers + vocab;
        const size_t norms = 4 * d * (2 * layers + 1);
        if (backend == 1) return norms + 2 * (weights + channels);
        if (backend == 3) return norms + weights + 8 * channels + 8 * (4 * layers + 1);
        throw std::invalid_argument("GRAPH_BACKEND");
    }
};

// Multiple equally wide candidate sequences can share their common prefix.
// A suffix must never attend to a sibling or inherit its position numbers.
struct Branches {
    int shared, span;
    int start(int t) const {
        return t < shared || !span ? shared : shared + (t-shared)/span*span;
    }
    int position(int t) const { return t - start(t) + shared; }
};

// One shared arena per model. K and V have [2*layers,128,width] shape;
// only positions before 'past' may influence this forward pass.
struct Sequence {
    Shape shape;
    Branches branches;
    int past, count, first;
    float *cache, *input, *output;
    Sequence(Shape s, int prefix, int length, int start, uint8_t *base, Branches tree)
        : shape(s), branches(tree), past(prefix), count(length), first(start), cache(reinterpret_cast<float *>(base)),
          input(cache + shape.history()), output(input + shape.limit * shape.d) {
        const int context = shape.limit;
        if (past < 0 || past >= context || count < 1 || count > context - past ||
            first < 0 || first >= count) throw std::invalid_argument("GRAPH_SHAPE");
        if (tree.shared < past || tree.shared > past+count || tree.span < 0 || tree.span > context)
            throw std::invalid_argument("GRAPH_BRANCHES");
        int tails = past + count - tree.shared;
        if (tree.span ? (!tails || tails % tree.span || tails / tree.span > 8) : tails != 0)
            throw std::invalid_argument("GRAPH_SPAN");
    }
    float *kv(int plane) const { return cache + plane * shape.limit * shape.kv; }
};
constexpr size_t graphArenaBytes = 25 * 1024 * 1024;
static_assert((32 * 256 * 256 + 256 * 512 + 256 * 16384) * sizeof(float) <= graphArenaBytes);
static_assert((2 * 10 * context * 640 + context * 640 + context * vocabulary) * sizeof(float)
              <= graphArenaBytes);

struct Graph {
    virtual ~Graph() = default;
    virtual void forward(Sequence seq) = 0;
    // Publish a newly compiled context only after numerical verification.
    virtual void verified() {}
};

std::unique_ptr<Graph> vulkanGraph(Accelerator &, Shape, const std::vector<uint8_t> &);
std::unique_ptr<Graph> htpGraph(Accelerator &, Shape, const std::vector<uint8_t> &, const std::string &);
} // namespace keyboard
