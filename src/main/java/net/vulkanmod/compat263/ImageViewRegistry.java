package net.vulkanmod.compat263;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 记录 imageView → 实际 VkFormat，供 render pass 变体使用 */
public final class ImageViewRegistry {

    /** 每个 view 记录格式与“存活戳”：put/remove 时全局序号自增，句柄被驱动回收复用时戳必然变化 */
    // ConcurrentHashMap<Long,Rec> 每取一次都要分配 Long 对象：热路径 (每个 begin × 每个附件)
    // 238×2 次/帧，全部变成短命垃圾。换成零装箱的 LongKeyMap 后这块分配归零。
    private static final LongKeyMap<Rec> FORMATS = new LongKeyMap<>();
    private static final java.util.concurrent.atomic.AtomicLong GEN =
            new java.util.concurrent.atomic.AtomicLong(1L);

    private static final class Rec {
        final int format;
        final long stamp;

        Rec(int format, long stamp) {
            this.format = format;
            this.stamp = stamp;
        }
    }

    private ImageViewRegistry() {
    }

    public static void put(long view, int format) {
        if (view != 0L) {
            FORMATS.put(view, new Rec(format, GEN.incrementAndGet()));
        }
    }

    public static void remove(long view) {
        if (view != 0L) {
            FORMATS.remove(view);
            GEN.incrementAndGet();
        }
    }

    public static int format(long view, int fallback) {
        if (view == 0L) {
            return fallback;
        }
        Rec r = FORMATS.get(view);
        return r == null ? fallback : r.format;
    }

    public static boolean known(long view) {
        return view != 0L && FORMATS.get(view) != null;
    }

    /**
     * view 的存活戳。未登记的 view（驱动内部创建、交换链等）永远返回 -1，
     * 这样调用方的校验对它们恒成立，不会被误判为失效。
     */
    public static long stamp(long view) {
        if (view == 0L) {
            return -1L;
        }
        Rec r = FORMATS.get(view);
        return r == null ? -1L : r.stamp;
    }
}