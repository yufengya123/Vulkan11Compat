package net.vulkanmod.compat263.mixin;

import net.minecraft.client.Minecraft;
import net.vulkanmod.compat263.CompatConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 确认主渲染帧循环是否真的跑起来 */
@Mixin(Minecraft.class)
public abstract class MinecraftRenderFrameTraceMixin {

    private static int vk11compat$nFrame = 0;

    @Inject(method = "renderFrame", at = @At("HEAD"))
    private void vk11compat$traceFrame(boolean renderOnly, CallbackInfo ci) {
        if (vk11compat$nFrame++ < 3) {
            CompatConfig.log("trace: Minecraft.renderFrame(renderOnly=" + renderOnly + ")");
        }
    }
}