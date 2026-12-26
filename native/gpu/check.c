/* kitty-gpu-check <treiber.so>: lädt den Vulkan-Treiber direkt (ohne Loader), legt ein Gerät an und schreibt dessen
 * Namen auf stdout. Exit 0 = der Treiber kommt wirklich an den Grafikchip. */
#include <dlfcn.h>
#include <stdio.h>
#include <vulkan/vulkan_core.h>

static int fail(const char *what, VkResult r) {
    fprintf(stderr, "%s (%d)\n", what, r);
    return 1;
}

int main(int argc, char **argv) {
    if (argc != 2) return fail("usage: kitty-gpu-check <driver.so>", 0);
    void *lib = dlopen(argv[1], RTLD_NOW | RTLD_LOCAL);
    if (!lib) return fail(dlerror(), 0);
    PFN_vkGetInstanceProcAddr get = (PFN_vkGetInstanceProcAddr)dlsym(lib, "vk_icdGetInstanceProcAddr");
    if (!get) return fail("not a vulkan driver", 0);

    PFN_vkCreateInstance create = (PFN_vkCreateInstance)get(NULL, "vkCreateInstance");
    VkApplicationInfo app = {.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion = VK_API_VERSION_1_1};
    VkInstanceCreateInfo info = {.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app};
    VkInstance instance;
    VkResult r = create(&info, NULL, &instance);
    if (r != VK_SUCCESS) return fail("no vulkan instance", r);

    VkPhysicalDevice gpu;
    uint32_t n = 1;
    r = ((PFN_vkEnumeratePhysicalDevices)get(instance, "vkEnumeratePhysicalDevices"))(instance, &n, &gpu);
    if (n == 0 || (r != VK_SUCCESS && r != VK_INCOMPLETE)) return fail("no graphics chip found", r);
    VkPhysicalDeviceProperties props;
    ((PFN_vkGetPhysicalDeviceProperties)get(instance, "vkGetPhysicalDeviceProperties"))(gpu, &props);

    float priority = 1;
    VkDeviceQueueCreateInfo queue = {.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueCount = 1, .pQueuePriorities = &priority};
    VkDeviceCreateInfo want = {.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1, .pQueueCreateInfos = &queue};
    VkDevice device;
    r = ((PFN_vkCreateDevice)get(instance, "vkCreateDevice"))(gpu, &want, NULL, &device);
    if (r != VK_SUCCESS) return fail("the graphics chip does not start", r);
    printf("%s\n", props.deviceName);
    return 0;
}
