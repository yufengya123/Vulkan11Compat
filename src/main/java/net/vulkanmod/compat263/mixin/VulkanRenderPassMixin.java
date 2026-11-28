package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanRenderPass;
import net.vulkanmod.compat263.Vulkan11Compat;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(VulkanRenderPass.class)
public abstract class VulkanRenderPassMixin {

    @Redirect(
            method = "writeTimestamp",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VK12;vkResetQueryPool(Lorg/lwjgl/vulkan/VkDevice;JII)V"))
    private void vk11compat$resetQueryPool(VkDevice device, long queryPool, int firstQuery, int queryCount) {
        Vulkan11Compat.resetQueryPool(device, queryPool, firstQuery, queryCount);
    }

    @Redirect(
            method = "writeTimestamp",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRSynchronization2;vkCmdWriteTimestamp2KHR(Lorg/lwjgl/vulkan/VkCommandBuffer;JJI)V"))
    private void vk11compat$writeTimestamp2(VkCommandBuffer commandBuffer, long stageMask, long queryPool, int index) {
        VK10.vkCmdWriteTimestamp(commandBuffer, (int) stageMask, queryPool, index);
    }
}