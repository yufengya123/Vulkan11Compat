package net.vulkanmod.compat263;

import java.io.InputStream;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.framebuffer.SwapChain;
import net.vulkanmod.vulkan.queue.CommandPool;
import net.vulkanmod.vulkan.queue.GraphicsQueue;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkImageSubresourceRange;
import org.lwjgl.vulkan.VkPresentInfoKHR;

/**
 * 阶段 1：往 VulkanMod 已经建好的交换链上清一屏颜色并 present。
 *
 * 这是"画面第一次由 Vulkan 产生"的最小验证：
 * 不涉及 shader / pipeline / renderpass，只用 vkCmdClearColorImage + 布局转换。
 */
public final class Stage1 {

    private Stage1() {
    }

    private static boolean enabled(String key) {
        try {
            Path p = Path.of("config", "vk11compat.properties");
            if (Files.isReadable(p)) {
                Properties pr = new Properties();
                try (InputStream in = Files.newInputStream(p)) {
                    pr.load(in);
                }
                return "true".equalsIgnoreCase(pr.getProperty(key, "false"));
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static void run() {
        if (!enabled("stage1")) {
            return;
        }
        Thread t = new Thread(Stage1::presentLoop, "vk11-stage1");
        t.setDaemon(true);
        t.start();
    }

    private static void presentLoop() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            SwapChain sc = Vulkan.getSwapChain();
            if (sc == null) {
                System.out.println("[vk11/stage1] swapchain is null, abort");
                return;
            }
            long swapchain = sc.getId();
            int images = sc.getImagesNum();
            GraphicsQueue queue = net.vulkanmod.vulkan.device.DeviceManager.getGraphicsQueue();
            if (queue == null) {
                System.out.println("[vk11/stage1] GraphicsQueue.INSTANCE is null, abort");
                return;
            }
            System.out.println("[vk11/stage1] swapchain=0x" + Long.toHexString(swapchain)
                    + " images=" + images + " extent=" + sc.getExtent().width() + "x" + sc.getExtent().height());

            VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack)
                    .aspectMask(VK10.VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0)
                    .levelCount(1)
                    .baseArrayLayer(0)
                    .layerCount(1);

            VkClearColorValue color = VkClearColorValue.calloc(stack);
            color.float32(0, 0.15f);
            color.float32(1, 0.55f);
            color.float32(2, 0.95f);
            color.float32(3, 1.0f);

            LongBuffer pSwapchain = stack.longs(swapchain);

            for (int frame = 0; frame < 4; frame++) {
                IntBuffer pIndex = stack.mallocInt(1);
                CommandPool.CommandBuffer cb = queue.beginCommands();
                VkCommandBuffer cmd = cb.getHandle();
                VkDevice device = cmd.getDevice();

                int acq = KHRSwapchain.vkAcquireNextImageKHR(device, swapchain, ~0L,
                        VK10.VK_NULL_HANDLE, VK10.VK_NULL_HANDLE, pIndex);
                if (acq != 0) {
                    System.out.println("[vk11/stage1] vkAcquireNextImageKHR -> " + acq + " (frame " + frame + ")");
                    break;
                }
                int index = pIndex.get(0);
                VulkanImage img = sc.getImages().get(index);
                long image = img.getId();

                // UNDEFINED -> TRANSFER_DST_OPTIMAL
                VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                        .sType(VK10.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .srcAccessMask(0)
                        .dstAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT)
                        .oldLayout(VK10.VK_IMAGE_LAYOUT_UNDEFINED)
                        .newLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                        .srcQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK10.VK_QUEUE_FAMILY_IGNORED)
                        .image(image);
                barrier.get(0).subresourceRange(range);

                VK10.vkCmdPipelineBarrier(cmd,
                        VK10.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                        VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                        0, null, null, barrier);

                VK10.vkCmdClearColorImage(cmd, image, VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        color, range);

                // TRANSFER_DST_OPTIMAL -> PRESENT_SRC_KHR
                barrier.get(0)
                        .srcAccessMask(VK10.VK_ACCESS_TRANSFER_WRITE_BIT)
                        .dstAccessMask(0)
                        .oldLayout(VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                        .newLayout(KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);

                VK10.vkCmdPipelineBarrier(cmd,
                        VK10.VK_PIPELINE_STAGE_TRANSFER_BIT,
                        VK10.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                        0, null, null, barrier);

                queue.submitCommands(cb);
                queue.waitIdle();

                VkPresentInfoKHR present = VkPresentInfoKHR.calloc(stack)
                        .sType(KHRSwapchain.VK_STRUCTURE_TYPE_PRESENT_INFO_KHR)
                        .pSwapchains(pSwapchain)
                        .pImageIndices(pIndex);

                int res = KHRSwapchain.vkQueuePresentKHR(queue.queue(), present);
                System.out.println("[vk11/stage1] present frame=" + frame + " image=" + index
                        + " result=" + res);
                if (res != 0) {
                    break;
                }
            }
            System.out.println("[vk11/stage1] done");
        } catch (Throwable t) {
            System.out.println("[vk11/stage1] FAILED: " + t);
            t.printStackTrace();
        }
    }
}