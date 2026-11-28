package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanRenderPass;
import net.vulkanmod.compat263.PushDescriptorEmu;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkWriteDescriptorSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * pushDescriptors 用的是 vkCmdPushDescriptorSetKHR（扩展缺失 → 函数指针 NULL），
 * 改走「临时描述符集 + vkCmdBindDescriptorSets」。
 */
@Mixin(VulkanRenderPass.class)
public abstract class VulkanRenderPassPushDescriptorMixin {

    @Redirect(
            method = "pushDescriptors",
            at = @At(value = "INVOKE",
                    target = "Lorg/lwjgl/vulkan/KHRPushDescriptor;vkCmdPushDescriptorSetKHR(Lorg/lwjgl/vulkan/VkCommandBuffer;IJILorg/lwjgl/vulkan/VkWriteDescriptorSet$Buffer;)V"))
    private void vk11compat$pushDescriptor(VkCommandBuffer commandBuffer, int pipelineBindPoint, long layout,
                                           int set, VkWriteDescriptorSet.Buffer writes) {
        PushDescriptorEmu.push(commandBuffer, pipelineBindPoint, layout, set, writes);
    }
}