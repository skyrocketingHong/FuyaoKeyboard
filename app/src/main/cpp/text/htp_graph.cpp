// SPDX-License-Identifier: LGPL-2.1-or-later
#include "transformer.h"
#include <QnnInterface.h>
#include <algorithm>
#include <array>
#include <cstdio>
#include <cstring>
#include <deque>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

namespace keyboard {
namespace {
using Api = QNN_INTERFACE_VER_TYPE;
using Tensor = Qnn_Tensor_t;
using Param = Qnn_Param_t;
using Dims = std::vector<uint32_t>;
constexpr std::array<uint32_t,4> buckets{1,4,16,32};
constexpr auto fp16 = QNN_DATATYPE_FLOAT_16;
constexpr auto native = QNN_TENSOR_TYPE_NATIVE;
constexpr auto fixed = QNN_TENSOR_TYPE_STATIC;
constexpr auto in = QNN_TENSOR_TYPE_APP_WRITE;
constexpr auto out = QNN_TENSOR_TYPE_APP_READ;

void check(const char *stage, Qnn_ErrorHandle_t result) {
    if (result != QNN_SUCCESS) {
        throw std::runtime_error(std::string("HTP_") + stage + "_" + std::to_string(QNN_GET_ERROR_CODE(result)));
    }
}

struct IO {
    std::string name;
    Dims dims;
    Tensor tensor = QNN_TENSOR_INIT;
    std::vector<Half> values;

    IO(std::string label, Dims shape, Qnn_TensorType_t type, uint32_t id)
        : name(std::move(label)), dims(std::move(shape)) {
        size_t size = 1;
        for (auto n : dims) size *= n;
        values.resize(size);
        auto &t = tensor.v1;
        t.name = name.c_str();
        t.id = id;
        t.rank = dims.size();
        t.dimensions = dims.data();
        t.type = type;
        t.dataType = fp16;
        t.memType = QNN_TENSORMEMTYPE_RAW;
        t.clientBuf = {values.data(), uint32_t(size * sizeof(Half))};
    }
};

// This signature is fixed by the APK, including on cache restore. Only tensor
// IDs and the opaque QAIRT binary are read from the app-private cache.
struct Program {
    Qnn_GraphHandle_t graph = nullptr;
    uint32_t n, d, layers, heads, kv, context, vocabulary, ffn;
    bool unified;
    std::string name;
    std::deque<IO> inputs, outputs;
    Program(uint32_t n, Shape s) : n(n), d(s.d), layers(s.layers), heads(s.heads), kv(s.kv), context(s.limit), vocabulary(s.vocab), ffn(s.ffn), unified(s.unified),
        name("keyboard_" + std::to_string(n)) {
        inputs.emplace_back("embedded", Dims{n,d}, in, 0);
        inputs.emplace_back("mask", Dims{1,n,context+n}, in, 0);
        for (uint32_t i = 0; i < 2*layers; ++i) {
            inputs.emplace_back("past"+std::to_string(i), Dims{context,kv}, in, 0);
            outputs.emplace_back("present"+std::to_string(i), Dims{1,n,kv}, out, 0);
        }
        if (unified) {
            for (auto label : {"cos", "sin", "negativeSin"})
                inputs.emplace_back(label,Dims{n,1,32},in,0);
            outputs.emplace_back("state",Dims{n,d},out,0);
        }
        outputs.emplace_back("logits", Dims{n,vocabulary}, out, 0);
    }

    void execute(const Api &api, Sequence seq, int offset, int rows) {
        const int past = seq.past + offset;
        auto &x = inputs[0].values;
        std::fill(x.begin(), x.end(), 0);
        std::copy_n(seq.input + offset*d, rows*d, x.begin());
        auto &mask = inputs[1].values;
        for (uint32_t i = 0; i < n; ++i) {
            auto row = mask.begin() + i * (context+n);
            std::fill_n(row, past, 0);
            std::fill(row+past, row+context, -10000);
            std::fill_n(row+context, i+1, 0);
            std::fill(row+context+i+1, row+context+n, -10000);
            // A branch can start in a previous tile. Mask siblings on both
            // sides of the gap between the 128 past slots and the new tile.
            if (int(i) < rows) {
                const int left = seq.branches.shared, right = seq.branches.start(past + int(i));
                if (left < past) std::fill(row+left, row+std::min(right,past), -10000);
                if (right > past && right > left)
                    std::fill(row+context+std::max(0,left-past), row+context+right-past, -10000);
            }
        }
        for (uint32_t i = 0; i < 2*layers; ++i) {
            auto &cache = inputs[2+i].values;
            std::copy_n(seq.kv(i), past*kv, cache.begin());
            std::fill(cache.begin() + past*kv, cache.end(), 0);
        }
        if (unified) {
            for (uint32_t i=0; i<n; ++i) for (uint32_t j=0; j<32; ++j) {
                const float angle=seq.branches.position(past+i)*std::pow(10000.f,-float(j)/32);
                inputs[2+2*layers].values[32*i+j]=std::cos(angle);
                inputs[3+2*layers].values[32*i+j]=std::sin(angle);
                inputs[4+2*layers].values[32*i+j]=-std::sin(angle);
            }
        }
        std::vector<Tensor> from, to;
        for (auto &arg : inputs) from.push_back(arg.tensor);
        for (auto &arg : outputs) to.push_back(arg.tensor);
        check("EXECUTE", api.graphExecute(graph, from.data(), from.size(), to.data(), to.size(), nullptr, nullptr));
        for (uint32_t i = 0; i < 2*layers; ++i)
            std::copy_n(outputs[i].values.begin(), rows*kv, seq.kv(i) + past*kv);
        if (unified) std::copy_n(outputs[2*layers].values.begin(),rows*d,seq.input+offset*d);
        const int skip = std::clamp(seq.first - offset, 0, rows);
        if (skip < rows)
            std::copy_n(outputs.back().values.begin() + skip*vocabulary, (rows-skip)*vocabulary,
                        seq.output + (offset + skip - seq.first)*vocabulary);
    }
};

struct Builder {
    const Api &api;
    Program &p;
    const std::vector<uint8_t> &weights;
    size_t cursor = 0;
    std::deque<std::string> names;
    std::deque<Dims> dims;
    std::deque<std::vector<Qnn_ScaleOffset_t>> scales;
    std::deque<Dims> constants;

    const char *label() {
        names.emplace_back("t" + std::to_string(names.size()));
        return names.back().c_str();
    }

    template<class T> T *take(size_t count) {
        const size_t bytes = count * sizeof(T);
        if (cursor + bytes > weights.size()) throw std::runtime_error("HTP_LAYOUT");
        auto *data = reinterpret_cast<const T *>(weights.data()+cursor);
        cursor += bytes;
        return const_cast<T *>(data);
    }

    Tensor tensor(Dims shape, Qnn_DataType_t dtype = fp16, void *data = nullptr,
                  uint32_t bytes = 0, float step = 0, Qnn_ScaleOffset_t *axis = nullptr) {
        Tensor value = QNN_TENSOR_INIT;
        auto &t = value.v1;
        t.name = label();
        t.type = data ? fixed : native;
        t.dataType = dtype;
        t.rank = shape.size();
        dims.emplace_back(std::move(shape));
        t.dimensions = dims.back().data();
        t.memType = QNN_TENSORMEMTYPE_RAW;
        t.clientBuf = {data,bytes};
        if (step || axis) {
            auto &q = t.quantizeParams;
            q.encodingDefinition = QNN_DEFINITION_DEFINED;
            if (axis) {
                q.quantizationEncoding = QNN_QUANTIZATION_ENCODING_AXIS_SCALE_OFFSET;
                q.axisScaleOffsetEncoding = {0, t.dimensions[0], axis};
            } else {
                q.quantizationEncoding = QNN_QUANTIZATION_ENCODING_SCALE_OFFSET;
                q.scaleOffsetEncoding = {step, dtype == QNN_DATATYPE_UFIXED_POINT_16 ? -32768 : -128};
            }
        }
        check("TENSOR",api.tensorCreateGraphTensor(p.graph,&value));
        return value;
    }

    Param indices(const char *key, Dims data) {
        constants.emplace_back(std::move(data));
        auto &words = constants.back();
        Param param = QNN_PARAM_INIT;
        param.paramType = QNN_PARAMTYPE_TENSOR;
        param.name = key;
        param.tensorParam = tensor({uint32_t(words.size())}, QNN_DATATYPE_UINT_32, words.data(), words.size()*4);
        return param;
    }

    Param scalar(const char *key, Qnn_DataType_t dtype, double number) {
        Param param = QNN_PARAM_INIT;
        param.name = key;
        param.paramType = QNN_PARAMTYPE_SCALAR;
        param.scalarParam.dataType = dtype;
        if (dtype == QNN_DATATYPE_FLOAT_32) param.scalarParam.floatValue = float(number);
        else if (dtype == QNN_DATATYPE_BOOL_8) param.scalarParam.bool8Value = number != 0;
        else param.scalarParam.uint32Value = uint32_t(number);
        return param;
    }

    Tensor node(const char *op, std::vector<Tensor> from, std::vector<Tensor> to, std::vector<Param> attrs = {}) {
        Qnn_OpConfig_t cfg = QNN_OPCONFIG_INIT;
        auto &v = cfg.v1;
        v.name = label();
        v.packageName = QNN_OP_PACKAGE_NAME_QTI_AISW;
        v.typeName = op;
        v.numOfInputs = from.size();
        v.inputTensors = from.data();
        v.numOfOutputs = to.size();
        v.outputTensors = to.data();
        v.numOfParams = attrs.size();
        v.params = attrs.empty() ? nullptr : attrs.data();
        auto status = api.graphAddNode(p.graph,cfg);
        if (status != QNN_SUCCESS) {
            std::string stage(op);
            for (auto &c : stage) if (c >= 'a' && c <= 'z') c -= 'a' - 'A';
            check(stage.c_str(), status);
        }
        return to.front();
    }

    Tensor norm(Tensor x) {
        auto w = tensor({p.d},fp16,take<Half>(p.d),p.d*2);
        auto b = tensor({p.d},fp16,take<Half>(p.d),p.d*2);
        return node(p.unified ? QNN_OP_RMS_NORM : QNN_OP_LAYER_NORM,{x,w,b},{tensor({p.n,p.d})},
                    {indices("axes",{1}),scalar("epsilon",QNN_DATATYPE_FLOAT_32,1e-5)});
    }

    // Per-output INT8 weights, calibrated affine UINT8 activations and INT32
    // bias with inputScale * weightScale. Q/DQ are nodes on HTP, not CPU loops.
    Tensor fc(Tensor x, uint32_t k, uint32_t n, bool head = false) {
        auto *range = take<float>(2);
        auto *w = take<int8_t>(k*n);
        auto *channel = take<float>(n);
        auto *bias = take<int32_t>(n);
        auto valid = [](float scale) { return scale > 0 && scale < 1e4f && std::isfinite(scale); };
        if (!valid(range[0]) || !valid(range[1])) throw std::runtime_error("HTP_SCALE");
        // Format 4 SwiGLU has a much wider dynamic range. Keep INT8 weights
        // and use A16, with 2x headroom over the calibrated A8 ranges.
        const auto activation = p.unified ? QNN_DATATYPE_UFIXED_POINT_16 : QNN_DATATYPE_UFIXED_POINT_8;
        const float inputScale = p.unified ? range[0]/128.f : range[0];
        const float outputScale = p.unified ? range[1]/128.f : range[1];
        if (p.unified && std::any_of(bias,bias+n,[](int32_t x){return x!=0;}))
            throw std::runtime_error("HTP_BIAS");
        scales.emplace_back(n);
        auto &ws = scales.back();
        scales.emplace_back(n);
        auto &bs = scales.back();
        for (uint32_t i=0; i<n; ++i) {
            if (!valid(channel[i]) || !valid(inputScale*channel[i])) throw std::runtime_error("HTP_SCALE");
            ws[i] = {channel[i],0};
            bs[i] = {inputScale*channel[i],0};
        }
        auto a = node(QNN_OP_QUANTIZE,{x},{tensor({p.n,k},activation,nullptr,0,inputScale)});
        auto weights8 = tensor({n,k},QNN_DATATYPE_SFIXED_POINT_8,w,k*n,0,ws.data());
        auto bias32 = tensor({n},QNN_DATATYPE_SFIXED_POINT_32,bias,n*4,0,bs.data());
        auto result = node(QNN_OP_FULLY_CONNECTED,{a,weights8,bias32},
                           {tensor({p.n,n},activation,nullptr,0,outputScale)});
        return node(QNN_OP_DEQUANTIZE,{result},{head ? p.outputs.back().tensor : tensor({p.n,n})});
    }

    Tensor reshape(Tensor x, Dims shape) {
        return node(QNN_OP_RESHAPE,{x},{tensor(shape)});
    }

    Tensor concat(Tensor a, Tensor b, Dims shape, uint32_t axis) {
        return node(QNN_OP_CONCAT,{a,b},{tensor(shape)},{scalar("axis",QNN_DATATYPE_UINT_32,axis)});
    }

    Tensor rotate(Tensor x, uint32_t width) {
        uint32_t h=width/64, rows=p.n*h, base=2+2*p.layers;
        auto left=tensor({rows,32}), right=tensor({rows,32});
        node(QNN_OP_SPLIT,{reshape(x,{rows,64})},{left,right},
             {scalar("axis",QNN_DATATYPE_UINT_32,1),indices("split_index",{32})});
        Dims shape{p.n,h,32};
        auto a=reshape(left,shape), b=reshape(right,shape);
        auto product = [&](Tensor t, int index) {
            return node(QNN_OP_ELEMENT_WISE_MULTIPLY,{t,p.inputs[base+index].tensor},{tensor(shape)});
        };
        auto l=node(QNN_OP_ELEMENT_WISE_ADD,{product(a,0),product(b,2)},{tensor(shape)});
        auto r=node(QNN_OP_ELEMENT_WISE_ADD,{product(b,0),product(a,1)},{tensor(shape)});
        return reshape(concat(l,r,{p.n,h,64},2),{p.n,width});
    }

    Tensor heads(Tensor x, uint32_t length, uint32_t count) {
        auto shaped = reshape(x,{length,count,headSize});
        auto result=node(QNN_OP_TRANSPOSE,{shaped},{tensor({count,length,headSize})},{indices("perm",{1,0,2})});
        if (count == p.heads) return result;
        auto flat=reshape(result,{count,length*headSize});
        return reshape(concat(flat,flat,{count,2*length*headSize},1),{p.heads,length,headSize});
    }

    Tensor append(Tensor x, uint32_t slot) {
        node(QNN_OP_RESHAPE,{x},{p.outputs[slot].tensor});
        auto merged = concat(p.inputs[slot+2].tensor,x,{p.context+p.n,p.kv},0);
        return heads(merged,p.context+p.n,p.kv/headSize);
    }

    void compile(Qnn_ContextHandle_t ctx) {
        check("GRAPH",api.graphCreate(ctx,p.name.c_str(),nullptr,&p.graph));
        for (auto *ports : {&p.inputs,&p.outputs}) {
            for (auto &port : *ports) {
                auto &t = port.tensor.v1;
                t.clientBuf = {nullptr,0};
                check("PORT",api.tensorCreateGraphTensor(p.graph,&port.tensor));
                t.clientBuf = {port.values.data(),uint32_t(port.values.size()*sizeof(Half))};
            }
        }
        Tensor x = p.inputs.front().tensor;
        const uint32_t n = p.n, d = p.d, h = p.heads, context = p.context;
        const Dims shape{n,d}, scores{h,n,context+n};
        for (uint32_t layer = 0; layer < p.layers; ++layer) {
            auto packed = fc(norm(x),d,d+2*p.kv);
            auto q = tensor(shape), k = tensor({n,p.kv}), v = tensor({n,p.kv});
            node(QNN_OP_SPLIT,{packed},{q,k,v},{scalar("axis",QNN_DATATYPE_UINT_32,1),indices("split_index",{d,d+p.kv})});
            if (p.unified) { q=rotate(q,d); k=rotate(k,p.kv); }
            auto query = heads(q,n,h);
            auto key = append(k,2*layer);
            auto value = append(v,2*layer+1);
            auto a = node(QNN_OP_MAT_MUL,{query,key},{tensor(scores)},
                          {scalar("transpose_in1",QNN_DATATYPE_BOOL_8,1)});
            a = node(QNN_OP_ELEMENT_WISE_ADD,{a,p.inputs[1].tensor},{tensor(scores)});
            a = node(QNN_OP_SOFTMAX,{a},{tensor(scores)},{scalar("beta",QNN_DATATYPE_FLOAT_32,0.125)});
            a = node(QNN_OP_MAT_MUL,{a,value},{tensor({h,n,headSize})});
            a = node(QNN_OP_TRANSPOSE,{a},{tensor({n,h,headSize})},{indices("perm",{1,0,2})});
            a = node(QNN_OP_RESHAPE,{a},{tensor(shape)});
            x = node(QNN_OP_ELEMENT_WISE_ADD,{x,fc(a,d,d)},{tensor(shape)});
            auto hidden = fc(norm(x),d,p.unified ? 2*p.ffn : p.ffn);
            Dims wide{n,p.ffn};
            if (p.unified) {
                auto gate=tensor(wide), value=tensor(wide);
                node(QNN_OP_SPLIT,{hidden},{gate,value},
                    {scalar("axis",QNN_DATATYPE_UINT_32,1),indices("split_index",{p.ffn})});
                auto sigmoid=node(QNN_OP_SIGMOID,{gate},{tensor(wide)});
                auto activation=node(QNN_OP_ELEMENT_WISE_MULTIPLY,{gate,sigmoid},{tensor(wide)});
                hidden=node(QNN_OP_ELEMENT_WISE_MULTIPLY,{activation,value},{tensor(wide)});
            } else hidden=node(QNN_OP_GELU,{hidden},{tensor(wide)});
            x = node(QNN_OP_ELEMENT_WISE_ADD,{x,fc(hidden,p.ffn,d)},{tensor(shape)});
        }
        auto state=norm(x);
        if (p.unified) node(QNN_OP_RESHAPE,{state},{p.outputs[2*p.layers].tensor});
        fc(state,d,p.vocabulary,true);
        if (cursor != weights.size()) throw std::runtime_error("HTP_LAYOUT");
        check("FINALIZE",api.graphFinalize(p.graph,nullptr,nullptr));
    }
};

// Cache the entire context (including all length variants) and the locally
// assigned tensor IDs. Never load a context supplied in a model archive.
constexpr size_t maxBinary = 512ull << 20;
struct CacheFile {
    int fd = -1;
    void *address = MAP_FAILED;
    size_t total = 0;
    ~CacheFile() {
        if (address != MAP_FAILED) munmap(address,total);
        if (fd >= 0) close(fd);
    }

    bool map(const std::string &path, size_t writeBytes = 0) {
        fd = open(path.c_str(), (writeBytes ? O_CREAT|O_EXCL|O_RDWR : O_RDONLY) | O_CLOEXEC | O_NOFOLLOW,0600);
        // Avoid a SIGBUS if a nearly full volume cannot back the mapping.
        if (fd < 0) return false;
#ifdef __ANDROID__
        if (writeBytes && posix_fallocate(fd,0,writeBytes) != 0) return false;
#else
        if (writeBytes && ftruncate(fd,writeBytes)) return false;
#endif
        struct stat info{};
        if (fstat(fd,&info) || !S_ISREG(info.st_mode) || info.st_size < 4097 ||
            info.st_size > off_t(maxBinary+4096)) return false;
        total = info.st_size;
        address = mmap(nullptr,total,writeBytes ? PROT_READ|PROT_WRITE : PROT_READ,
                       writeBytes ? MAP_SHARED : MAP_PRIVATE,fd,0);
        return address != MAP_FAILED;
    }
    uint32_t *header() { return static_cast<uint32_t *>(address); }
    uint8_t *binary() { return static_cast<uint8_t *>(address)+4096; }
};

struct HtpGraph final : Graph {
    const Api &api;
    Qnn_BackendHandle_t backend;
    Qnn_DeviceHandle_t device;
    Qnn_ContextHandle_t &ctx;
    Shape shape;
    std::string path;
    bool pending = false;
    std::deque<Program> programs;

    HtpGraph(const Api &api, Qnn_BackendHandle_t b, Qnn_DeviceHandle_t device,
             Qnn_ContextHandle_t &ctx, Shape s, const std::string &path)
        : api(api),backend(b),device(device),ctx(ctx),shape(s),path(path) {}

    ~HtpGraph() override {
        if (pending) unlink((path+".new").c_str());
    }

    void ports(uint32_t *header, bool save) {
        int i = 3;
        for (auto &p : programs) for (auto *ports : {&p.inputs,&p.outputs})
            for (auto &io : *ports) {
                if (save) header[i++] = io.tensor.v1.id;
                else io.tensor.v1.id = header[i++];
            }
    }
    bool restore(const std::string &source) {
        CacheFile file;
        if (!api.contextCreateFromBinary || !api.graphRetrieve || !file.map(source)) return false;
        auto *header = file.header();
        if (header[0] != 0x324d4c4b || header[1] != uint32_t(shape.unified ? 4006 : shape.layers) ||
            header[2] != file.total-4096) return false;
        Qnn_ContextHandle_t restored = nullptr;
        if (api.contextCreateFromBinary(backend,device,nullptr,file.binary(),header[2],&restored,nullptr)
            != QNN_SUCCESS || !restored) return false;
        std::array<Qnn_GraphHandle_t,buckets.size()> handles{};
        for (size_t i=0; i<programs.size(); ++i) {
            if (api.graphRetrieve(restored,programs[i].name.c_str(),&handles[i]) != QNN_SUCCESS || !handles[i]) {
                api.contextFree(restored,nullptr);
                return false;
            }
        }
        if (ctx) api.contextFree(ctx,nullptr);
        ctx = restored;
        for (size_t i=0; i<programs.size(); ++i) programs[i].graph = handles[i];
        ports(header,false);
        return true;
    }
    bool save(const std::string &destination) {
        Qnn_ContextBinarySize_t length = 0, written = 0;
        if (!api.contextGetBinarySize || !api.contextGetBinary ||
            api.contextGetBinarySize(ctx,&length) != QNN_SUCCESS || !length || length > maxBinary) return false;
        CacheFile file;
        if (!file.map(destination,4096+length)) return false;
        if (api.contextGetBinary(ctx,file.binary(),length,&written) != QNN_SUCCESS ||
            !written || written > length) return false;
        auto *header = file.header();
        header[0] = 0x324d4c4b;
        header[1] = shape.unified ? 4006 : shape.layers;
        header[2] = uint32_t(written);
        ports(header,true);
        return msync(file.address,file.total,MS_SYNC)==0 && ftruncate(file.fd,4096+written)==0;
    }

    void build(const std::vector<uint8_t> &weights) {
        for (auto n : buckets) programs.emplace_back(n,shape);
        if (!path.empty() && restore(path)) return;
        if (!path.empty()) unlink(path.c_str());
        for (auto &p : programs) Builder{api,p,weights}.compile(ctx);
        if (path.empty()) return;
        const auto temp = path+".new";
        unlink(temp.c_str());
        if (save(temp) && restore(temp)) pending = true;
        else unlink(temp.c_str());
    }

    void verified() override {
        if (pending && std::rename((path+".new").c_str(),path.c_str())==0) pending = false;
    }

    void forward(Sequence seq) override {
        for (int offset=0; offset<seq.count;) {
            const int remaining = seq.count - offset;
            size_t index = 0;
            while (index+1 < buckets.size() && int(buckets[index]) < remaining) ++index;
            const int rows = std::min(remaining,int(buckets[index]));
            programs[index].execute(api,seq,offset,rows);
            offset += rows;
        }
    }
};
} // namespace

std::unique_ptr<Graph> compileHtp(const Api &api, Qnn_BackendHandle_t backend, Qnn_DeviceHandle_t device,
                                  Qnn_ContextHandle_t &ctx, Shape s, const std::vector<uint8_t> &data,
                                  const std::string &cache) {
    auto result = std::make_unique<HtpGraph>(api,backend,device,ctx,s,cache);
    result->build(data);
    return result;
}
} // namespace keyboard
