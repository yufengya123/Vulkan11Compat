package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanQueue;
import net.vulkanmod.compat263.QueueSubmitCompat;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSubmitInfo2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Submission.close() 里用 vkQueueSubmit2KHR 提交，Mali 1.1 驱动没有 sync2，
 * 改走 vkQueueSubmit（时间线值通过 VK_KHR_timeline_semaphore 携带）。
 */
@Mixin(VulkanQueue.Submission.class)
public abstract class VulkanQueueSubmissionMixin {

    @Redirect(
            method = "close",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRSynchronization2;vkQueueSubmit2KHR(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkSubmitInfo2$Buffer;J)I"))
    private int vk11compat$queueSubmit2(VkQueue queue, VkSubmitInfo2.Buffer submits, long fence) {
        return QueueSubmitCompat.queueSubmit2(queue, submits, fence);
    }
}