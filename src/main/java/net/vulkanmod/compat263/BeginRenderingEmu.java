package net.vulkanmod.compat263;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkClearValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkFramebufferCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkOffset2D;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkRenderingAttachmentInfo;
import org.lwjgl.vulkan.VkRenderingInfo;
import org.lwjgl.vulkan.VkRenderPassBeginInfo;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 vkCmdBeginRenderingKHR / vkCmdEndRenderingKHR 降级成
 * vkCmdBeginRenderPass / vkCmdEndRenderPass。
 *
 * 关键难点：VkRenderingInfo 只给出 imageView，拿不到附件格式。
 * 解决办法是「延迟到 setPipeline 时再真正开始 render pass」：
 * 管线创建时我们已经知道它的附件格式（DynamicRenderingEmu 记录），
 * 而 VulkanRenderPass.setPipeline 恰好能告诉我们用的是哪个管线。
 */
public final class BeginRenderingEmu {

    private static final Map<Long, Long> PIPELINE_TO_RP = new HashMap<>();
    private static final Map<Long, int[]> RP_FORMATS = new HashMap<>();
    private static final Map<String, long[]> FRAMEBUFFERS = new HashMap<>();
    private static final Map<String, Long> VARIANT_RPS = new HashMap<>();
    private static final ThreadLocal<Pending> PENDING = new ThreadLocal<>();

    // 热路径缓存：绝大多数连续的 begin 参数完全一致，直接复用，避免每次拼字符串查表
    private static long lastBaseRp = 0L;
    private static long[] lastColorViews = null;
    private static int[] lastColorLayouts = null;
    private static boolean[] lastColorClear = null;
    private static int[] lastColorStore = null;
    private static int lastDepthStore = VK10.VK_ATTACHMENT_STORE_OP_STORE;
    private static boolean lastDepthUnused = false;
    private static long lastDepthView = 0L;
    private static int lastWidth = 0;
    private static int lastHeight = 0;
    private static long lastVariant = 0L;
    private static long lastFramebuffer = 0L;
    private static int logCount = 0;

    private BeginRenderingEmu() {
    }

    private static final class Pending {
        VkCommandBuffer cmd;
        long[] colorViews = new long[0];
        int[] colorLayouts = new int[0];
        boolean[] colorClear = new boolean[0];
        int[] colorStore = new int[0];
        float[][] colorClearValues = new float[0][];
        long depthView = 0L;
        int depthLayout = 0;
        boolean depthClear;
        int depthStore = VK10.VK_ATTACHMENT_STORE_OP_STORE;
        float[] depthClearValue;
        /** 本帧管线声明不使用深度（由 withoutDepthPipeline 命中推出） */
    boolean depthUnused;
    int width;
        int height;
        int layers = 1;
        boolean begun;
    }

    public static void recordPipelines(LongBuffer handles, long[] rps) {
        if (handles == null || rps == null) {
            return;
        }
        for (int i = 0; i < rps.length && i < handles.remaining(); i++) {
            PIPELINE_TO_RP.put(handles.get(handles.position() + i), rps[i]);
        }
    }

    public static void recordRenderPassFormats(long renderPass, int[] formats) {
        RP_FORMATS.put(renderPass, formats);
    }
    private static void unusedPlaceholder(long renderPass, int[] colors, int depth) {
        RP_FORMATS.put(renderPass, colors);
    }


    public static void begin(VkCommandBuffer cmd, VkRenderingInfo info) {
        long t0 = System.nanoTime();
        try {
            begin0(cmd, info);
        } finally {
            Stats.beginNanos(System.nanoTime() - t0);
        }
    }

    private static void begin0(VkCommandBuffer cmd, VkRenderingInfo info) {
        try {
            Pending p = new Pending();
            p.cmd = cmd;
            int colorCount = info.colorAttachmentCount();
            VkRenderingAttachmentInfo.Buffer colors = info.pColorAttachments();
            if (colorCount > 0 && colors != null) {
                p.colorViews = new long[colorCount];
                p.colorLayouts = new int[colorCount];
                p.colorClear = new boolean[colorCount];
                p.colorStore = new int[colorCount];
                p.colorClearValues = new float[colorCount][];
                for (int i = 0; i < colorCount; i++) {
                    VkRenderingAttachmentInfo a = colors.get(i);
                    p.colorViews[i] = a.imageView();
                    p.colorLayouts[i] = a.imageLayout();
                    p.colorClear[i] = a.loadOp() == VK10.VK_ATTACHMENT_LOAD_OP_CLEAR;
                    p.colorStore[i] = a.storeOp();
                    if (p.colorClear[i] && a.clearValue() != null) {
                        VkClearValue cv = a.clearValue();
                        p.colorClearValues[i] = new float[] {
                                cv.color().float32(0), cv.color().float32(1),
                                cv.color().float32(2), cv.color().float32(3) };
                    }
                }
            }
            VkRenderingAttachmentInfo depth = info.pDepthAttachment();
            if (depth != null) {
                p.depthView = depth.imageView();
                p.depthLayout = depth.imageLayout();
                p.depthClear = depth.loadOp() == VK10.VK_ATTACHMENT_LOAD_OP_CLEAR;
                p.depthStore = depth.storeOp();
                if (p.depthClear && depth.clearValue() != null) {
                    VkClearValue cv = depth.clearValue();
                    p.depthClearValue = new float[] { cv.depthStencil().depth() };
                }
            }
            VkRect2D area = info.renderArea();
            if (area != null) {
                p.width = area.extent().width();
                p.height = area.extent().height();
            }
            if (info.layerCount() > 0) {
                p.layers = info.layerCount();
            }
            PENDING.set(p);
        } catch (Throwable t) {
            CompatConfig.log("beginRendering 记录失败: " + t);
        }
    }

    /** 在 setPipeline 之后真正开始 render pass；管线句柄从对象里反射取出 */
    public static void flushWithPipeline(Object pipeline) {
        long t0 = System.nanoTime();
        try {
            flushWithPipeline0(pipeline);
        } finally {
            Stats.beginNanos(System.nanoTime() - t0);
        }
    }

    private static void flushWithPipeline0(Object pipeline) {
        long a = 0L;
        long b = 0L;
        if (pipeline != null) {
            try {
                Class<?> c = pipeline.getClass();
                java.lang.reflect.Field f1 = c.getDeclaredField("withDepthPipeline");
                java.lang.reflect.Field f2 = c.getDeclaredField("withoutDepthPipeline");
                f1.setAccessible(true);
                f2.setAccessible(true);
                a = f1.getLong(pipeline);
                b = f2.getLong(pipeline);
            } catch (Throwable ignored) {
            }
        }
        flushBeforeDraw(a, b);
    }

    private static void flushBeforeDraw(long pipelineA, long pipelineB) {
        Pending p = PENDING.get();
        if (p == null || p.begun) {
            return;
        }
        try {
            Long rpA = PIPELINE_TO_RP.get(pipelineA);
            Long rp = rpA;
            // 命中 withDepthPipeline 说明这条管线声明了深度附件；命中 withoutDepthPipeline
            // 说明它根本没建深度，此时给深度附件做 CLEAR 就是纯浪费带宽（Mali 上很明显）。
            p.depthUnused = pipelineA != 0L && rpA == null;
            if (rp == null) {
                rp = PIPELINE_TO_RP.get(pipelineB);
            }
            if (rp == null && !RP_FORMATS.isEmpty()) {
                rp = RP_FORMATS.keySet().iterator().next();
            }
            if (rp == null) {
                CompatConfig.log("找不到可用 renderPass，跳过 begin");
                return;
            }
            int[] formats = RP_FORMATS.get(rp);
            if (formats == null) {
                formats = new int[] { 37, 126 };
            }
            long variant;
            long framebuffer;
            if (sameAsLast(p, rp)) {
                variant = lastVariant;
                framebuffer = lastFramebuffer;
            } else {
                variant = variantRenderPass(rp, formats, p);
                framebuffer = framebuffer(variant, p);
                rememberLast(p, rp, variant, framebuffer);
            }
            if (framebuffer == 0L) {
                CompatConfig.log("framebuffer 创建失败");
                return;
            }
            emitBegin(p, variant, framebuffer);
            p.begun = true;
        } catch (Throwable t) {
            CompatConfig.log("beginRenderPass 执行失敗: " + t);
        }
    }

    public static void end(VkCommandBuffer cmd) {
        Pending p = PENDING.get();
        try {
            if (p != null && p.begun) {
                VK10.vkCmdEndRenderPass(cmd);
            }
        } catch (Throwable t) {
            CompatConfig.log("endRenderPass 失敗: " + t);
        } finally {
            PENDING.remove();
        }
    }

    private static void emitBegin(Pending p, long renderPass, long framebuffer) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int colorCount = p.colorViews.length;
            boolean hasDepth = p.depthView != 0L;
            VkClearValue.Buffer clears = VkClearValue.calloc(colorCount + (hasDepth ? 1 : 0), stack);
            for (int i = 0; i < colorCount; i++) {
                float[] v = p.colorClearValues[i];
                if (v != null) {
                    clears.get(i).color().float32(0, v[0]).float32(1, v[1]).float32(2, v[2]).float32(3, v[3]);
                }
            }
            if (hasDepth && p.depthClearValue != null) {
                clears.get(colorCount).depthStencil().depth(p.depthClearValue[0]);
            }
            VkRect2D area = VkRect2D.calloc(stack);
            area.offset(VkOffset2D.calloc(stack).set(0, 0));
            area.extent().width(p.width).height(p.height);
            VkRenderPassBeginInfo begin = VkRenderPassBeginInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO)
                    .renderPass(renderPass)
                    .framebuffer(framebuffer)
                    .renderArea(area);
            if (clears.remaining() > 0) {
                begin.pClearValues(clears);
            }
            Stats.rpBegin();
        VK10.vkCmdBeginRenderPass(p.cmd, begin, VK10.VK_SUBPASS_CONTENTS_INLINE);
        } catch (Throwable t) {
            CompatConfig.log("emitBegin 失败: " + t);
        }
    }

    private static boolean sameAsLast(Pending p, long rp) {
        if (lastVariant == 0L || lastFramebuffer == 0L) {
            return false;
        }
        if (lastBaseRp != rp || lastDepthUnused != p.depthUnused || lastDepthView != p.depthView || lastWidth != p.width || lastHeight != p.height
                || lastDepthStore != p.depthStore) {
            return false;
        }
        if (lastColorViews == null || lastColorViews.length != p.colorViews.length) {
            return false;
        }
        for (int i = 0; i < lastColorViews.length; i++) {
            if (lastColorViews[i] != p.colorViews[i]
                    || lastColorLayouts[i] != p.colorLayouts[i]
                    || lastColorClear[i] != p.colorClear[i]
                    || lastColorStore[i] != p.colorStore[i]) {
                return false;
            }
        }
        return true;
    }

    private static void rememberLast(Pending p, long rp, long variant, long framebuffer) {
        lastBaseRp = rp;
        lastColorViews = p.colorViews.clone();
        lastColorLayouts = p.colorLayouts.clone();
        lastColorClear = p.colorClear.clone();
        lastColorStore = p.colorStore.clone();
        lastDepthView = p.depthView;
        lastDepthUnused = p.depthUnused;
        lastDepthStore = p.depthStore;
        lastWidth = p.width;
        lastHeight = p.height;
        lastVariant = variant;
        lastFramebuffer = framebuffer;
        if (logCount++ < 6) {
            CompatConfig.log("beginRenderPass(变体): rp=0x" + Long.toHexString(variant)
                    + " fb=0x" + Long.toHexString(framebuffer)
                    + " " + p.width + "x" + p.height + " colors=" + p.colorViews.length
                    + " depth=" + (p.depthView != 0L));
        }
    }

    private static long variantRenderPass(long baseRp, int[] formats, Pending p) {
        int colorCount = p.colorViews.length;
        int[] colors = new int[colorCount];
        for (int i = 0; i < colorCount; i++) {
            int fallback = i < formats.length ? formats[i] : formats[0];
            colors[i] = ImageViewRegistry.format(p.colorViews[i], fallback);
        }
        // 深度附件：只要这次 begin 带了深度视图就必须建，否则 framebuffer 的附件数会多于 render pass
        int depthFormat = 0;
        if (p.depthView != 0L) {
            int fallbackDepth = formats.length > colorCount ? formats[colorCount] : 126;
            depthFormat = ImageViewRegistry.format(p.depthView, fallbackDepth);
        }
        StringBuilder sb = new StringBuilder("v").append(baseRp);
        for (int l : p.colorLayouts) {
            sb.append(',').append(l);
        }
        for (boolean c : p.colorClear) {
            sb.append(c ? 'C' : 'L');
        }
        sb.append(p.depthView != 0L ? (p.depthUnused ? 'U' : (p.depthClear ? 'C' : 'L')) : '-');
        for (int s : p.colorStore) {
            sb.append(s == VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE ? 'D' : 'S');
        }
        sb.append(p.depthStore == VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE ? 'D' : 'S');
        for (int c : colors) {
            sb.append(':').append(c);
        }
        sb.append(":d").append(depthFormat);
        String key = sb.toString();
        Long cached = VARIANT_RPS.get(key);
        if (cached != null) {
            return cached;
        }
        long rp = buildRenderPass(colors, p.colorLayouts, p.colorClear, p.colorStore, p.depthUnused, depthFormat,
                p.depthLayout, p.depthClear, p.depthStore);
        if (rp != 0L) {
            VARIANT_RPS.put(key, rp);
        }
        return rp;
    }

    private static long buildRenderPass(int[] colors, int[] layouts, boolean[] clear, int[] store,
                                                 boolean depthUnused,
                                        int depthFormat, int depthLayout, boolean depthClear, int depthStore) {
        org.lwjgl.vulkan.VkDevice device = DynamicRenderingEmu.device();
        if (device == null) {
            return 0L;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            boolean hasDepth = depthFormat != 0;
            var attachments = org.lwjgl.vulkan.VkAttachmentDescription.calloc(colors.length + (hasDepth ? 1 : 0), stack);
            for (int i = 0; i < colors.length; i++) {
                attachments.get(i)
                        .format(colors[i])
                        .samples(VK10.VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(clear[i] ? VK10.VK_ATTACHMENT_LOAD_OP_CLEAR : VK10.VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(store[i] == VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE
                                ? VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE
                                : VK10.VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(VK10.VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                        .stencilStoreOp(VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE)
                        .initialLayout(layouts[i])
                        .finalLayout(layouts[i]);
            }
            if (hasDepth) {
                attachments.get(colors.length)
                        .format(depthFormat)
                        .samples(VK10.VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(depthUnused
                                ? VK10.VK_ATTACHMENT_LOAD_OP_DONT_CARE
                                : (depthClear ? VK10.VK_ATTACHMENT_LOAD_OP_CLEAR : VK10.VK_ATTACHMENT_LOAD_OP_LOAD))
                        .storeOp(depthUnused || depthStore == VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE
                                ? VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE
                                : VK10.VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(VK10.VK_ATTACHMENT_LOAD_OP_LOAD)
                        .stencilStoreOp(VK10.VK_ATTACHMENT_STORE_OP_STORE)
                        .initialLayout(depthLayout)
                        .finalLayout(depthLayout);
            }
            var colorRefs = org.lwjgl.vulkan.VkAttachmentReference.calloc(Math.max(colors.length, 1), stack);
            for (int i = 0; i < colors.length; i++) {
                colorRefs.get(i).attachment(i).layout(layouts[i]);
            }
            var depthRef = org.lwjgl.vulkan.VkAttachmentReference.calloc(1, stack);
            depthRef.get(0).attachment(hasDepth ? colors.length : VK10.VK_ATTACHMENT_UNUSED).layout(depthLayout);
            var subpass = org.lwjgl.vulkan.VkSubpassDescription.calloc(1, stack);
            subpass.get(0)
                    .pipelineBindPoint(VK10.VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(colors.length)
                    .pColorAttachments(colors.length > 0 ? colorRefs : null)
                    .pDepthStencilAttachment(depthRef.get(0));
            var info = org.lwjgl.vulkan.VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass);
            LongBuffer handle = stack.callocLong(1);
            int result = VK10.vkCreateRenderPass(device, info, null, handle);
            if (result != VK10.VK_SUCCESS) {
                CompatConfig.log("变体 RenderPass 创建失败: " + result);
                return 0L;
            }
            return handle.get(0);
        }
    }

    private static long framebuffer(long renderPass, Pending p) {
        org.lwjgl.vulkan.VkDevice device = DynamicRenderingEmu.device();
        if (device == null) {
            return 0L;
        }
        StringBuilder sb = new StringBuilder().append(renderPass);
        for (long v : p.colorViews) {
            sb.append(',').append(v);
        }
        sb.append('d').append(p.depthView).append('x').append(p.width).append('x').append(p.height)
                .append('l').append(p.layers);
        String key = sb.toString();
        long[] cached = FRAMEBUFFERS.get(key);
        if (cached != null) {
            return cached[0];
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            List<Long> views = new ArrayList<>();
            for (long v : p.colorViews) {
                views.add(v);
            }
            if (p.depthView != 0L) {
                views.add(p.depthView);
            }
            LongBuffer attachments = stack.callocLong(views.size());
            for (int i = 0; i < views.size(); i++) {
                attachments.put(i, views.get(i));
            }
            var info = VkFramebufferCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO)
                    .renderPass(renderPass)
                    .pAttachments(attachments)
                    .width(p.width)
                    .height(p.height)
                    .layers(p.layers);
            LongBuffer handle = stack.callocLong(1);
            int result = VK10.vkCreateFramebuffer(device, info, null, handle);
            if (result != VK10.VK_SUCCESS) {
                CompatConfig.log("vkCreateFramebuffer 失败: " + result);
                return 0L;
            }
            FRAMEBUFFERS.put(key, new long[] { handle.get(0) });
            return handle.get(0);
        }
    }
}