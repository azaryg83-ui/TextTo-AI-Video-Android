#include <jni.h>
#include <vulkan/vulkan.h>

#include <cstdint>
#include <string>
#include <vector>

static std::string versionString(uint32_t version) {
    return std::to_string(VK_VERSION_MAJOR(version)) + "." +
           std::to_string(VK_VERSION_MINOR(version)) + "." +
           std::to_string(VK_VERSION_PATCH(version));
}

static bool runQueueSmokeTest(
    VkPhysicalDevice physicalDevice,
    uint32_t queueFamilyIndex,
    std::string& diagnostic) {
    VkDevice device = VK_NULL_HANDLE;
    VkBuffer buffer = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    VkCommandPool commandPool = VK_NULL_HANDLE;
    VkFence fence = VK_NULL_HANDLE;
    bool passed = false;

    const float priority = 1.0f;
    VkDeviceQueueCreateInfo queueInfo{};
    queueInfo.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
    queueInfo.queueFamilyIndex = queueFamilyIndex;
    queueInfo.queueCount = 1;
    queueInfo.pQueuePriorities = &priority;

    VkDeviceCreateInfo deviceInfo{};
    deviceInfo.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
    deviceInfo.queueCreateInfoCount = 1;
    deviceInfo.pQueueCreateInfos = &queueInfo;

    VkResult result = vkCreateDevice(physicalDevice, &deviceInfo, nullptr, &device);
    if (result != VK_SUCCESS) {
        diagnostic = "vkCreateDevice: " + std::to_string(result);
        return false;
    }

    VkQueue queue = VK_NULL_HANDLE;
    vkGetDeviceQueue(device, queueFamilyIndex, 0, &queue);

    VkBufferCreateInfo bufferInfo{};
    bufferInfo.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
    bufferInfo.size = sizeof(uint32_t) * 4;
    bufferInfo.usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT;
    bufferInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    result = vkCreateBuffer(device, &bufferInfo, nullptr, &buffer);
    if (result != VK_SUCCESS) {
        diagnostic = "vkCreateBuffer: " + std::to_string(result);
        goto cleanup;
    }

    {
        VkMemoryRequirements requirements{};
        vkGetBufferMemoryRequirements(device, buffer, &requirements);
        VkPhysicalDeviceMemoryProperties memoryProperties{};
        vkGetPhysicalDeviceMemoryProperties(physicalDevice, &memoryProperties);
        uint32_t memoryType = UINT32_MAX;
        for (uint32_t i = 0; i < memoryProperties.memoryTypeCount; ++i) {
            const bool compatible = (requirements.memoryTypeBits & (1u << i)) != 0;
            const VkMemoryPropertyFlags flags = memoryProperties.memoryTypes[i].propertyFlags;
            if (compatible &&
                (flags & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) &&
                (flags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
                memoryType = i;
                break;
            }
        }
        if (memoryType == UINT32_MAX) {
            diagnostic = "No HOST_VISIBLE|HOST_COHERENT memory type";
            goto cleanup;
        }

        VkMemoryAllocateInfo allocation{};
        allocation.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        allocation.allocationSize = requirements.size;
        allocation.memoryTypeIndex = memoryType;
        result = vkAllocateMemory(device, &allocation, nullptr, &memory);
        if (result != VK_SUCCESS) {
            diagnostic = "vkAllocateMemory: " + std::to_string(result);
            goto cleanup;
        }
        result = vkBindBufferMemory(device, buffer, memory, 0);
        if (result != VK_SUCCESS) {
            diagnostic = "vkBindBufferMemory: " + std::to_string(result);
            goto cleanup;
        }
    }

    {
        VkCommandPoolCreateInfo poolInfo{};
        poolInfo.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
        poolInfo.queueFamilyIndex = queueFamilyIndex;
        poolInfo.flags = VK_COMMAND_POOL_CREATE_TRANSIENT_BIT;
        result = vkCreateCommandPool(device, &poolInfo, nullptr, &commandPool);
        if (result != VK_SUCCESS) {
            diagnostic = "vkCreateCommandPool: " + std::to_string(result);
            goto cleanup;
        }

        VkCommandBufferAllocateInfo commandAllocation{};
        commandAllocation.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
        commandAllocation.commandPool = commandPool;
        commandAllocation.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        commandAllocation.commandBufferCount = 1;
        VkCommandBuffer commandBuffer = VK_NULL_HANDLE;
        result = vkAllocateCommandBuffers(device, &commandAllocation, &commandBuffer);
        if (result != VK_SUCCESS) {
            diagnostic = "vkAllocateCommandBuffers: " + std::to_string(result);
            goto cleanup;
        }

        VkCommandBufferBeginInfo beginInfo{};
        beginInfo.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
        beginInfo.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        result = vkBeginCommandBuffer(commandBuffer, &beginInfo);
        if (result != VK_SUCCESS) {
            diagnostic = "vkBeginCommandBuffer: " + std::to_string(result);
            goto cleanup;
        }
        vkCmdFillBuffer(device == VK_NULL_HANDLE ? VK_NULL_HANDLE : commandBuffer,
                        buffer, 0, sizeof(uint32_t) * 4, 0xA17B2026u);
        result = vkEndCommandBuffer(commandBuffer);
        if (result != VK_SUCCESS) {
            diagnostic = "vkEndCommandBuffer: " + std::to_string(result);
            goto cleanup;
        }

        VkFenceCreateInfo fenceInfo{};
        fenceInfo.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
        result = vkCreateFence(device, &fenceInfo, nullptr, &fence);
        if (result != VK_SUCCESS) {
            diagnostic = "vkCreateFence: " + std::to_string(result);
            goto cleanup;
        }

        VkSubmitInfo submit{};
        submit.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
        submit.commandBufferCount = 1;
        submit.pCommandBuffers = &commandBuffer;
        result = vkQueueSubmit(queue, 1, &submit, fence);
        if (result != VK_SUCCESS) {
            diagnostic = "vkQueueSubmit: " + std::to_string(result);
            goto cleanup;
        }
        result = vkWaitForFences(device, 1, &fence, VK_TRUE, 5'000'000'000ULL);
        if (result != VK_SUCCESS) {
            diagnostic = "vkWaitForFences: " + std::to_string(result);
            goto cleanup;
        }

        void* mapped = nullptr;
        result = vkMapMemory(device, memory, 0, sizeof(uint32_t) * 4, 0, &mapped);
        if (result != VK_SUCCESS || mapped == nullptr) {
            diagnostic = "vkMapMemory: " + std::to_string(result);
            goto cleanup;
        }
        const auto* values = static_cast<const uint32_t*>(mapped);
        passed = values[0] == 0xA17B2026u &&
                 values[1] == 0xA17B2026u &&
                 values[2] == 0xA17B2026u &&
                 values[3] == 0xA17B2026u;
        vkUnmapMemory(device, memory);
        diagnostic = passed ? "GPU queue fill/readback verified" : "GPU queue readback mismatch";
    }

cleanup:
    if (fence != VK_NULL_HANDLE) vkDestroyFence(device, fence, nullptr);
    if (commandPool != VK_NULL_HANDLE) vkDestroyCommandPool(device, commandPool, nullptr);
    if (buffer != VK_NULL_HANDLE) vkDestroyBuffer(device, buffer, nullptr);
    if (memory != VK_NULL_HANDLE) vkFreeMemory(device, memory, nullptr);
    vkDestroyDevice(device, nullptr);
    return passed;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_ro_azaryg_texttoaivideo_core_device_NativeVulkanProbe_inspect(
    JNIEnv* env, jobject /* thiz */) {
    std::vector<std::string> values = {
        "false", "Indisponibil", "Indisponibil", "false", "0", "0",
        "Vulkan loader unavailable", "not_run"
    };

    VkApplicationInfo appInfo{};
    appInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.pApplicationName = "TextToAIVideo";
    appInfo.applicationVersion = 1;
    appInfo.pEngineName = "VideoAICompatibilityProbe";
    appInfo.engineVersion = 1;
    appInfo.apiVersion = VK_API_VERSION_1_0;

    VkInstanceCreateInfo createInfo{};
    createInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    createInfo.pApplicationInfo = &appInfo;

    VkInstance instance = VK_NULL_HANDLE;
    VkResult result = vkCreateInstance(&createInfo, nullptr, &instance);
    if (result != VK_SUCCESS) {
        values[6] = "vkCreateInstance failed: " + std::to_string(result);
    } else {
        uint32_t deviceCount = 0;
        result = vkEnumeratePhysicalDevices(instance, &deviceCount, nullptr);
        if (result == VK_SUCCESS && deviceCount > 0) {
            std::vector<VkPhysicalDevice> devices(deviceCount);
            result = vkEnumeratePhysicalDevices(instance, &deviceCount, devices.data());
            if (result == VK_SUCCESS) {
                VkPhysicalDevice selected = devices.front();
                VkPhysicalDeviceProperties selectedProperties{};
                vkGetPhysicalDeviceProperties(selected, &selectedProperties);

                for (const auto device : devices) {
                    VkPhysicalDeviceProperties properties{};
                    vkGetPhysicalDeviceProperties(device, &properties);
                    if (properties.deviceType == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU) {
                        selected = device;
                        selectedProperties = properties;
                        break;
                    }
                    if (properties.deviceType == VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU) {
                        selected = device;
                        selectedProperties = properties;
                    }
                }

                uint32_t queueCount = 0;
                vkGetPhysicalDeviceQueueFamilyProperties(selected, &queueCount, nullptr);
                std::vector<VkQueueFamilyProperties> queues(queueCount);
                vkGetPhysicalDeviceQueueFamilyProperties(selected, &queueCount, queues.data());
                uint32_t computeQueueFamily = UINT32_MAX;
                for (uint32_t i = 0; i < queueCount; ++i) {
                    if (queues[i].queueCount > 0 && (queues[i].queueFlags & VK_QUEUE_COMPUTE_BIT)) {
                        computeQueueFamily = i;
                        break;
                    }
                }

                VkPhysicalDeviceMemoryProperties memory{};
                vkGetPhysicalDeviceMemoryProperties(selected, &memory);
                uint64_t localBytes = 0;
                for (uint32_t i = 0; i < memory.memoryHeapCount; ++i) {
                    if (memory.memoryHeaps[i].flags & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) {
                        localBytes += memory.memoryHeaps[i].size;
                    }
                }

                values[0] = "true";
                values[1] = selectedProperties.deviceName;
                values[2] = versionString(selectedProperties.apiVersion);
                values[3] = computeQueueFamily != UINT32_MAX ? "true" : "false";
                values[4] = std::to_string(localBytes / (1024ULL * 1024ULL));
                values[5] = std::to_string(selectedProperties.limits.maxStorageBufferRange / (1024ULL * 1024ULL));
                values[6] = "ok";
                if (computeQueueFamily != UINT32_MAX) {
                    std::string queueDiagnostic;
                    const bool queuePassed = runQueueSmokeTest(selected, computeQueueFamily, queueDiagnostic);
                    values[7] = queuePassed ? "passed: " + queueDiagnostic : "failed: " + queueDiagnostic;
                } else {
                    values[7] = "skipped: no compute queue";
                }
            } else {
                values[6] = "vkEnumeratePhysicalDevices failed: " + std::to_string(result);
            }
        } else {
            values[6] = "No Vulkan physical device found";
        }
        vkDestroyInstance(instance, nullptr);
    }

    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray output = env->NewObjectArray(static_cast<jsize>(values.size()), stringClass, nullptr);
    for (jsize i = 0; i < static_cast<jsize>(values.size()); ++i) {
        jstring value = env->NewStringUTF(values[static_cast<size_t>(i)].c_str());
        env->SetObjectArrayElement(output, i, value);
        env->DeleteLocalRef(value);
    }
    return output;
}
