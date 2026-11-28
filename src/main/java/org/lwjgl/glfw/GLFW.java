package org.lwjgl.glfw;

import java.nio.IntBuffer;

import net.vulkanmod.compat263.WindowBridge;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.system.MemoryUtil;

/**
 * 26.3 的 classpath 中不存在真正的 lwjgl-glfw，本类只为 VulkanMod 的
 * net.vulkanmod.vulkan.* 提供它实际用到的那两个函数，转接到 SDL3。
 */
public final class GLFW {

    /** GLFW_PLATFORM_NULL */
    public static final int GLFW_PLATFORM_NULL = 0x00060005;

    /** 26.3 只有 SDL，没有 GLFW platform，一律按 NULL platform 上报。 */
    public static int glfwGetPlatform() {
        return GLFW_PLATFORM_NULL;
    }

    /** 转接 SDL_GetWindowSizeInPixels。 */
    public static void glfwGetFramebufferSize(long window, IntBuffer width, IntBuffer height) {
        long win = window != 0L ? window : WindowBridge.window();
        if (win == 0L) {
            return;
        }
        SDLVideo.nSDL_GetWindowSizeInPixels(win,
                MemoryUtil.memAddressSafe(width),
                MemoryUtil.memAddressSafe(height));
    }
}