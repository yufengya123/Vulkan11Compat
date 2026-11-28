package net.vulkanmod.compat263;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 记录 imageView → 实际 VkFormat，供 render pass 变体使用 */
public final class ImageViewRegistry {

    private static final Map<Long, Integer> FORMATS = new ConcurrentHashMap<>();

    private ImageViewRegistry() {
    }

    public static void put(long view, int format) {
        if (view != 0L) {
            FORMATS.put(view, format);
        }
    }

    public static void remove(long view) {
        FORMATS.remove(view);
    }

    public static int format(long view, int fallback) {
        Integer f = FORMATS.get(view);
        return f == null ? fallback : f;
    }

    public static boolean known(long view) {
        return FORMATS.containsKey(view);
    }
}