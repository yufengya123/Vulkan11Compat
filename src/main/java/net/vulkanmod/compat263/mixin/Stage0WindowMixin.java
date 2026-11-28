package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.opengl.GlBackend;
import net.vulkanmod.compat263.Stage0;
import net.vulkanmod.compat263.WindowBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 抓取 26.3 的 SDL 窗口句柄（GlBackend.createWindow 的返回值），
 * 存入 WindowBridge 并触发阶段 0 的 Vulkan 初始化。
 */
@Mixin(GlBackend.class)
public class Stage0WindowMixin {

    @Inject(method = "createWindow(Ljava/lang/String;IIJ)J", at = @At("RETURN"))
    private void vk11$onWindowCreated(String title, int width, int height, long monitor,
                                      CallbackInfoReturnable<Long> cir) {
        long handle = cir.getReturnValue();
        WindowBridge.set(handle);
        System.out.println("[vk11/stage0] captured SDL window=0x" + Long.toHexString(handle));
        Stage0.run(handle);
    }
}