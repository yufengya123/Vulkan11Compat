package net.vulkanmod.compat263.mixin;

import net.vulkanmod.vulkan.Vulkan;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRAndroidSurface;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 接管 VulkanMod 的实例创建：
 * 显式启用 VK_KHR_surface + VK_KHR_android_surface（Android 上建 surface 的前提），
 * 避免它的扩展组装逻辑在 26.3/lwjgl 3.4.3 上把 android_surface 丢掉。
 */
@Mixin(Vulkan.class)
public class VkCreateInstanceMixin {

    @Shadow
    private static VkInstance instance;

    @Inject(method = "createInstance", at = @At("HEAD"), cancellable = true)
    private static void vk11$createInstance(CallbackInfo ci) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkApplicationInfo app = VkApplicationInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_APPLICATION_INFO)
                    .pApplicationName(stack.UTF8("Vulkan11Compat"))
                    .applicationVersion(1)
                    .pEngineName(stack.UTF8("VulkanMod"))
                    .engineVersion(1)
                    .apiVersion(VK11.VK_API_VERSION_1_1);

            // 显式 2 个扩展 + NULL 结尾，规避任何数量/终止符推断问题
            PointerBuffer names = stack.mallocPointer(3);
            names.put(0, MemoryUtil.memAddress(MemoryUtil.memUTF8("VK_KHR_surface")));
            names.put(1, MemoryUtil.memAddress(MemoryUtil.memUTF8(
                    KHRAndroidSurface.VK_KHR_ANDROID_SURFACE_EXTENSION_NAME)));
            names.put(2, 0L);
            names.limit(2);

            VkInstanceCreateInfo info = VkInstanceCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO)
                    .pApplicationInfo(app)
                    .ppEnabledExtensionNames(names);

            PointerBuffer pInstance = stack.mallocPointer(1);
            int res = VK10.vkCreateInstance(info, null, pInstance);
            System.out.println("[vk11/instance] own vkCreateInstance -> " + res
                    + " count=" + info.enabledExtensionCount()
                    + " exts=VK_KHR_surface,VK_KHR_android_surface");
            if (res == 0) {
                instance = new VkInstance(pInstance.get(0), info);
                System.out.println("[vk11/instance] instance=0x"
                        + Long.toHexString(instance.address()));
                ci.cancel();
                return;
            }
            System.out.println("[vk11/instance] fallback to VulkanMod default path");
        } catch (Throwable t) {
            System.out.println("[vk11/instance] failed, fallback: " + t);
        }
    }
}