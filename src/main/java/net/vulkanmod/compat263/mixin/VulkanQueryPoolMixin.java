package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanQueryPool;
import net.vulkanmod.compat263.Vulkan11Compat;
import org.lwjgl.vulkan.VkDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * vkResetQueryPool 是 Vulkan 1.2 核心函数；1.1 驱动上必须走
 * VK_EXT_host_query_reset 的 vkResetQueryPoolEXT。
 */
@Mixin(VulkanQueryPool.class)
public abstract class VulkanQueryPoolMixin {

    @Redirect(
            method = "<init>",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VK12;vkResetQueryPool(Lorg/lwjgl/vulkan/VkDevice;JII)V"))
    private void vk11compat$resetQueryPool(VkDevice device, long queryPool, int firstQuery, int queryCount) {
        Vulkan11Compat.resetQueryPool(device, queryPool, firstQuery, queryCount);
    }
}