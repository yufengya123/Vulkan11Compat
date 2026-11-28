package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface;
import net.vulkanmod.compat263.Sync2Compat;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Surface 的 blitFromTexture 里同样无条件用了 vkCmdPipelineBarrier2KHR，
 * 在 Mili 1.1 驱动上会 NPE，这里改走 1.1 的 vkCmdPipelineBarrier。
 */
@Mixin(VulkanGpuSurface.class)
public abstract class VulkanGpuSurfaceMixin {

    @Redirect(
            method = "blitFromTexture",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRSynchronization2;vkCmdPipelineBarrier2KHR(Lorg/lwjgl/vulkan/VkCommandBuffer;Lorg/lwjgl/vulkan/VkDependencyInfo;)V"))
    private static void vk11compat$barrier2(VkCommandBuffer commandBuffer, VkDependencyInfo dependencyInfo) {
        Sync2Compat.cmdPipelineBarrier2(commandBuffer, dependencyInfo);
    }
}