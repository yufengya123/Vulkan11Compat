package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import net.vulkanmod.compat263.BeginRenderingEmu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 清屏钩子：让 render pass 保持「懒开」，并且绝不允许清屏落在 pass 外。
 *
 * 背景：vkCmdClearAttachments 只能在 render pass 内调用。我们把
 * vkCmdBeginRendering 降级成 beginRenderPass 并把真正的 begin 推到 setPipeline，
 * 于是「先清 slot、再画物品」的路径可能在无 pass 状态下清附件，
 * libGLES_mali.so+0x6b4a28 直接 SIGSEGV（开背包必崩，1.0.0~1.0.5 反复出现）。
 *
 * 这里做成 cancellable：补开不出 pass 时**跳过这次清屏**，宁可少清一块 GUI
 * 也不让驱动段错误。日志会写清是哪种分支，便于定位。
 *
 * 安全设计：require = 0 —— 万一目标方法匹配不上，注入被静默跳过而不抛
 * InjectionError（1.0.2 就是这样把游戏卡死在类加载阶段的）。
 */
@Mixin(VulkanCommandEncoder.class)
public class VulkanCommandEncoderClearMixin {

    static {
        // 合并进 VulkanCommandEncoder 的 <clinit>
        BeginRenderingEmu.markClearHook();
    }

    /**
     * 不带描述符匹配 —— 9 参和 4 参重载都会被命中。4 参重载内部会转调 9 参的，
     * 所以可能触发两次；BeginRenderingEmu.onClearNeeded() 幂等。
     */
    @Inject(method = "clearColorAndDepthTextures", at = @At("HEAD"), require = 0, cancellable = true)
    private void vk11compat$beforeClearClearAttachments(CallbackInfo ci) {
        if (!BeginRenderingEmu.onClearNeeded()) {
            // 无法保证清屏发生在 render pass 内 —— 跳过，换取不崩
            ci.cancel();
        }
    }
}