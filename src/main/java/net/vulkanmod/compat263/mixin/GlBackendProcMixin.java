package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.opengl.GlBackend;
import org.lwjgl.opengl.GL;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 26.3 的 GlBackend.loadLibrary() 做一次“符号地址一致性”检查：
 *   SDL_GL_LoadLibrary(GL.getFunctionProvider().getPath())
 *   if (LWJGL 解析的 glGetError != SDL 解析的 glGetError) throw BackendCreationException("glGetError mismatch")
 * 手机上 GL 由翻译层提供：LWJGL 走 dlsym，SDL 走 eglGetProcAddress，地址必然不同，
 * 于是该检查在任意翻译层上必失败。这里把 SDL 的解析结果替换为 LWJGL 的结果。
 */
@Mixin(GlBackend.class)
public class GlBackendProcMixin {

    @Redirect(
        method = "loadLibrary",
        at = @At(
            value = "INVOKE",
            target = "Lorg/lwjgl/sdl/SDLVideo;SDL_GL_GetProcAddress(Ljava/lang/CharSequence;)J"
        )
    )
    private long vk11$alignProcAddress(CharSequence name) {
        return GL.getFunctionProvider().getFunctionAddress(name);
    }
}