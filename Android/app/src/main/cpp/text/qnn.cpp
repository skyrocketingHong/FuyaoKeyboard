// SPDX-License-Identifier: LGPL-2.1-or-later
#include "half_projection.h"
#include "transformer.h"
#include <cstdlib>
#include <dlfcn.h>

#if defined(FUYAO_QNN_HTP)
#include <QnnInterface.h>
#include <HTP/QnnHtpCommon.h>
#endif

namespace keyboard {
#if defined(FUYAO_QNN_HTP)
namespace {
void checkHtp(const char *stage, Qnn_ErrorHandle_t status) {
    if (status != QNN_SUCCESS) {
        throw std::runtime_error(std::string("HTP_") + stage + "_" + std::to_string(QNN_GET_ERROR_CODE(status)));
    }
}

// Only the private projection service loads these libraries, from the signed
// APK's native library directory. Never load a path from an imported model.
struct Htp final : Accelerator {
    void *library = nullptr;
    void *compiler = nullptr;
    const QNN_INTERFACE_VER_TYPE *api = nullptr;
    Qnn_BackendHandle_t backend = nullptr;
    Qnn_DeviceHandle_t device = nullptr;
    Qnn_ContextHandle_t context = nullptr;
    int count = 0;

    ~Htp() override {
        if (context) api->contextFree(context, nullptr);
        if (device) api->deviceFree(device);
        if (backend) api->backendFree(backend);
        if (compiler) dlclose(compiler);
        if (library) dlclose(library);
    }

    void open(const std::string &dir) {
        if (dir.empty() || dir[0] != '/' || setenv("ADSP_LIBRARY_PATH", dir.c_str(), 1))
            throw std::runtime_error("HTP_LIBRARY_PATH");
        library = dlopen((dir + "/libQnnHtp.so").c_str(), RTLD_NOW | RTLD_LOCAL);
        if (!library) throw std::runtime_error("HTP_LIBRARY");
        compiler = dlopen((dir + "/libQnnHtpPrepare.so").c_str(), RTLD_NOW | RTLD_LOCAL);
        if (!compiler) throw std::runtime_error("HTP_PREPARE_LIBRARY");
        auto providers = reinterpret_cast<decltype(&QnnInterface_getProviders)>(
                dlsym(library, "QnnInterface_getProviders"));
        if (!providers) throw std::runtime_error("HTP_INTERFACE");
        const QnnInterface_t **list = nullptr;
        uint32_t size = 0;
        checkHtp("PROVIDERS", providers(&list, &size));
        for (uint32_t i = 0; list && i < size; ++i) {
            const auto *entry = list[i];
            if (!entry || entry->backendId != QNN_BACKEND_ID_HTP) continue;
            auto version = entry->apiVersion.coreApiVersion;
            if (version.major == QNN_API_VERSION_MAJOR && version.minor >= QNN_API_VERSION_MINOR) {
                api = &entry->QNN_INTERFACE_VER_NAME;
                break;
            }
        }
        if (!api || !api->backendCreate || !api->backendFree || !api->deviceCreate || !api->deviceFree ||
            !api->contextCreate || !api->contextFree || !api->graphCreate || !api->tensorCreateGraphTensor ||
            !api->graphAddNode || !api->graphFinalize || !api->graphExecute)
            throw std::runtime_error("HTP_API_VERSION");
        checkHtp("BACKEND", api->backendCreate(nullptr, nullptr, &backend));
        auto status = api->deviceCreate(nullptr, nullptr, &device);
        if (status != QNN_DEVICE_ERROR_UNSUPPORTED_FEATURE) checkHtp("DEVICE", status);
        checkHtp("CONTEXT", api->contextCreate(backend, device, nullptr, &context));
        name = "Qualcomm QNN HTP";
    }

    std::unique_ptr<Projection> prepare(const int8_t *weights, int k, int n) override;
};

struct HtpMatrix final : HalfProjection {
    const QNN_INTERFACE_VER_TYPE &api;
    Qnn_GraphHandle_t graph = nullptr;
    uint32_t activationDims[2], weightDims[2], outputDims[2];
    Qnn_Tensor_t input = QNN_TENSOR_INIT;
    Qnn_Tensor_t output = QNN_TENSOR_INIT;

    HtpMatrix(Htp &htp, const int8_t *src, int k, int n)
        : HalfProjection(src, k, n), api(*htp.api), activationDims{tile, uint32_t(k)},
          weightDims{uint32_t(n), uint32_t(k)}, outputDims{tile, uint32_t(n)} {
        std::string label = "keyboard_fc_" + std::to_string(htp.count++);
        checkHtp("GRAPH", api.graphCreate(htp.context, label.c_str(), nullptr, &graph));
        auto tensor = [this](const char *name, Qnn_TensorType_t type, uint32_t rank,
                             uint32_t *dims, Half *data = nullptr, size_t elements = 0) {
            Qnn_Tensor_t t = QNN_TENSOR_INIT;
            t.v1.name = name;
            t.v1.type = type;
            t.v1.dataType = QNN_DATATYPE_FLOAT_16;
            t.v1.rank = rank;
            t.v1.dimensions = dims;
            t.v1.memType = QNN_TENSORMEMTYPE_RAW;
            t.v1.clientBuf = {data, uint32_t(elements * sizeof(Half))};
            checkHtp("TENSOR", api.tensorCreateGraphTensor(graph, &t));
            return t;
        };
        input = tensor("x", QNN_TENSOR_TYPE_APP_WRITE, 2, activationDims);
        Qnn_Tensor_t operands[]{
            input,
            tensor("w", QNN_TENSOR_TYPE_STATIC, 2, weightDims, weight.data(), weight.size()),
            tensor("b", QNN_TENSOR_TYPE_STATIC, 1, weightDims, bias.data(), bias.size())
        };
        output = tensor("y", QNN_TENSOR_TYPE_APP_READ, 2, outputDims);
        Qnn_OpConfig_t op = QNN_OPCONFIG_INIT;
        op.v1.name = "projection";
        op.v1.packageName = QNN_OP_PACKAGE_NAME_QTI_AISW;
        op.v1.typeName = QNN_OP_FULLY_CONNECTED;
        op.v1.numOfInputs = 3;
        op.v1.inputTensors = operands;
        op.v1.numOfOutputs = 1;
        op.v1.outputTensors = &output;
        checkHtp("NODE", api.graphAddNode(graph, op));
        checkHtp("FINALIZE", api.graphFinalize(graph, nullptr, nullptr));
    }

    void execute(Half *src, Half *dst) override {
        auto x = input, y = output;
        x.v1.clientBuf = {src, uint32_t(tile * inner * sizeof(Half))};
        y.v1.clientBuf = {dst, uint32_t(tile * columns * sizeof(Half))};
        // Only a successful HTP execution may advance the projection counter.
        checkHtp("EXECUTE", api.graphExecute(graph, &x, 1, &y, 1, nullptr, nullptr));
    }
};

std::unique_ptr<Projection> Htp::prepare(const int8_t *weights, int k, int n) {
    return std::make_unique<HtpMatrix>(*this, weights, k, n);
}
} // namespace

std::unique_ptr<Graph> compileHtp(const QNN_INTERFACE_VER_TYPE &, Qnn_BackendHandle_t, Qnn_DeviceHandle_t,
                                  Qnn_ContextHandle_t &, Shape, const std::vector<uint8_t> &, const std::string &);
#endif

std::unique_ptr<Graph> htpGraph(Accelerator &driver, Shape s, const std::vector<uint8_t> &data,
                                const std::string &cache) {
#if defined(FUYAO_QNN_HTP)
    auto &htp = static_cast<Htp &>(driver);
    return compileHtp(*htp.api, htp.backend, htp.device, htp.context, s, data, cache);
#else
    (void)driver;
    (void)s;
    (void)data;
    (void)cache;
    throw std::runtime_error("HTP_NOT_PACKAGED");
#endif
}

std::unique_ptr<Accelerator> qnnHtp(const std::string &dir) {
#if defined(FUYAO_QNN_HTP)
    auto htp = std::make_unique<Htp>();
    htp->open(dir);
    return htp;
#else
    (void)dir;
    throw std::runtime_error("HTP_NOT_PACKAGED");
#endif
}
} // namespace keyboard
