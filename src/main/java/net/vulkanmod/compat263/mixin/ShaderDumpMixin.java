package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.backend.opengl.GlPipelineRecompiler;
import com.mojang.renderpearl.backend.opengl.GlShaderModule;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;

/**
 * compileShader(String name, ShaderType type, String source)
 * 把第三参数（真正的 GLSL 源码）落盘到 <游戏目录>/vk11_shader_dump/
 */
@Mixin(GlPipelineRecompiler.class)
public class ShaderDumpMixin {

    private static int vk11$count = 0;

    @Inject(method = "compileShader", at = @At("HEAD"))
    private void vk11$dump(String name, ShaderType type, String source,
                           CallbackInfoReturnable<GlShaderModule> cir) {
        try {
            if (source == null || vk11$count >= 80) {
                return;
            }
            String t = (type == null) ? "UNKNOWN" : type.name();
            File dir = new File("vk11_shader_dump");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                return;
            }
            int idx = vk11$count++;
            String safe = (name == null ? "noname" : name.replaceAll("[^A-Za-z0-9_.-]", "_"));
            if (safe.length() > 40) {
                safe = safe.substring(0, 40);
            }
            File f = new File(dir, String.format("%02d_%s_%s.glsl", idx, t, safe));
            Files.write(f.toPath(), source.getBytes(StandardCharsets.UTF_8));
            Files.write(new File(dir, "index.txt").toPath(),
                    (idx + "\t" + t + "\t" + safe + "\t" + source.length() + "B" + System.lineSeparator())
                            .getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Throwable ignored) {
        }
    }
}