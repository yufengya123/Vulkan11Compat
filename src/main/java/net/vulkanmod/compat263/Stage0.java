package net.vulkanmod.compat263;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.vulkanmod.vulkan.Vulkan;

/**
 * 阶段 0：在 26.3 进程里用 VulkanMod 的 Vulkan 初始化链跑一次
 * （instance + surface + physical/logical device + swapchain），
 * 只验证链路，不接管渲染。
 */
public final class Stage0 {

    private static volatile boolean started = false;

    private Stage0() {
    }

    private static String prop(String key, String def) {
        try {
            Path p = Path.of("config", "vk11compat.properties");
            if (Files.isReadable(p)) {
                Properties pr = new Properties();
                try (InputStream in = Files.newInputStream(p)) {
                    pr.load(in);
                }
                return pr.getProperty(key, def);
            }
        } catch (Throwable ignored) {
        }
        return def;
    }

    /**
     * 早期版本：在 MC 创建任何窗口之前，由本模组自己创建一个带 SDL_WINDOW_VULKAN 的窗口，
     * 然后立刻跑 VulkanMod 的初始化链。
     *
     * 依据：本启动器的 SDL 只有一个原生窗口，SDL_CreateWindow(VULKAN) 只有作为“第一个窗口”
     * 才会真正拿到 VULKAN 标志；GL 窗口事后无法补标志。
     */
    public static void runEarly() {
        if (started) {
            return;
        }
        if (!"true".equalsIgnoreCase(prop("stage0", "true"))) {
            return;
        }
        if (!"true".equalsIgnoreCase(prop("earlyWindow", "true"))) {
            return;
        }
        started = true;

        Thread t = new Thread(() -> {
            long win = 0L;
            try {
                ensureVulkanModConfig();
                boolean sdl = org.lwjgl.sdl.SDLInit.SDL_Init(org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO);
                System.out.println("[vk11/early] SDL_Init(VIDEO) -> " + sdl);
                win = org.lwjgl.sdl.SDLVideo.SDL_CreateWindow("Minecraft", 1280, 720, 0x10000000L);
                System.out.println("[vk11/early] vulkan window=0x" + Long.toHexString(win));
                if (win == 0L) {
                    return;
                }
                Vulkan.window = win;
                System.out.println("[vk11/early] calling Vulkan.initVulkan ...");
                Vulkan.initVulkan(win);
                System.out.println("[vk11/early] OK surface=0x"
                        + Long.toHexString(Vulkan.getSurface())
                        + " swapchain=" + Vulkan.getSwapChain()
                        + " device=" + Vulkan.getDevice());
                try {
                    System.out.println("[vk11/early] swapchain extent="
                            + Vulkan.getSwapChain().getExtent().width() + "x"
                            + Vulkan.getSwapChain().getExtent().height()
                            + " images=" + Vulkan.getSwapChain().getImagesNum());
                } catch (Throwable t2) {
                    System.out.println("[vk11/early] extent query failed: " + t2);
                }
                Stage1.run();
            } catch (Throwable t3) {
                System.out.println("[vk11/early] FAILED: " + t3);
                t3.printStackTrace();
            }
        }, "vk11-early");
        t.setDaemon(true);
        t.start();
    }

    /**
     * VulkanMod 的配置由 Fabric 入口 Initializer.onInitializeClient() 建立；
     * 我们只搬了它的类，没跑入口，所以 DeviceManager 读 CONFIG.device 时会 NPE。
     * 这里直接补上：优先读它自己的配置文件，读不到就用默认值。
     */
    private static void ensureVulkanModConfig() {
        try {
            Class<?> initClass = Class.forName("net.vulkanmod.Initializer");
            java.lang.reflect.Field field = initClass.getField("CONFIG");
            if (field.get(null) != null) {
                return;
            }
            net.vulkanmod.config.Config config = null;
            try {
                config = net.vulkanmod.config.Config.load(
                        java.nio.file.Path.of("config", "vulkanmod_settings.json"));
            } catch (Throwable t) {
                System.out.println("[vk11/early] Config.load failed, using defaults: " + t);
            }
            if (config == null) {
                config = new net.vulkanmod.config.Config();
            }
            config.device = 0;
            field.set(null, config);
            System.out.println("[vk11/early] CONFIG 已初始化, device=" + config.device
                    + " imageCount=" + config.imageCount
                    + " frameQueueSize=" + config.frameQueueSize);
        } catch (Throwable t) {
            System.out.println("[vk11/early] CONFIG 初始化失败: " + t);
        }
    }

    public static void run(long window) {
        if (started) {
            return;
        }
        started = true;
        if (!"true".equalsIgnoreCase(prop("stage0", "true"))) {
            return;
        }
        if (window == 0L) {
            System.out.println("[vk11/stage0] window handle is 0, abort");
            return;
        }

        Thread t = new Thread(() -> {
            try {
                // 等 GL 后端把窗口/上下文都建立完，避免抢 SDL 资源
                Thread.sleep(3000L);
                System.out.println("[vk11/stage0] window=0x" + Long.toHexString(window));
                Vulkan.window = window;
                System.out.println("[vk11/stage0] calling Vulkan.initVulkan ...");
                Vulkan.initVulkan(window);
                System.out.println("[vk11/stage0] OK surface=0x"
                        + Long.toHexString(Vulkan.getSurface())
                        + " swapchain=" + Vulkan.getSwapChain()
                        + " device=" + Vulkan.getDevice());
                try {
                    System.out.println("[vk11/stage0] swapchain extent="
                            + Vulkan.getSwapChain().getExtent().width() + "x"
                            + Vulkan.getSwapChain().getExtent().height()
                            + " images=" + Vulkan.getSwapChain().getImagesNum());
                } catch (Throwable t2) {
                    System.out.println("[vk11/stage0] extent query failed: " + t2);
                }
            } catch (Throwable t3) {
                System.out.println("[vk11/stage0] FAILED: " + t3);
                t3.printStackTrace();
            }
        }, "vk11-stage0");
        t.setDaemon(true);
        t.start();
    }
}