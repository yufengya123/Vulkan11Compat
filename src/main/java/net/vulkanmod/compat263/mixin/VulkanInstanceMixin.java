package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanInstance;
import net.vulkanmod.compat263.CompatConfig;
import org.lwjgl.vulkan.VK11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * 26.3 创建 VkInstance 时写死 apiVersion = VK_API_VERSION_1_2。
 * 在 1.1 驱动上直接请求 1.2 会得到 VK_ERROR_INCOMPATIBLE_DRIVER，
 * 因此这里改成 1.1（所有 Vulkan 1.0/1.1 驱动都接受，1.3 驱动也兼容）。
 */
@Mixin(VulkanInstance.class)
public abstract class VulkanInstanceMixin {

    @ModifyArg(
            method = "<init>",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VkApplicationInfo;apiVersion(I)Lorg/lwjgl/vulkan/VkApplicationInfo;"),
            index = 0)
    private int vk11compat$downgradeInstanceApiVersion(int original) {
        if (CompatConfig.allowVulkan11() && original > VK11.VK_API_VERSION_1_1) {
            CompatConfig.log("VkInstance apiVersion: " + original + " -> " + VK11.VK_API_VERSION_1_1);
            return VK11.VK_API_VERSION_1_1;
        }
        return original;
    }
}