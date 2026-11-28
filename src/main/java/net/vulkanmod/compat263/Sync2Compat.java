package net.vulkanmod.compat263;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferMemoryBarrier;
import org.lwjgl.vulkan.VkBufferMemoryBarrier2;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkImageSubresourceRange;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkMemoryBarrier2;

/**
 * 把 vkCmdPipelineBarrier2(KHR) 的 VkDependencyInfo 翻译成 Vulkan 1.1 的
 * vkCmdPipelineBarrier。
 *
 * Mali-G57 的系统驱动只报 68 个设备扩展，其中没有 VK_KHR_synchronization2，
 * 因此 KHRSynchronization2 的函数指针是 NULL（LWJGL 在 Checks.check 里抛 NPE）。
 * 26.3 的 Vulkan 后端在 memoryBarrier / blitFromTexture 里无条件使用它，
 * 所以这里用 1.1 等价调用替代。
 */
public final class Sync2Compat {

    private Sync2Compat() {
    }

    public static void cmdPipelineBarrier2(VkCommandBuffer commandBuffer, VkDependencyInfo dependencyInfo) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int memoryCount = dependencyInfo.memoryBarrierCount();
            int bufferCount = dependencyInfo.bufferMemoryBarrierCount();
            int imageCount = dependencyInfo.imageMemoryBarrierCount();

            long srcStage = 0L;
            long dstStage = 0L;

            VkMemoryBarrier.Buffer memoryBarriers = null;
            if (memoryCount > 0) {
                VkMemoryBarrier2.Buffer src = dependencyInfo.pMemoryBarriers();
                memoryBarriers = VkMemoryBarrier.calloc(memoryCount, stack);
                for (int i = 0; i < memoryCount; i++) {
                    VkMemoryBarrier2 s = src.get(i);
                    srcStage |= s.srcStageMask();
                    dstStage |= s.dstStageMask();
                    memoryBarriers.get(i)
                            .sType(VK10.VK_STRUCTURE_TYPE_MEMORY_BARRIER)
                            .srcAccessMask((int) s.srcAccessMask())
                            .dstAccessMask((int) s.dstAccessMask());
                }
            }

            VkBufferMemoryBarrier.Buffer bufferBarriers = null;
            if (bufferCount > 0) {
                VkBufferMemoryBarrier2.Buffer src = dependencyInfo.pBufferMemoryBarriers();
                bufferBarriers = VkBufferMemoryBarrier.calloc(bufferCount, stack);
                for (int i = 0; i < bufferCount; i++) {
                    VkBufferMemoryBarrier2 s = src.get(i);
                    srcStage |= s.srcStageMask();
                    dstStage |= s.dstStageMask();
                    bufferBarriers.get(i)
                            .sType(VK10.VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER)
                            .srcAccessMask((int) s.srcAccessMask())
                            .dstAccessMask((int) s.dstAccessMask())
                            .srcQueueFamilyIndex(s.srcQueueFamilyIndex())
                            .dstQueueFamilyIndex(s.dstQueueFamilyIndex())
                            .buffer(s.buffer())
                            .offset(s.offset())
                            .size(s.size());
                }
            }

            VkImageMemoryBarrier.Buffer imageBarriers = null;
            if (imageCount > 0) {
                VkImageMemoryBarrier2.Buffer src = dependencyInfo.pImageMemoryBarriers();
                imageBarriers = VkImageMemoryBarrier.calloc(imageCount, stack);
                for (int i = 0; i < imageCount; i++) {
                    VkImageMemoryBarrier2 s = src.get(i);
                    srcStage |= s.srcStageMask();
                    dstStage |= s.dstStageMask();
                    VkImageSubresourceRange srcRange = s.subresourceRange();
                    VkImageSubresourceRange dstRange = VkImageSubresourceRange.calloc(stack)
                            .aspectMask(srcRange.aspectMask())
                            .baseMipLevel(srcRange.baseMipLevel())
                            .levelCount(srcRange.levelCount())
                            .baseArrayLayer(srcRange.baseArrayLayer())
                            .layerCount(srcRange.layerCount());
                    imageBarriers.get(i)
                            .sType(VK10.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                            .srcAccessMask((int) s.srcAccessMask())
                            .dstAccessMask((int) s.dstAccessMask())
                            .oldLayout(s.oldLayout())
                            .newLayout(s.newLayout())
                            .srcQueueFamilyIndex(s.srcQueueFamilyIndex())
                            .dstQueueFamilyIndex(s.dstQueueFamilyIndex())
                            .image(s.image())
                            .subresourceRange(dstRange);
                }
            }

            if (srcStage == 0L && dstStage == 0L) {
                srcStage = VK10.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
                dstStage = VK10.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
            }

            VK10.vkCmdPipelineBarrier(
                    commandBuffer,
                    (int) srcStage,
                    (int) dstStage,
                    dependencyInfo.dependencyFlags(),
                    memoryBarriers,
                    bufferBarriers,
                    imageBarriers);
        }
    }
}
