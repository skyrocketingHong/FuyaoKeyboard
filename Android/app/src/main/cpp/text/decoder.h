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
    std::vector<float> lastHidden;
    explicit Decoder(Shape shape) : shape(shape), previous(shape.limit, 0), lastHidden(shape.unified ? shape.d : 0) {}
    virtual ~Decoder() = default;
    int used = 0;
    virtual void clear() {
        used = 0;
        std::fill(lastHidden.begin(), lastHidden.end(), 0.f);
        std::fill(previous.begin(), previous.end(), 0);
    }
    virtual const float *step(const jlong *ids, int past, int count, int first, Branches tree) = 0;

    const float *decode(const jlong *ids, int length, int selected, Branches tree) {
        int past = 0;
        while (past < used && past < std::min(selected, tree.shared) && previous[past] == ids[past]) ++past;
        used = 0;
        const auto *result = step(ids + past, past, length - past, selected - past, tree);
        if (!std::all_of(result, result + (length - selected) * shape.vocab,
                         [](float x) { return std::isfinite(x); })) throw std::runtime_error("GRAPH_NONFINITE");
        // Only the first path is a contiguous linear sequence in KV storage.
        used = tree.shared + tree.span;
        std::copy_n(ids, used, previous.data());
        return result;
    }

    std::vector<float> run(const std::vector<jlong> &ids, int rows, const std::vector<jint> &targets, bool topThree = false) {
        const int vocabulary = shape.vocab, context = shape.limit;
        if (std::any_of(ids.begin(), ids.end(), [vocabulary](jlong id) { return id < 0 || id >= vocabulary; }))
            throw std::invalid_argument("TOKEN_RANGE");
        const int width = int(ids.size()) / rows;
        std::vector<float> result;
        for (int row = 0; row < rows;) {
            const auto *start = ids.data() + row * width;
            int shared = width, batch = 1;
            while (row + batch < rows) {
                int match = 0;
                while (match < shared && start[match] == start[batch * width + match]) ++match;
                if (match + (batch + 1) * (width - match) > context) break;
                shared = match;
                ++batch;
            }
            int span = width - shared;
            std::vector<jlong> packed(start, start + width);
            for (int i = 1; i < batch; ++i)
                packed.insert(packed.end(), start + i*width + shared, start + (i+1)*width);
            int first = width - 1;
            if (!targets.empty()) for (int i=0; i<batch; ++i)
                for (int t=0; t<first; ++t)
                    if (targets[(row+i)*width+t]) first=t;
            auto *logits = decode(packed.data(), int(packed.size()), first, {shared,span});
            if (targets.empty() && rows == 1) return {logits, logits + vocabulary};
            // Equal prefixes share the same vocabulary projection and denominator.
            // Cache only until the next decode because unrelated requests may reuse
            // the same positions while carrying completely different labels.
            struct Normalizer { float peak; double logMass; bool ready; };
            std::vector<Normalizer> normalizers(!targets.empty() && batch > 1 ? shared : 0);
            for (int i = 0; i < batch; ++i) {
                double sum = 0;
                int scored = 0;
                for (int t = first; t < width; ++t) {
                    int index = (row+i)*width + t;
                    if (!targets.empty() && !targets[index]) continue;
                    int position = t < shared ? t : t + i*span;
                    const float *p = logits + (position - first) * vocabulary;
                    const int label = targets.empty() ? 0 : targets[index];
                    if (label < 0 || label >= vocabulary) throw std::invalid_argument("TARGET_RANGE");
                    auto *cached = position < int(normalizers.size()) ? &normalizers[position] : nullptr;
                    if (cached && cached->ready) {
                        sum += p[label] - cached->peak - cached->logMass;
                        ++scored;
                        continue;
                    }
                    auto best = std::max_element(p, p + vocabulary);
                    double z = 0;
                    for (int j = 0; j < vocabulary; ++j) z += std::exp(p[j] - *best);
                    if (targets.empty()) {
                        int leaders[3] = {0, 0, 0};
                        leaders[0] = int(best - p);
                        if (topThree) {
                            // Preserve the denominator over the entire vocabulary.
                            int second = -1, third = -1;
                            for (int j = 0; j < vocabulary; ++j) {
                                if (j == leaders[0]) continue;
                                if (second < 0 || p[j] > p[second]) {
                                    third = second;
                                    second = j;
                                } else if (third < 0 || p[j] > p[third]) third = j;
                            }
                            leaders[1] = second;
                            leaders[2] = third;
                        }
                        for (int j = 0; j < (topThree ? 3 : 1); ++j) {
                            result.push_back(float(leaders[j]));
                            result.push_back(float(std::exp(p[leaders[j]] - *best) / z));
                        }
                    } else {
                        const double logMass = std::log(z);
                        if (cached) *cached = {*best, logMass, true};
                        sum += p[label] - *best - logMass;
                        ++scored;
                    }
                }
                if (!targets.empty()) {
                    if (!scored) throw std::invalid_argument("NO_TARGET");
                    result.push_back(float(sum / scored));
                }
            }
            row += batch;
        }
        return result;
    }
};

std::unique_ptr<Decoder> graphDecoder(JNIEnv *, jobject, jobject, Shape, int backend, int fd);
} // namespace keyboard
