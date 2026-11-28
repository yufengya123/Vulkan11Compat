package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanGpuTextureView;
import net.vulkanmod.compat263.ImageViewRegistry;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.nio.LongBuffer;

/** 记录每个 imageView 的真实格式，销毁时移除 */
@Mixin(VulkanGpuTextureView.class)
public abstract class VulkanGpuTextureViewMixin {

    @Redirect(
            method = "<init>",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VK12;vkCreateImageView(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkImageViewCreateInfo;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I"))
    private int vk11compat$createImageView(VkDevice device, VkImageViewCreateInfo info,
                                           VkAllocationCallbacks allocator, LongBuffer views) {
        int result = org.lwjgl.vulkan.VK12.vkCreateImageView(device, info, allocator, views);
        if (result == 0 && views != null && info != null) {
            ImageViewRegistry.put(views.get(0), info.format());
        }
        return result;
    }

    @Redirect(
            method = "destroy",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VK12;vkDestroyImageView(Lorg/lwjgl/vulkan/VkDevice;JLorg/lwjgl/vulkan/VkAllocationCallbacks;)V"))
    private void vk11compat$destroyImageView(VkDevice device, long view, VkAllocationCallbacks allocator) {
        ImageViewRegistry.remove(view);
        org.lwjgl.vulkan.VK12.vkDestroyImageView(device, view, allocator);
    }
}