package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.opengl.GlBackend;
import com.sun.jna.Library;
import com.sun.jna.Native;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.File;
import java.io.FileInputStream;
import java.util.Properties;

/**
 * 在 GlBackend.loadLibrary() 的最开始（SDL_GL_LoadLibrary / Mesa EGL 初始化之前）
 * 通过 libc 的 setenv 注入环境变量。
 *
 * 用途：给 Mesa / zink 打开调试输出（MESA_DEBUG、ZINK_DEBUG 等），
 * 变量从 config/vk11compat.properties 里以 "env." 开头的键读取，例如：
 *   env.MESA_DEBUG=1
 *   env.ZINK_DEBUG=info
 */
@Mixin(GlBackend.class)
public class GlBackendEnvMixin {

    public interface LibC extends Library {
        int setenv(String name, String value, int overwrite);
    }

    private static boolean vk11$envDone = false;

    private static LibC vk11$libc() {
        return Native.load("c", LibC.class);
    }

    @Inject(method = "loadLibrary", at = @At("HEAD"))
    private void vk11$injectEnv(CallbackInfo ci) {
        if (vk11$envDone) {
            return;
        }
        vk11$envDone = true;
        try {
            File f = new File("config/vk11compat.properties");
            if (!f.isFile()) {
                System.out.println("[Vk11Compat] 未找到配置文件，跳过 env 注入: " + f.getAbsolutePath());
                return;
            }
            Properties p = new Properties();
            try (FileInputStream in = new FileInputStream(f)) {
                p.load(in);
            }
            LibC libc = vk11$libc();
            int n = 0;
            for (String k : p.stringPropertyNames()) {
                if (k.startsWith("env.") && k.length() > 4) {
                    String name = k.substring(4);
                    String val = p.getProperty(k);
                    int rc = libc.setenv(name, val, 1);
                    System.out.println("[Vk11Compat] setenv " + name + "=" + val + " rc=" + rc);
                    n++;
                }
            }
            System.out.println("[Vk11Compat] env 注入完成，共 " + n + " 项");
        } catch (Throwable t) {
            System.out.println("[Vk11Compat] env 注入失败: " + t);
        }
    }
}