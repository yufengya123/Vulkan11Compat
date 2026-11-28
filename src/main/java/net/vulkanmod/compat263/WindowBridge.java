package net.vulkanmod.compat263;

/**
 * 保存 26.3 的 SDL 窗口句柄，供 VulkanMod 的 glfw 兼容层使用。
 * 26.3 的 classpath 中没有 lwjgl-glfw，所以 org.lwjgl.glfw.* 由本模组提供。
 */
public final class WindowBridge {
    private static volatile long sdlWindow = 0L;

    private WindowBridge() {
    }

    public static void set(long window) {
        sdlWindow = window;
    }

    public static long window() {
        return sdlWindow;
    }
}