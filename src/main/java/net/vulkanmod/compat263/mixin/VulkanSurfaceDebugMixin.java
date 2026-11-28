package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface;
import net.vulkanmod.compat263.CompatConfig;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.nio.IntBuffer;

/** 打印交换链取图 / blit / present 的结果，用于判断画面是否真的上屏 */
@Mixin(VulkanGpuSurface.class)
public abstract class VulkanSurfaceDebugMixin {

    private static int vk11compat$acquireCount = 0;
    private static int vk11compat$presentCount = 0;
    private static int vk11compat$blitCount = 0;

    @Redirect(
            method = "acquireNextTexture",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkAcquireNextImageKHR(Lorg/lwjgl/vulkan/VkDevice;JJJJLjava/nio/IntBuffer;)I"))
    private int vk11compat$acquire(VkDevice device, long swapchain, long timeout, long semaphore, long fence,
                                   IntBuffer imageIndex) {
        int result = KHRSwapchain.vkAcquireNextImageKHR(device, swapchain, timeout, semaphore, fence, imageIndex);
        if (vk11compat$acquireCount++ < 5) {
            CompatConfig.log("acquire: result=" + result + " index=" + (imageIndex == null ? -1 : imageIndex.get(0)));
        }
        return result;
    }

    @Redirect(
            method = "present",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRSwapchain;vkQueuePresentKHR(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkPresentInfoKHR;)I"))
    private int vk11compat$present(VkQueue queue, VkPresentInfoKHR presentInfo) {
        int result = KHRSwapchain.vkQueuePresentKHR(queue, presentInfo);
        if (vk11compat$presentCount++ < 5) {
            CompatConfig.log("present: result=" + result);
        }
        return result;
    }

    @Redirect(
            method = "blitFromTexture",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VK12;vkCmdBlitImage(Lorg/lwjgl/vulkan/VkCommandBuffer;JIJILorg/lwjgl/vulkan/VkImageBlit$Buffer;I)V"))
    private void vk11compat$blit(VkCommandBuffer commandBuffer, long srcImage, int srcImageLayout, long dstImage,
                                 int dstImageLayout, VkImageBlit.Buffer regions, int filter) {
        if (vk11compat$blitCount++ < 5) {
            CompatConfig.log("blit: src=0x" + Long.toHexString(srcImage) + " srcLayout=" + srcImageLayout
                    + " dst=0x" + Long.toHexString(dstImage) + " dstLayout=" + dstImageLayout
                    + " regions=" + (regions == null ? -1 : regions.remaining()));
        }
        org.lwjgl.vulkan.VK12.vkCmdBlitImage(commandBuffer, srcImage, srcImageLayout, dstImage, dstImageLayout,
                regions, filter);
    }
}