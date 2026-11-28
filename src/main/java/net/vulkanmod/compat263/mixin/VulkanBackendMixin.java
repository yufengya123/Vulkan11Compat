package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import net.vulkanmod.compat263.CompatConfig;
import org.lwjgl.vulkan.VK11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * VMA(显存分配器) 默认也用 1.2 建分配器；1.1 驱动上要降到 1.1。
 */
@Mixin(VulkanBackend.class)
public abstract class VulkanBackendMixin {

    @ModifyArg(
            method = "createVma",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/util/vma/VmaAllocatorCreateInfo;vulkanApiVersion(I)Lorg/lwjgl/util/vma/VmaAllocatorCreateInfo;"),
            index = 0)
    private static int vk11compat$downgradeVmaApiVersion(int original) {
        if (CompatConfig.allowVulkan11() && original > VK11.VK_API_VERSION_1_1) {
            CompatConfig.log("VMA vulkanApiVersion: " + original + " -> " + VK11.VK_API_VERSION_1_1);
            return VK11.VK_API_VERSION_1_1;
        }
        return original;
    }
}