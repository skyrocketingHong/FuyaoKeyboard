// SPDX-License-Identifier: LGPL-2.1-or-later
// Standalone, model-free regression test for packing and KV invalidation.
#include "decoder.h"
#include <array>
#include <cassert>
#include <iostream>

namespace {
using namespace keyboard;

struct Probe : Decoder {
    std::array<int, context> codes{};
    std::vector<float> values;
    int calls = 0, reused = 0;
    Probe() : Decoder(Shape(4)) {}

    const float *step(const jlong *ids, int past, int count, int first, Branches tree) override {
        ++calls;
        reused = past;
        assert(past + count <= context);
        values.assign((count-first)*vocabulary, -10.f);
        for (int i = 0; i < count; ++i) {
            int t = past + i, pos = tree.position(t);
            codes[t] = int(ids[i]) + pos;
            int total = 0;
            for (int j = 0; j <= t; ++j) {
                if (j < tree.shared || j >= tree.start(t)) total += codes[j];
            }
            if (i >= first) values[(i-first)*vocabulary+1] = float(total % 31) / 8;
        }
        return values.data();
    }
};

void compare(int rows, int width, int prefix) {
    std::vector<jlong> ids;
    std::vector<jint> labels;
    for (int row = 0; row < rows; ++row) {
        for (int t = 0; t < width; ++t) {
            ids.push_back(2 + t + (t < prefix ? 0 : row * 100));
            labels.push_back(t >= width - 1 - row%3 ? 1 : 0);
        }
    }
    Probe packed;
    auto actual = packed.run(ids, rows, labels);
    if (prefix + rows*(width-prefix) <= context) assert(packed.calls == 1);
    assert(packed.used == width);
    for (int row = 0; row < rows; ++row) {
        auto start = ids.begin()+row*width;
        auto target = labels.begin()+row*width;
        Probe single;
        auto result = single.run({start, start+width}, 1, {target, target+width});
        assert(result[0] == actual[row]);
    }
    auto words = packed.run(ids, rows, {});
    assert(words.size() == size_t(rows*2));
    auto top = packed.run(ids, rows, {}, true);
    assert(top.size() == size_t(rows*6));
    for (int i = 0; i < rows; ++i) {
        assert(top[6*i] == words[2*i] && top[6*i + 1] == words[2*i + 1]);
        assert(top[6*i+2] == 0 && top[6*i+4] == 2);
        assert(top[6*i+1] >= top[6*i+3] && top[6*i+3] >= top[6*i+5]);
    }
    for (int row = 0; row < rows; ++row) assert(words[2*row] == 1);
}
}

int main() {
    for (int code : {4006, 4012, 4016}) {
        Shape shape(code);
        assert(shape.unified && shape.code() == code && shape.layers == code - 4000);
        assert(shape.ffn == (code == 4006 ? 1408 : code == 4012 ? 1344 : 1472));
        assert(shape.d == 512 && shape.kv == 256 && shape.heads == 8 && shape.vocab == 16384);
        std::vector<uint8_t> arena(graphArenaBytes);
        Sequence seq(shape, 0, 256, 0, arena.data(), {256,0});
        std::fill_n(seq.output, shape.vocab * seq.count, 0.0f);
    }
    for (int code : {12, 16, 4004, 4010, 4014, 4020}) {
        try { Shape bad(code); assert(false); } catch (const std::invalid_argument &) {}
    }
    for (int width : {1,4,16,32,33,64,127,128})
        for (int prefix : {0,width/2,width-1,width})
            for (int rows : {2,4,8}) compare(rows,width,prefix);
    Probe probe;
    probe.run({2,8,9},1,{});
    probe.run({2,8,9,7},1,{});
    assert(probe.reused==3);
    probe.run({2,8,9,7},1,{0,1,1,0});
    assert(probe.reused==1);
    probe.run({8,9,7},1,{});
    assert(probe.reused==0);
    probe.clear();
    assert(probe.used==0 && std::all_of(probe.previous.begin(),probe.previous.end(),[](auto v){return !v;}));
    std::cout << "96 branch layouts, target positions, history reuse and reset passed\n";
}
