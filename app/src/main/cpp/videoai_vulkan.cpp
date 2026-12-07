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

extern "C" JNIEXPORT jobjectArray JNICALL
Java_ro_azaryg_texttoaivideo_core_device_NativeVulkanProbe_inspect(
    JNIEnv* env, jobject /* thiz */) {
    std::vector<std::string> values = {
        "false", "Indisponibil", "Indisponibil", "false", "0", "0", "Vulkan loader unavailable"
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
                bool computeQueue = false;
                for (const auto& queue : queues) {
                    if (queue.queueCount > 0 && (queue.queueFlags & VK_QUEUE_COMPUTE_BIT)) {
                        computeQueue = true;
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
                values[3] = computeQueue ? "true" : "false";
                values[4] = std::to_string(localBytes / (1024ULL * 1024ULL));
                values[5] = std::to_string(selectedProperties.limits.maxStorageBufferRange / (1024ULL * 1024ULL));
                values[6] = "ok";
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
