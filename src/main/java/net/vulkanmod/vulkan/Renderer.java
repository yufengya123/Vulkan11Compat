package net.vulkanmod.vulkan;

/**
 * 占位实现。
 *
 * VulkanMod 原来的 net.vulkanmod.vulkan.Renderer 绑定的是 1.21 的 blaze3d
 * （LevelRenderer / GameRenderer 等），在 26.3 上不可用，所以没有搬运。
 * 但 Vulkan.initVulkan() 的最后一步是 Renderer.initRenderer()，阶段 0 只需要
 * 走到 swapchain，因此用这个空壳顶替，把渲染接管留到后面的阶段。
 */
public class Renderer {

    private static final Renderer INSTANCE = new Renderer();

    public static void initRenderer() {
        System.out.println("[vk11/renderer] stub Renderer.initRenderer() 已调用（上层渲染暂未接管）");
    }

    public static Renderer getInstance() {
        return INSTANCE;
    }

    public static int getFramesNum() {
        return 3;
    }

    public static int getCurrentFrame() {
        return 0;
    }

    public static void scheduleSwapChainUpdate() {
    }

    public void cleanUpResources() {
    }
}