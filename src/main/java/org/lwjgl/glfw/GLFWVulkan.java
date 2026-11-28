package org.lwjgl.glfw;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

import net.vulkanmod.compat263.WindowBridge;
import org.lwjgl.PointerBuffer;
import org.lwjgl.sdl.SDLProperties;
import org.lwjgl.sdl.SDLVideo;
import org.lwjgl.sdl.SDLVulkan;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRAndroidSurface;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkAndroidSurfaceCreateInfoKHR;
import org.lwjgl.vulkan.VkInstance;

/**
 * VulkanMod 需要的 GLFW-Vulkan 接口（26.3 不带 lwjgl-glfw，由本模组提供）。
 *
 * 0.3.0 策略：
 *   GL 窗口（SDL_WINDOW_OPENGL）在这台设备上无法交出 Vulkan 能接受的 surface
 *   （vkCreateAndroidSurfaceKHR 恒定返回 VK_ERROR_EXTENSION_NOT_PRESENT）。
 *   因此不再复用 MC 的窗口，而是自己用 SDL 创建一个带 SDL_WINDOW_VULKAN 标志的窗口，
 *   并用 SDL_Vulkan_CreateSurface 建 surface，交给 VulkanMod 的实例使用。
 */
public final class GLFWVulkan {

    private GLFWVulkan() {
    }

    private static final int VK_SUCCESS = 0;
    private static final int VK_ERROR_INITIALIZATION_FAILED = -3;

    private static final long SDL_WINDOW_VULKAN = 0x10000000L;
    private static final String PROP_ANDROID_WINDOW = "SDL.window.android.window";

    private static volatile boolean dumped = false;
    private static volatile long vkWindow = 0L;
    private static volatile long vkSurface = 0L;

    public static PointerBuffer glfwGetRequiredInstanceExtensions() {
        dumpInstanceExtensions();
        PointerBuffer buf = org.lwjgl.BufferUtils.createPointerBuffer(2);
        buf.put(MemoryUtil.memUTF8("VK_KHR_surface"));
        buf.put(MemoryUtil.memUTF8(KHRAndroidSurface.VK_KHR_ANDROID_SURFACE_EXTENSION_NAME));
        buf.flip();
        return buf;
    }

    public static void glfwInitVulkanLoader(long loader) {
        // no-op
    }

    public static boolean glfwVulkanSupported() {
        return true;
    }

    private static void dumpInstanceExtensions() {
        if (dumped) {
            return;
        }
        dumped = true;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer count = stack.ints(0);
            org.lwjgl.vulkan.VK10.vkEnumerateInstanceExtensionProperties((CharSequence) null, count, null);
            int n = count.get(0);
            StringBuilder sb = new StringBuilder();
            if (n > 0) {
                org.lwjgl.vulkan.VkExtensionProperties.Buffer props =
                        org.lwjgl.vulkan.VkExtensionProperties.malloc(n, stack);
                org.lwjgl.vulkan.VK10.vkEnumerateInstanceExtensionProperties((CharSequence) null, count, props);
                for (int i = 0; i < props.capacity(); i++) {
                    sb.append(props.get(i).extensionNameString()).append(' ');
                }
            }
            System.out.println("[vk11/surface] driver instance ext count=" + n + " : " + sb);
        } catch (Throwable t) {
            System.out.println("[vk11/surface] enumerate failed: " + t);
        }
    }

    private static long androidWindow(long sdlWindow) {
        try {
            int props = SDLVideo.SDL_GetWindowProperties(sdlWindow);
            if (props == 0) {
                return 0L;
            }
            return SDLProperties.SDL_GetPointerProperty(props, PROP_ANDROID_WINDOW, 0L);
        } catch (Throwable t) {
            return 0L;
        }
    }

    /** 取 MC 主窗口的像素尺寸，用于新建 Vulkan 窗口。 */
    private static int[] mainWindowSize() {
        long main = WindowBridge.window();
        if (main != 0L) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer w = stack.mallocInt(1);
                IntBuffer h = stack.mallocInt(1);
                if (SDLVideo.SDL_GetWindowSizeInPixels(main, w, h) && w.get(0) > 0 && h.get(0) > 0) {
                    return new int[] { w.get(0), h.get(0) };
                }
            } catch (Throwable ignored) {
            }
        }
        return new int[] { 1280, 720 };
    }

    public static int glfwCreateWindowSurface(VkInstance instance, long window,
                                              VkAllocationCallbacks allocator,
                                              LongBuffer pSurface) {
        if (instance == null || pSurface == null) {
            return VK_ERROR_INITIALIZATION_FAILED;
        }
        long alloc = allocator == null ? 0L : allocator.address();

        if (vkSurface != 0L) {
            pSurface.put(0, vkSurface);
            System.out.println("[vk11/surface] reuse cached surface=0x" + Long.toHexString(vkSurface));
            return VK_SUCCESS;
        }

        int[] size = mainWindowSize();
        long win = 0L;
        try {
            win = SDLVideo.SDL_CreateWindow("Minecraft", size[0], size[1], SDL_WINDOW_VULKAN);
        } catch (Throwable t) {
            System.out.println("[vk11/surface] SDL_CreateWindow(VULKAN) failed: " + t);
        }
        System.out.println("[vk11/surface] vulkan sdl window=0x" + Long.toHexString(win)
                + " size=" + size[0] + "x" + size[1]);
        if (win == 0L) {
            return VK_ERROR_INITIALIZATION_FAILED;
        }

        // SDL 原生路径：窗口带 SDL_WINDOW_VULKAN 时才可能成功
        try {
            boolean ok = SDLVulkan.nSDL_Vulkan_CreateSurface(win, instance.address(), alloc,
                    MemoryUtil.memAddress(pSurface));
            System.out.println("[vk11/surface] SDL_Vulkan_CreateSurface -> " + ok);
            if (ok) {
                vkWindow = win;
                vkSurface = pSurface.get(0);
                System.out.println("[vk11/surface] OK surface=0x" + Long.toHexString(vkSurface));
                return VK_SUCCESS;
            }
        } catch (Throwable t) {
            System.out.println("[vk11/surface] SDL path threw: " + t);
        }

        // 诊断：同一窗口走 VK_KHR_android_surface
        long anw = androidWindow(win);
        int res = createAndroidSurface(instance, anw, alloc, pSurface);
        System.out.println("[vk11/surface] android fallback anw=0x" + Long.toHexString(anw)
                + " -> " + res);
        if (res == VK_SUCCESS) {
            vkWindow = win;
            vkSurface = pSurface.get(0);
            return VK_SUCCESS;
        }
        SDLVideo.SDL_DestroyWindow(win);
        return VK_ERROR_INITIALIZATION_FAILED;
    }

    private static int createAndroidSurface(VkInstance instance, long anw, long alloc,
                                            LongBuffer pSurface) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkAndroidSurfaceCreateInfoKHR info = VkAndroidSurfaceCreateInfoKHR.calloc(stack)
                    .sType(KHRAndroidSurface.VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR)
                    .flags(0)
                    .window(anw);
            return KHRAndroidSurface.nvkCreateAndroidSurfaceKHR(instance, info.address(), alloc,
                    MemoryUtil.memAddress(pSurface));
        } catch (Throwable t) {
            System.out.println("[vk11/surface] android path threw: " + t);
            return VK_ERROR_INITIALIZATION_FAILED;
        }
    }
}
