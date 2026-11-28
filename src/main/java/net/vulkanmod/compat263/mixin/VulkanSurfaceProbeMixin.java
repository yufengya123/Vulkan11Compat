package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuSurface;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 只做观测：26.3 自己的 Vulkan 后端在建立 surface 时，窗口句柄与 surface 分别是什么。
 * 用于判定“Vulkan 标志的窗口”在这台设备上能否真正建立 surface。
 */
@Mixin(VulkanGpuSurface.class)
public abstract class VulkanSurfaceProbeMixin {

    @Shadow
    private long surface;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void vk11compat$probeReturn(VulkanDevice device, long window, CallbackInfo ci) {
        System.out.println("[vk11/probe-surface] OK surface=0x" + Long.toHexString(this.surface)
                + " window=0x" + Long.toHexString(window));
    }
}