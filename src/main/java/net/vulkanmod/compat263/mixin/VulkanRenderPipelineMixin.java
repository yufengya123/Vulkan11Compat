package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanRenderPipeline;
import net.vulkanmod.compat263.DynamicRenderingEmu;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.nio.LongBuffer;

/**
 * 管线创建前把 dynamic rendering 配置换成等价的 render pass，
 * 否则 Mali 1.1 驱动在 vkCreateGraphicsPipelines 里直接 SIGSEGV。
 */
@Mixin(VulkanRenderPipeline.class)
public abstract class VulkanRenderPipelineMixin {

    @Redirect(
            method = "compile(Lcom/mojang/renderpearl/backend/vulkan/VulkanDevice;Lcom/mojang/renderpearl/backend/api/BackendRenderPipeline$CreateInfo;)Lcom/mojang/renderpearl/backend/vulkan/VulkanRenderPipeline;",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VK12;vkCreateGraphicsPipelines(Lorg/lwjgl/vulkan/VkDevice;JLorg/lwjgl/vulkan/VkGraphicsPipelineCreateInfo$Buffer;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I"))
    private static int vk11compat$createGraphicsPipelines(VkDevice device, long pipelineCache,
                                                          VkGraphicsPipelineCreateInfo.Buffer infos,
                                                          VkAllocationCallbacks allocator, LongBuffer pipelines) {
        long[] rps = DynamicRenderingEmu.patch(infos, device);
        int result = org.lwjgl.vulkan.VK12.vkCreateGraphicsPipelines(device, pipelineCache, infos, allocator, pipelines);
        if (result == 0) {
            net.vulkanmod.compat263.BeginRenderingEmu.recordPipelines(pipelines, rps);
        }
        return result;
    }

    @Redirect(
            method = "compile(Lcom/mojang/renderpearl/backend/vulkan/VulkanDevice;Lcom/mojang/renderpearl/backend/api/BackendRenderPipeline$CreateInfo;)Lcom/mojang/renderpearl/backend/vulkan/VulkanRenderPipeline;",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VK12;vkCreateDescriptorSetLayout(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkDescriptorSetLayoutCreateInfo;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I"))
    private static int vk11compat$createDescriptorSetLayout(VkDevice device,
                                                            org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo info,
                                                            VkAllocationCallbacks allocator, LongBuffer layouts) {
        int result = org.lwjgl.vulkan.VK12.vkCreateDescriptorSetLayout(device, info, allocator, layouts);
        if (result == 0 && layouts != null) {
            net.vulkanmod.compat263.DescriptorLayoutRegistry.record(info, layouts.get(0));
        }
        return result;
    }

    @Redirect(
            method = "compile(Lcom/mojang/renderpearl/backend/vulkan/VulkanDevice;Lcom/mojang/renderpearl/backend/api/BackendRenderPipeline$CreateInfo;)Lcom/mojang/renderpearl/backend/vulkan/VulkanRenderPipeline;",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/VK12;vkCreatePipelineLayout(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkPipelineLayoutCreateInfo;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I"))
    private static int vk11compat$createPipelineLayout(VkDevice device,
                                                       org.lwjgl.vulkan.VkPipelineLayoutCreateInfo info,
                                                       VkAllocationCallbacks allocator, LongBuffer layouts) {
        int result = org.lwjgl.vulkan.VK12.vkCreatePipelineLayout(device, info, allocator, layouts);
        if (result == 0 && layouts != null && info != null) {
            net.vulkanmod.compat263.DescriptorLayoutRegistry.recordPipelineLayout(layouts.get(0),
                    info.pSetLayouts());
        }
        return result;
    }
}