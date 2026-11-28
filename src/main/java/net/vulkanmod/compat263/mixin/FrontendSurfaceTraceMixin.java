package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.frontend.FrontendGpuSurface;
import net.vulkanmod.compat263.CompatConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 追踪表面的取图 / blit / 呈现是否真的被调用 */
@Mixin(FrontendGpuSurface.class)
public abstract class FrontendSurfaceTraceMixin {

    private static int vk11compat$nAcquire = 0;
    private static int vk11compat$nBlit = 0;
    private static int vk11compat$nPresent = 0;

    @Inject(method = "acquireNextTexture", at = @At("HEAD"))
    private void vk11compat$traceAcquire(CallbackInfo ci) {
        if (vk11compat$nAcquire++ < 3) {
            CompatConfig.log("trace: frontend acquireNextTexture");
        }
    }

    @Inject(method = "blitFromTexture", at = @At("HEAD"))
    private void vk11compat$traceBlit(CallbackInfo ci) {
        if (vk11compat$nBlit++ < 3) {
            CompatConfig.log("trace: frontend blitFromTexture");
        }
    }

    @Inject(method = "present", at = @At("HEAD"))
    private void vk11compat$tracePresent(CallbackInfo ci) {
        if (vk11compat$nPresent++ < 3) {
            CompatConfig.log("trace: frontend present");
        }
    }
}