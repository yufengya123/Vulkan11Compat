package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanRenderPass;
import com.mojang.renderpearl.backend.vulkan.VulkanRenderPipeline;
import net.vulkanmod.compat263.BeginRenderingEmu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * beginRendering 真正被翻译成 beginRenderPass 的时机在 setPipeline 之后：
 * 此时才能确定用哪个管线（也就确定了附件格式集合），从而建出 framebuffer。
 */
@Mixin(VulkanRenderPass.class)
public abstract class VulkanRenderPassFlushMixin {

    @Shadow
    protected VulkanRenderPipeline pipeline;

    @Inject(method = "setPipeline", at = @At("TAIL"))
    private void vk11compat$flushBegin(CallbackInfo ci) {
        BeginRenderingEmu.flushWithPipeline(this.pipeline);
    }
}