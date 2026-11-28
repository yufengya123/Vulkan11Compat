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

    // 全部换掉 HashMap<盒装键> 与 String 键：热路径每个 begin 都会查这四张表，
    // 以前每次查都要造 Long 对象或拼一个 StringBuilder + String，238 次/帧的
    // 短命垃圾是帧率波动（young GC）的主要来源之一。
    private static final LongLongMap PIPELINE_TO_RP = new LongLongMap(65536);
    private static final LongKeyMap<int[]> RP_FORMATS = new LongKeyMap<>();
    private static final LongKeyMap<Fb> FRAMEBUFFERS = new LongKeyMap<>();
    private static final int[] FALLBACK_FORMATS = new int[] { 37, 126 };
    /** 最近一次登记的 renderPass，用作 PIPELINE_TO_RP 未命中时的兑底 */
    private static long fallbackRp = 0L;

    /**
     * framebuffer 缓存条目。
     *
     * 必须记下创建时每个 view 的“存活戳”：GuiItemAtlas 之类的路径每帧都建临时
     * VkImageView 用完即销，驱动会把句柄数值回收复用。若只看句柄拼接的 key，
     * 就会命中一个指向已销毁 view 的 framebuffer，接着 vkCmdClearAttachments
     * 直接把 Mali 驱动送进 SIGSEGV（2026-11-28 实测）。
     */
    private static final class Fb {
        final long handle;
        final long[] views;
        final long[] stamps;

        Fb(long handle, long[] views, long[] stamps) {
            this.handle = handle;
            this.views = views;
            this.stamps = stamps;
        }

        boolean alive() {
            if (handle == 0L) {
                return false;
            }
            for (int i = 0; i < views.length; i++) {
                if (ImageViewRegistry.stamp(views[i]) != stamps[i]) {
                    return false;
                }
            }
            return true;
        }
    }
    private static final LongLongMap VARIANT_RPS = new LongLongMap(4096);
    private static int reopenCount;
    /** 清屏诊断日志条数上限，避免刷屏 */
    private static int clearDiag;

    /**
     * 清屏钩子是否已生效（由 VulkanCommandEncoderClearMixin 的静态块置 true）。
     *
     * true  → render pass 回到懒开：只有真的要清屏时才提前开，峰值帧率回到 1.0.2 水平；
     * false → 钩子没挂上（注入被静默跳过），退回 1.0.3 的「每层提前开」保守行为，
     *         慢一点但不会因为清屏落在 pass 外而 SIGSEGV。
     */
    private static volatile boolean clearHook;
    /**
     * 第一次真正被清屏钩子调用过之后才置 true。
     *
     * 1.0.5 的教训：静态块只能证明 mixin 类被合并了，证明不了 @Inject 的处理器
     * 真的插进去了（require = 0 会静默跳过），也证明不了补开 pass 真的成功。
     * 结果快模式被打开、清屏却发生在 pass 外，于是又崩一次。
     * 现在：钩子被调用（无论当时是否已开 pass）才算验证通过，才取消 record 处的保底。
     */
    private static volatile boolean fastMode;

    /**
     * 清屏钩子的真实状态：0 = 未检查，1 = 已注入可用，2 = 不可用。
     *
     * 1.0.6 的教训：用“等一次清屏来证明钩子可用”是死锁 —— 世界渲染里根本不会
     * 调用 clearColorAndDepthTextures（只有开背包这类 GUI 图集才会），于是整个
     * 正常游玩期间都停在保守模式，帧数自然不如 1.0.5。
     * 现在改为反射自证：Mixin 会把 @Inject 的处理器方法连同原名字一起复制进目标类，
     * 所以只要能在 VulkanCommandEncoder 上找到 vk11compat$ 开头的方法，就说明注入
     * 真的生效了 —— 这个检查在第一次 record 时做一次，开销是一次方法表扫描。
     */
    private static volatile int hookState;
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
    private static Fb lastFbEntry = null;
    private static Fb lastResolvedFb = null;
    private static int logCount = 0;
    private static int fbRebuildCount = 0;
    private static int eagerCount = 0;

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
        /** true 表示这个 pass 是提前开好的，遇到管线要校验兼容性 */
        boolean eager;
        /** 当前已开 pass 的变体句柄，用于判断管线到来时能否直接复用 */
        long variant;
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
        if (renderPass != 0L) {
            RP_FORMATS.put(renderPass, formats);
            fallbackRp = renderPass;
        }
    }
    private static void unusedPlaceholder(long renderPass, int[] colors, int depth) {
        if (renderPass != 0L) {
            RP_FORMATS.put(renderPass, colors);
            fallbackRp = renderPass;
        }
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
            ensureHookChecked();
            if (hookState != 1) {
                // 钩子不可用时维持 1.0.3 的每层提前开（稳但慢）
                tryEager(p);
            }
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
        if (p == null) {
            return;
        }
        boolean rebegin = p.begun;
        if (rebegin && !p.eager) {
            return;
        }
        try {
            long rpA = PIPELINE_TO_RP.get(pipelineA, 0L);
            long rp = rpA;
            // 命中 withDepthPipeline 说明这条管线声明了深度附件；命中 withoutDepthPipeline
            // 说明它根本没建深度，此时给深度附件做 CLEAR 就是纯浪费带宽（Mali 上很明显）。
            p.depthUnused = pipelineA != 0L && rpA == 0L;
            if (rp == 0L) {
                rp = PIPELINE_TO_RP.get(pipelineB, 0L);
            }
            if (rp == 0L) {
                rp = fallbackRp;
            }
            if (rp == 0L) {
                CompatConfig.log("找不到可用 renderPass，跳过 begin");
                return;
            }
            int[] formats = RP_FORMATS.get(rp);
            if (formats == null) {
                formats = FALLBACK_FORMATS;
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
            if (rebegin) {
                if (p.variant == variant) {
                    return;
                }
                if (++reopenCount % 500 == 0) {
                    CompatConfig.log("render pass 重开累计: " + reopenCount);
                }
                endEager(p);
            }
            emitBegin(p, variant, framebuffer);
            p.variant = variant;
            p.eager = false;
            p.begun = true;
        } catch (Throwable t) {
            CompatConfig.log("beginRenderPass 执行失敗: " + t);
        }
    }

    private static void ensureHookChecked() {
        if (hookState != 0) {
            return;
        }
        boolean found = false;
        String hit = null;
        try {
            Class<?> target = Class.forName("com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder");
            for (java.lang.reflect.Method m : target.getDeclaredMethods()) {
                // 必须用 contains：Mixin 会把处理器改名成
                // handler$<id>$vk11compat$beforeClearClearAttachments，
                // 1.0.7 用 startsWith 判定，把「注入成功」误判成「未注入」。
                if (m.getName().contains("vk11compat$")) {
                    found = true;
                    hit = m.getName();
                    break;
                }
            }
        } catch (Throwable t) {
            CompatConfig.log("清屏钩子校验异常，保持每层提前开: " + t);
            hookState = 2;
            return;
        }
        hookState = found ? 1 : 2;
        CompatConfig.log(found
                ? "清屏钩子已确认注入(反射校验) " + hit + "，启用懒开快模式"
                : "清屏钩子未注入，保持每层提前开(保守模式)");
    }

    public static void markClearHook() {
        if (!clearHook) {
            clearHook = true;
            CompatConfig.log("清屏钩子已生效：render pass 回到懒开模式");
        }
    }

    /**
     * 由 VulkanCommandEncoderClearMixin 在 clearColorAndDepthTextures 入口调用：
     * 当前范围还没开 pass，但马上要发 vkCmdClearAttachments，必须先把 pass 开起来。
     *
     * 幂等：已经在 pass 内（或没有待处理的范围）就直接返回。
     */
    /**
     * 清屏前的安全检查。
     *
     * 返回 true  = 现在确实有打开的 render pass，清屏合法；
     * 返回 false = 无法保证，调用方（mixin）会取消这次清屏。
     *
     * 宁可少清一块 GUI，也不让 Mali 驱动 vkCmdClearAttachments 段错误。
     */
    public static boolean onClearNeeded() {
        Pending p = PENDING.get();
        if (p == null) {
            // 没有任何待处理范围：说明这次清屏完全在我们的 begin 之外发生
            if (clearDiag++ < 6) {
                CompatConfig.log("清屏时没有待处理范围(Pending 为空)，跳过清屏以避免段错误");
            }
            return false;
        }
        if (p.begun) {
            // 已经在 pass 内，直接放行
            if (!fastMode) {
                fastMode = true;
            }
            return true;
        }
        if (p.colorViews.length == 0) {
            if (clearDiag++ < 6) {
                CompatConfig.log("清屏时范围没有颜色附件，跳过清屏以避免段错误");
            }
            return false;
        }
        if (!tryEager(p)) {
            if (clearDiag++ < 6) {
                CompatConfig.log("清屏补开 pass 失败，跳过清屏以避免段错误");
            }
            return false;
        }
        if (!fastMode) {
            fastMode = true;
        }
        return true;
    }

    /**
     * 在 vkCmdBeginRendering 记录的同时就把 render pass 开起来。
     *
     * 原版动态渲染里，begin 立即生效，所以紧接着的 vkCmdClearAttachments 合法；
     * 我们若把 begin 推迟到 setPipeline，开背包时“先清屏再画物品”的路径
     * 就会在无 pass 状态下清附件，Mali 驱动直接 SIGSEGV。
     * 这里用 ImageViewRegistry 里的真实格式提前建 pass，清屏落在 pass 内部；
     * 之后管线来了再比对变体，一致就复用，不一致就收尾重开。
     */
    private static boolean tryEager(Pending p) {
        if (p == null || p.begun || p.colorViews.length == 0) {
            return false;
        }
        try {
            int colorCount = p.colorViews.length;
            // 格式优先取 ImageViewRegistry 的真实值；未登记的视图退回「最近登记的
            // render pass」的格式，而不是硬编码 37/126。
            // 1.0.5 的补开之所以一次都没成功：这里要求所有视图都必须已登记，
            // 只要有一个 view 没登记就静默放弃，清屏又落回 pass 外。
            int[] guess = RP_FORMATS.get(fallbackRp);
            long rp = variantRenderPass(1L, guess, p);
            if (rp == 0L) {
                CompatConfig.log("补开 render pass 失败: vkCreateRenderPass 返回 0");
                return false;
            }
            long fb = framebuffer(rp, p);
            if (fb == 0L) {
                CompatConfig.log("补开 render pass 失败: framebuffer 创建返回 0");
                return false;
            }
            emitBegin(p, rp, fb);
            p.variant = rp;
            p.eager = true;
            p.begun = true;
            if (eagerCount++ < 8) {
                CompatConfig.log("提前开 renderPass: " + p.width + "x" + p.height
                        + " colors=" + colorCount + " depth=" + (p.depthView != 0L)
                        + " 已知格式=" + knownCount(p) + "/" + colorCount);
            }
            return true;
        } catch (Throwable t) {
            CompatConfig.log("提前开 renderPass 异常: " + t);
            return false;
        }
    }

    private static int knownCount(Pending p) {
        int n = 0;
        for (long v : p.colorViews) {
            if (ImageViewRegistry.known(v)) {
                n++;
            }
        }
        return n;
    }

    private static void endEager(Pending p) {
        try {
            if (p.cmd != null) {
                VK10.vkCmdEndRenderPass(p.cmd);
            }
        } catch (Throwable t) {
            CompatConfig.log("endEager 失败: " + t);
        }
        p.begun = false;
        p.eager = false;
    }

    /**
     * 在 vkCmdClearAttachments 之前调用：没有活动 render pass 时临时补开一个。
     * 附件格式从 ImageViewRegistry 取真实值，因此不需要等管线就能建出正确的变体。
     */
    public static void onClearAttachments(VkCommandBuffer cmd) {
        Pending p = PENDING.get();
        if (p == null || p.begun) {
            return;
        }
        try {
            if (p.cmd == null) {
                p.cmd = cmd;
            }
            int colorCount = p.colorViews.length;
            int[] formats = new int[colorCount + 1];
            for (int i = 0; i < colorCount; i++) {
                formats[i] = ImageViewRegistry.format(p.colorViews[i], 37);
            }
            formats[colorCount] = ImageViewRegistry.format(p.depthView, 126);
            long rp = variantRenderPass(1L, formats, p);
            if (rp == 0L) {
                return;
            }
            long fb = framebuffer(rp, p);
            if (fb == 0L) {
                return;
            }
            emitBegin(p, rp, fb);
            p.begun = true;
            p.eager = true;
            if (eagerCount++ < 6) {
                CompatConfig.log("清屏前补开 renderPass: " + p.width + "x" + p.height
                        + " colors=" + colorCount + " depth=" + (p.depthView != 0L));
            }
        } catch (Throwable t) {
            CompatConfig.log("清屏前补开 renderPass 失败: " + t);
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
        if (lastFbEntry == null || !lastFbEntry.alive()) {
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
        lastFbEntry = lastResolvedFb;
        if (logCount++ < 6) {
            CompatConfig.log("beginRenderPass(变体): rp=0x" + Long.toHexString(variant)
                    + " fb=0x" + Long.toHexString(framebuffer)
                    + " " + p.width + "x" + p.height + " colors=" + p.colorViews.length
                    + " depth=" + (p.depthView != 0L));
        }
    }

    /** 64 位混淆：把签名的一步混合做成高雪崩的函数，减少碰撞风险 */
    private static long mix(long h, long v) {
        h = (h ^ v) * 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return h;
    }

    private static long variantRenderPass(long baseRp, int[] formats, Pending p) {
        int colorCount = p.colorViews.length;
        int fallbackDefault = formats != null && formats.length > 0 ? formats[0] : 37;
        int fallbackDepth = formats != null && formats.length > colorCount ? formats[colorCount] : 126;
        // 深度附件：只要这次 begin 带了深度视图就必须建，否则 framebuffer 的附件数会多于 render pass
        int depthFormat = 0;
        if (p.depthView != 0L) {
            depthFormat = ImageViewRegistry.format(p.depthView, fallbackDepth);
        }
        // 零分配签名：以前这里每帧每层都造一个 StringBuilder + String + 两个 int[]，
        // 238 次/帧的短命对象是帧率波动的主要来源。现在全部压成一个 long。
        long sig = 0x9E3779B97F4A7C15L;
        sig = mix(sig, baseRp);
        for (int i = 0; i < colorCount; i++) {
            int fallback = formats != null && i < formats.length ? formats[i] : fallbackDefault;
            sig = mix(sig, ImageViewRegistry.format(p.colorViews[i], fallback));
        }
        sig = mix(sig, depthFormat);
        for (int l : p.colorLayouts) {
            sig = mix(sig, l);
        }
        sig = mix(sig, p.depthLayout);
        for (int i = 0; i < colorCount; i++) {
            sig = mix(sig, p.colorClear[i] ? 2 : 1);
            sig = mix(sig, p.colorStore[i] == VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE ? 2 : 1);
        }
        sig = mix(sig, p.depthView == 0L ? 0 : (p.depthUnused ? 3 : (p.depthClear ? 2 : 1)));
        sig = mix(sig, p.depthStore == VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE ? 2 : 1);
        long cached = VARIANT_RPS.get(sig, 0L);
        if (cached != 0L) {
            return cached;
        }
        int[] colors = new int[colorCount];
        for (int i = 0; i < colorCount; i++) {
            int fallback = formats != null && i < formats.length ? formats[i] : fallbackDefault;
            colors[i] = ImageViewRegistry.format(p.colorViews[i], fallback);
        }
        long rp = buildRenderPass(colors, p.colorLayouts, p.colorClear, p.colorStore, p.depthUnused, depthFormat,
                p.depthLayout, p.depthClear, p.depthStore);
        if (rp != 0L) {
            VARIANT_RPS.put(sig, rp);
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
        long key = 0x9E3779B97F4A7C15L;
        key = mix(key, renderPass);
        for (long v : p.colorViews) {
            key = mix(key, v);
        }
        key = mix(key, p.depthView);
        key = mix(key, p.width);
        key = mix(key, p.height);
        key = mix(key, p.layers);
        lastResolvedFb = null;
        Fb cached = FRAMEBUFFERS.get(key);
        if (cached != null) {
            if (cached.alive()) {
                lastResolvedFb = cached;
                return cached.handle;
            }
            // 命中了一个引用了已销毁 view 的 framebuffer，销毁重建
            FRAMEBUFFERS.remove(key);
            if (fbRebuildCount++ < 8) {
                CompatConfig.log("framebuffer 缓存失效重建（view 句柄已被回收复用）");
            }
        }
        for (long v : p.colorViews) {
            if (v == 0L) {
                CompatConfig.log("颜色附件 view 为空，跳过 framebuffer 创建");
                return 0L;
            }
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int count = p.colorViews.length + (p.depthView != 0L ? 1 : 0);
            long[] viewArr = new long[count];
            for (int i = 0; i < p.colorViews.length; i++) {
                viewArr[i] = p.colorViews[i];
            }
            if (p.depthView != 0L) {
                viewArr[count - 1] = p.depthView;
            }
            LongBuffer attachments = stack.callocLong(count);
            for (int i = 0; i < count; i++) {
                attachments.put(i, viewArr[i]);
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
            long[] stampArr = new long[count];
            for (int i = 0; i < count; i++) {
                stampArr[i] = ImageViewRegistry.stamp(viewArr[i]);
            }
            Fb entry = new Fb(handle.get(0), viewArr, stampArr);
            FRAMEBUFFERS.put(key, entry);
            lastResolvedFb = entry;
            return handle.get(0);
        }
    }
}