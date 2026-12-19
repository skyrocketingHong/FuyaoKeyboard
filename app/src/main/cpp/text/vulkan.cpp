// SPDX-License-Identifier: LGPL-2.1-or-later
#include "accelerator.h"
#include <vulkan/vulkan.h>
#include <cstring>
#include <stdexcept>
#include <vector>

namespace keyboard {
namespace {

void checked(VkResult result) {
    if (result != VK_SUCCESS) throw std::runtime_error("Vulkan compute unavailable");
}

struct Buffer {
    VkDevice device;
    VkBuffer handle = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    void *data = nullptr;
    VkDeviceSize size = 0;

    explicit Buffer(VkDevice device) : device(device) {}
    Buffer(const Buffer &) = delete;
    Buffer &operator=(const Buffer &) = delete;

    ~Buffer() {
        if (data) vkUnmapMemory(device, memory);
        if (handle) vkDestroyBuffer(device, handle, nullptr);
        if (memory) vkFreeMemory(device, memory, nullptr);
    }
};

struct Parameters {
    uint32_t rows, blocks, columns;
    int32_t zero;
};

// One synchronous queue in :text_inference. Weights stay on the GPU for the
// life of the session. Only activation and result buffers are reused.
struct Vulkan final : Accelerator {
    VkInstance instance = VK_NULL_HANDLE;
    VkDevice device = VK_NULL_HANDLE;
    VkPhysicalDeviceMemoryProperties memory{};
    VkQueue queue = VK_NULL_HANDLE;
    VkDescriptorPool descriptors = VK_NULL_HANDLE;
    VkDescriptorSetLayout bindings = VK_NULL_HANDLE;
    VkDescriptorSet set = VK_NULL_HANDLE;
    VkPipelineLayout layout = VK_NULL_HANDLE;
    VkPipeline pipeline = VK_NULL_HANDLE;
    VkCommandPool pool = VK_NULL_HANDLE;
    VkCommandBuffer commands = VK_NULL_HANDLE;
    VkFence fence = VK_NULL_HANDLE;
    std::unique_ptr<Buffer> input, output;

    ~Vulkan() override {
        if (device) {
            vkDeviceWaitIdle(device);
            input.reset();
            output.reset();
            if (fence) vkDestroyFence(device, fence, nullptr);
            if (pool) vkDestroyCommandPool(device, pool, nullptr);
            if (pipeline) vkDestroyPipeline(device, pipeline, nullptr);
            if (layout) vkDestroyPipelineLayout(device, layout, nullptr);
            if (descriptors) vkDestroyDescriptorPool(device, descriptors, nullptr);
            if (bindings) vkDestroyDescriptorSetLayout(device, bindings, nullptr);
            vkDestroyDevice(device, nullptr);
        }
        if (instance) vkDestroyInstance(instance, nullptr);
    }

    void open() {
        VkInstanceCreateInfo create{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
        checked(vkCreateInstance(&create, nullptr, &instance));
        uint32_t count = 0;
        checked(vkEnumeratePhysicalDevices(instance, &count, nullptr));
        std::vector<VkPhysicalDevice> devices(count);
        checked(vkEnumeratePhysicalDevices(instance, &count, devices.data()));
        for (auto gpu : devices) {
            VkPhysicalDeviceProperties properties{};
            vkGetPhysicalDeviceProperties(gpu, &properties);
            if (properties.deviceType != VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU &&
                properties.deviceType != VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU) continue;
            uint32_t n = 0;
            vkGetPhysicalDeviceQueueFamilyProperties(gpu, &n, nullptr);
            std::vector<VkQueueFamilyProperties> families(n);
            vkGetPhysicalDeviceQueueFamilyProperties(gpu, &n, families.data());
            for (uint32_t i = 0; i < n; ++i) {
                if (!(families[i].queueFlags & VK_QUEUE_COMPUTE_BIT)) continue;
                float priority = 1;
                VkDeviceQueueCreateInfo q{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
                q.queueFamilyIndex = i;
                q.queueCount = 1;
                q.pQueuePriorities = &priority;
                VkDeviceCreateInfo info{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
                info.queueCreateInfoCount = 1;
                info.pQueueCreateInfos = &q;
                checked(vkCreateDevice(gpu, &info, nullptr, &device));
                vkGetDeviceQueue(device, i, 0, &queue);
                vkGetPhysicalDeviceMemoryProperties(gpu, &memory);
                name = properties.deviceName;
                setup(i);
                return;
            }
        }
        throw std::runtime_error("no physical compute GPU");
    }

    void setup(uint32_t family) {
        VkDescriptorSetLayoutBinding slots[3]{};
        for (uint32_t i = 0; i < 3; ++i)
            slots[i] = {i, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr};
        VkDescriptorSetLayoutCreateInfo desc{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
        desc.bindingCount = 3;
        desc.pBindings = slots;
        checked(vkCreateDescriptorSetLayout(device, &desc, nullptr, &bindings));
        VkDescriptorPoolSize size{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 3};
        VkDescriptorPoolCreateInfo dp{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
        dp.maxSets = dp.poolSizeCount = 1;
        dp.pPoolSizes = &size;
        checked(vkCreateDescriptorPool(device, &dp, nullptr, &descriptors));
        VkDescriptorSetAllocateInfo alloc{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        alloc.descriptorPool = descriptors;
        alloc.descriptorSetCount = 1;
        alloc.pSetLayouts = &bindings;
        checked(vkAllocateDescriptorSets(device, &alloc, &set));

        VkPushConstantRange range{VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(Parameters)};
        VkPipelineLayoutCreateInfo pl{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
        pl.setLayoutCount = pl.pushConstantRangeCount = 1;
        pl.pSetLayouts = &bindings;
        pl.pPushConstantRanges = &range;
        checked(vkCreatePipelineLayout(device, &pl, nullptr, &layout));
        static const uint32_t code[] =
#include "projection.inc"
        ;
        VkShaderModuleCreateInfo shader{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        shader.codeSize = sizeof(code);
        shader.pCode = code;
        VkShaderModule module;
        checked(vkCreateShaderModule(device, &shader, nullptr, &module));
        VkComputePipelineCreateInfo compute{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};
        compute.stage = {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO, nullptr, 0,
                         VK_SHADER_STAGE_COMPUTE_BIT, module, "main", nullptr};
        compute.layout = layout;
        auto result = vkCreateComputePipelines(device, VK_NULL_HANDLE, 1, &compute, nullptr, &pipeline);
        vkDestroyShaderModule(device, module, nullptr);
        checked(result);

        VkCommandPoolCreateInfo commandPool{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        commandPool.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
        commandPool.queueFamilyIndex = family;
        checked(vkCreateCommandPool(device, &commandPool, nullptr, &pool));
        VkCommandBufferAllocateInfo command{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        command.commandPool = pool;
        command.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        command.commandBufferCount = 1;
        checked(vkAllocateCommandBuffers(device, &command, &commands));
        VkFenceCreateInfo f{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        checked(vkCreateFence(device, &f, nullptr, &fence));
    }

    std::unique_ptr<Buffer> buffer(size_t size) {
        auto result = std::make_unique<Buffer>(device);
        VkBufferCreateInfo info{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
        info.size = result->size = size;
        info.usage = VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
        info.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
        checked(vkCreateBuffer(device, &info, nullptr, &result->handle));
        VkMemoryRequirements req;
        vkGetBufferMemoryRequirements(device, result->handle, &req);
        const auto flags = VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
        for (uint32_t i = 0; i < memory.memoryTypeCount; ++i) {
            if (!(req.memoryTypeBits & (1u << i)) || (memory.memoryTypes[i].propertyFlags & flags) != flags) continue;
            VkMemoryAllocateInfo mem{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
            mem.allocationSize = req.size;
            mem.memoryTypeIndex = i;
            checked(vkAllocateMemory(device, &mem, nullptr, &result->memory));
            checked(vkBindBufferMemory(device, result->handle, result->memory, 0));
            checked(vkMapMemory(device, result->memory, 0, size, 0, &result->data));
            return result;
        }
        throw std::runtime_error("no coherent GPU memory");
    }

    void dispatch(Buffer &weight, Parameters p, const uint8_t *src, int32_t *dst) {
        size_t inBytes = p.rows * p.blocks * 4, outBytes = p.rows * p.columns * 4;
        if (!input || input->size < inBytes) input = buffer(inBytes);
        if (!output || output->size < outBytes) output = buffer(outBytes);
        std::memcpy(input->data, src, inBytes);
        VkDescriptorBufferInfo buffers[] = {
            {input->handle, 0, inBytes}, {weight.handle, 0, weight.size}, {output->handle, 0, outBytes}
        };
        VkWriteDescriptorSet writes[3]{};
        for (uint32_t i = 0; i < 3; ++i) {
            writes[i].sType = VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
            writes[i].dstSet = set;
            writes[i].dstBinding = i;
            writes[i].descriptorCount = 1;
            writes[i].descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
            writes[i].pBufferInfo = &buffers[i];
        }
        vkUpdateDescriptorSets(device, 3, writes, 0, nullptr);
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        checked(vkBeginCommandBuffer(commands, &begin));
        vkCmdBindPipeline(commands, VK_PIPELINE_BIND_POINT_COMPUTE, pipeline);
        vkCmdBindDescriptorSets(commands, VK_PIPELINE_BIND_POINT_COMPUTE, layout, 0, 1, &set, 0, nullptr);
        vkCmdPushConstants(commands, layout, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof(p), &p);
        vkCmdDispatch(commands, (p.columns + 31) / 32, (p.rows + 3) / 4, 1);
        VkMemoryBarrier barrier{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
        barrier.srcAccessMask = VK_ACCESS_SHADER_WRITE_BIT;
        barrier.dstAccessMask = VK_ACCESS_HOST_READ_BIT;
        vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_HOST_BIT,
                             0, 1, &barrier, 0, nullptr, 0, nullptr);
        checked(vkEndCommandBuffer(commands));
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        submit.commandBufferCount = 1;
        submit.pCommandBuffers = &commands;
        checked(vkQueueSubmit(queue, 1, &submit, fence));
        // The isolated service watchdog bounds a stalled driver. Do not free
        // weight buffers while work is in flight.
        checked(vkWaitForFences(device, 1, &fence, VK_TRUE, UINT64_MAX));
        checked(vkResetFences(device, 1, &fence));
        std::memcpy(dst, output->data, outBytes);
    }

    std::unique_ptr<Projection> prepare(const int8_t *weights, int inner, int columns) override;
};

struct VulkanMatrix final : Projection {
    Vulkan &gpu;
    std::unique_ptr<Buffer> weight;
    const uint32_t blocks, columns;

    VulkanMatrix(Vulkan &gpu, const int8_t *weights, int k, int n)
        : gpu(gpu), weight(gpu.buffer(size_t(k) * n)), blocks(k / 4), columns(n) {
        auto packed = static_cast<uint8_t *>(weight->data);
        for (int i = 0; i < k; i += 4)
            for (int j = 0; j < n; ++j)
                for (int lane = 0; lane < 4; ++lane)
                    packed[i * n + j * 4 + lane] = static_cast<uint8_t>(weights[(i + lane) * n + j]);
    }

    void multiply(const uint8_t *src, int m, int zero, int32_t *dst) override {
        gpu.dispatch(*weight, {uint32_t(m), blocks, columns, zero}, src, dst);
    }
};

std::unique_ptr<Projection> Vulkan::prepare(const int8_t *weights, int k, int n) {
    return std::make_unique<VulkanMatrix>(*this, weights, k, n);
}
} // namespace

std::unique_ptr<Accelerator> vulkan() {
    auto gpu = std::make_unique<Vulkan>();
    gpu->open();
    return gpu;
}
} // namespace keyboard
