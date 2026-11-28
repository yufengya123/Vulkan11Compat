package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import net.vulkanmod.compat263.Vulkan11Compat;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkSemaphoreWaitInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 把 Vulkan 1.2 核心入口换回 1.1 可用的等价调用：
 *  - vkWaitSemaphores            -> VK_KHR_timeline_semaphore
 *  - vkResetQueryPool            -> VK_EXT_host_query_reset
 *  - vkCmdWriteTimestamp2(KHR)   -> vkCmdWriteTimestamp
 *
 * 注意：vkCmdPipelineBarrier2KHR / vkQueueSubmit2KHR 仍未替换，
 * 需要第二阶段实现 barrier/submit 转换（见分析报告）。
 */
@Mixin(VulkanCommandEncoder.class)
public abstract class VulkanCommandEncoderMixin {

    @Redirect(
            method = "awaitSubmitCompletion",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VK12;vkWaitSemaphores(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkSemaphoreWaitInfo;J)I"))
    private int vk11compat$waitSemaphores(VkDevice device, VkSemaphoreWaitInfo waitInfo, long timeout) {
        return Vulkan11Compat.waitSemaphores(device, waitInfo, timeout);
    }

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

    @Redirect(
            method = "memoryBarrier(Lorg/lwjgl/vulkan/VkCommandBuffer;Lorg/lwjgl/system/MemoryStack;)V",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRSynchronization2;vkCmdPipelineBarrier2KHR(Lorg/lwjgl/vulkan/VkCommandBuffer;Lorg/lwjgl/vulkan/VkDependencyInfo;)V"))
    private static void vk11compat$barrier2(VkCommandBuffer commandBuffer, VkDependencyInfo dependencyInfo) {
        net.vulkanmod.compat263.Sync2Compat.cmdPipelineBarrier2(commandBuffer, dependencyInfo);
    }

    @Redirect(
            method = "getTimestampNow",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRSynchronization2;vkCmdWriteTimestamp2KHR(Lorg/lwjgl/vulkan/VkCommandBuffer;JJI)V"))
    private void vk11compat$writeTimestamp2Now(VkCommandBuffer commandBuffer, long stageMask, long queryPool, int index) {
        VK10.vkCmdWriteTimestamp(commandBuffer, (int) stageMask, queryPool, index);
    }

    @Redirect(
            method = "createRenderPass",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRDynamicRendering;vkCmdBeginRenderingKHR(Lorg/lwjgl/vulkan/VkCommandBuffer;Lorg/lwjgl/vulkan/VkRenderingInfo;)V"))
    private static void vk11compat$beginRendering(VkCommandBuffer commandBuffer, org.lwjgl.vulkan.VkRenderingInfo info) {
        net.vulkanmod.compat263.BeginRenderingEmu.begin(commandBuffer, info);
    }

    @Redirect(
            method = "submitRenderPass",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRDynamicRendering;vkCmdEndRenderingKHR(Lorg/lwjgl/vulkan/VkCommandBuffer;)V"))
    private static void vk11compat$endRendering(VkCommandBuffer commandBuffer) {
        net.vulkanmod.compat263.BeginRenderingEmu.end(commandBuffer);
    }
}
