package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.api.device.GpuBackend;
import net.minecraft.client.PreferredGraphicsApi;
import net.vulkanmod.compat263.CompatConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 核心劫持点。
 *
 * 26.3 的 Minecraft 构造器会：
 *   1) 取 preferredGraphicsBackend 选项 -> PreferredGraphicsApi
 *   2) 调用 getBackendsToTry() 得到按优先级排列的后端数组
 *   3) 依次 loadLibrary()/createDevice()，第一个成功的后端决定窗口类型
 *      （Window 构造时用这个 backend.createWindow，Vulkan 会带 SDL_WINDOW_VULKAN 标志）
 *
 * 所以我们把返回数组改成 Vulkan 优先，就等价于 VulkanMod 里
 * “用户选 OpenGL，启动时被替换成系统 Vulkan 渲染”。
 * 如果 Vulkan 初始化抛异常，MC 会自动继续尝试下一个后端（OpenGL），
 * 所以原版 GL 路径仍然可用，不会出现 VulkanMod 那种直接崩溃。
 */
@Mixin(PreferredGraphicsApi.class)
public abstract class GraphicsApiHijackMixin {

    @Inject(method = "getBackendsToTry", at = @At("RETURN"), cancellable = true)
    private void vk11compat$preferVulkanBackend(CallbackInfoReturnable<GpuBackend[]> cir) {
        if (!CompatConfig.hijackGlBackend()) {
            return;
        }
        try {
            GpuBackend[] backends = cir.getReturnValue();
            if (backends == null || backends.length < 2) {
                return;
            }
            GpuBackend vulkan = null;
            int vulkanIndex = -1;
            for (int i = 0; i < backends.length; i++) {
                GpuBackend backend = backends[i];
                if (backend != null && "Vulkan".equals(backend.getName())) {
                    vulkan = backend;
                    vulkanIndex = i;
                    break;
                }
            }
            if (vulkan == null || vulkanIndex == 0) {
                return;
            }
            GpuBackend[] reordered = new GpuBackend[backends.length];
            reordered[0] = vulkan;
            int cursor = 1;
            for (GpuBackend backend : backends) {
                if (backend != vulkan) {
                    reordered[cursor++] = backend;
                }
            }
            CompatConfig.log("已劫持图形后端顺序: [" + reordered[0].getName() + ", " + reordered[1].getName()
                    + "] （用户选择的 OpenGL 被重定向到系统 Vulkan，失败会自动回退）");
            cir.setReturnValue(reordered);
        } catch (Throwable t) {
            CompatConfig.log("后端顺序劫持失败，保持原版行为: " + t);
        }
    }
}