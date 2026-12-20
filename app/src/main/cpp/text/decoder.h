// SPDX-License-Identifier: LGPL-2.1-or-later
#pragma once
#include "transformer.h"
#include <jni.h>
#include <algorithm>

namespace keyboard {

// The isolated service owns the token sequence and the exact prefix match.
// Reuse only positions preceding the first requested logit, including when
// several candidates fork from the same prefix or absolute positions shift.
struct Decoder {
    const Shape shape;
    std::vector<jlong> previous;
    explicit Decoder(Shape shape) : shape(shape), previous(context, 0) {}
    virtual ~Decoder() = default;
    int used = 0;
    virtual void clear() {
        used = 0;
        std::fill(previous.begin(), previous.end(), 0);
    }
    virtual const float *step(const jlong *ids, int past, int count, int first) = 0;

    const float *decode(const jlong *ids, int length, int selected) {
        int past = 0;
        while (past < used && past < selected && previous[past] == ids[past]) ++past;
        used = 0;
        const auto *result = step(ids + past, past, length - past, selected - past);
        if (!std::all_of(result, result + (length - selected) * vocabulary,
                         [](float x) { return std::isfinite(x); })) throw std::runtime_error("GRAPH_NONFINITE");
        std::copy_n(ids, length, previous.data());
        used = length;
        return result;
    }

    std::vector<float> run(const std::vector<jlong> &ids, int rows, const std::vector<jint> &targets) {
        if (std::any_of(ids.begin(), ids.end(), [](jlong id) { return id < 0 || id >= vocabulary; }))
            throw std::invalid_argument("TOKEN_RANGE");
        const int width = int(ids.size()) / rows;
        std::vector<float> result;
        for (int row = 0; row < rows; ++row) {
            const int base = row * width;
            int first = width - 1;
            if (!targets.empty()) {
                first = 0;
                while (first < width && !targets[base + first]) ++first;
                if (first == width) throw std::invalid_argument("NO_TARGET");
            }
            const float *logits = decode(ids.data() + base, width, first);
            if (targets.empty() && rows == 1) return {logits, logits + vocabulary};
            double sum = 0;
            int scored = 0;
            for (int t = first; t < width; ++t) {
                const float *p = logits + (t - first) * vocabulary;
                if (!targets.empty() && !targets[base + t]) continue;
                auto best = std::max_element(p, p + vocabulary);
                double z = 0;
                for (int i = 0; i < vocabulary; ++i) z += std::exp(p[i] - *best);
                if (targets.empty()) {
                    result.push_back(float(best - p));
                    result.push_back(float(1.0 / z));
                } else {
                    int label = targets[base + t];
                    if (label < 1 || label >= vocabulary) throw std::invalid_argument("TARGET_RANGE");
                    sum += p[label] - *best - std::log(z);
                    ++scored;
                }
            }
            if (scored) result.push_back(float(sum / scored));
        }
        return result;
    }
};

std::unique_ptr<Decoder> graphDecoder(JNIEnv *, jobject, jobject, Shape, int backend, int fd);
} // namespace keyboard
