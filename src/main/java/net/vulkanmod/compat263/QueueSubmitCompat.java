package net.vulkanmod.compat263;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSemaphoreSubmitInfo;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.lwjgl.vulkan.VkSubmitInfo2;
import org.lwjgl.vulkan.VkTimelineSemaphoreSubmitInfo;

import java.nio.IntBuffer;
import java.nio.LongBuffer;

/**
 * 把 vkQueueSubmit2(KHR) 的 VkSubmitInfo2 翻译成 Vulkan 1.1 的 vkQueueSubmit。
 *
 * Mali 驱动没有 VK_KHR_synchronization2（真实枚举 68 个扩展里没有），
 * 所以 KHRSynchronization2.vkQueueSubmit2KHR 的函数指针是 NULL。
 * 时间线信号量的数值通过 VK_KHR_timeline_semaphore 的
 * VkTimelineSemaphoreSubmitInfo 携带（该扩展驱动是支持的）。
 */
public final class QueueSubmitCompat {

    private QueueSubmitCompat() {
    }

    public static int queueSubmit2(VkQueue queue, VkSubmitInfo2.Buffer submits, long fence) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int total = submits.remaining();
            int start = submits.position();
            if (total <= 0) {
                return VK10.VK_SUCCESS;
            }
            int lastResult = VK10.VK_SUCCESS;
            for (int i = 0; i < total; i++) {
                VkSubmitInfo2 s = submits.get(start + i);
                long fenceForThis = (i == total - 1) ? fence : VK10.VK_NULL_HANDLE;

                int waitCount = s.waitSemaphoreInfoCount();
                LongBuffer waitSemaphores = null;
                IntBuffer waitStages = null;
                long[] waitValues = new long[Math.max(waitCount, 0)];
                boolean hasTimeline = false;
                if (waitCount > 0) {
                    waitSemaphores = stack.callocLong(waitCount);
                    waitStages = stack.callocInt(waitCount);
                    VkSemaphoreSubmitInfo.Buffer src = s.pWaitSemaphoreInfos();
                    for (int w = 0; w < waitCount; w++) {
                        VkSemaphoreSubmitInfo info = src.get(w);
                        waitSemaphores.put(w, info.semaphore());
                        waitStages.put(w, (int) info.stageMask());
                        waitValues[w] = info.value();
                        if (info.value() != 0L) {
                            hasTimeline = true;
                        }
                    }
                }

                int cmdCount = s.commandBufferInfoCount();
                PointerBuffer commandBuffers = null;
                if (cmdCount > 0) {
                    commandBuffers = stack.callocPointer(cmdCount);
                    var src = s.pCommandBufferInfos();
                    for (int c = 0; c < cmdCount; c++) {
                        commandBuffers.put(c, src.get(c).commandBuffer());
                    }
                }

                int signalCount = s.signalSemaphoreInfoCount();
                LongBuffer signalSemaphores = null;
                long[] signalValues = new long[Math.max(signalCount, 0)];
                if (signalCount > 0) {
                    signalSemaphores = stack.callocLong(signalCount);
                    VkSemaphoreSubmitInfo.Buffer src = s.pSignalSemaphoreInfos();
                    for (int g = 0; g < signalCount; g++) {
                        VkSemaphoreSubmitInfo info = src.get(g);
                        signalSemaphores.put(g, info.semaphore());
                        signalValues[g] = info.value();
                        if (info.value() != 0L) {
                            hasTimeline = true;
                        }
                    }
                }

                VkSubmitInfo submit = VkSubmitInfo.calloc(stack)
                        .sType(VK10.VK_STRUCTURE_TYPE_SUBMIT_INFO);
                if (waitCount > 0) {
                    submit.pWaitSemaphores(waitSemaphores).pWaitDstStageMask(waitStages);
                }
                if (cmdCount > 0) {
                    submit.pCommandBuffers(commandBuffers);
                }
                if (signalCount > 0) {
                    submit.pSignalSemaphores(signalSemaphores);
                }
                if (hasTimeline) {
                    VkTimelineSemaphoreSubmitInfo timeline = VkTimelineSemaphoreSubmitInfo.calloc(stack)
                            .sType(VK12.VK_STRUCTURE_TYPE_TIMELINE_SEMAPHORE_SUBMIT_INFO)
                            .waitSemaphoreValueCount(waitCount)
                            .signalSemaphoreValueCount(signalCount);
                    if (waitCount > 0) {
                        timeline.pWaitSemaphoreValues(stack.longs(waitValues));
                    }
                    if (signalCount > 0) {
                        timeline.pSignalSemaphoreValues(stack.longs(signalValues));
                    }
                    submit.pNext(timeline.address());
                }

                lastResult = VK10.vkQueueSubmit(queue, submit, fenceForThis);
                if (lastResult != VK10.VK_SUCCESS) {
                    CompatConfig.log("vkQueueSubmit 返回 " + lastResult);
                    return lastResult;
                }
            }
            if (lastResult == VK10.VK_SUCCESS) {
                PushDescriptorEmu.onSubmit();
            }
            return lastResult;
        }
    }
}