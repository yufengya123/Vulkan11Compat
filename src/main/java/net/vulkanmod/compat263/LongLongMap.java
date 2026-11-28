package net.vulkanmod.compat263;

/**
 * long → long 的开放寻址表，专供描述符集缓存（内容哈希 → VkDescriptorSet）。
 * 原因同 {@link LongKeyMap}：HashMap&lt;Long,Long&gt; 每次 get/put 会造两个 Long 对象。
 * key 为 0 视为空槽（哈希为 0 的极端情况会放弃缓存，不影响正确性）。
 */
public final class LongLongMap {

    private long[] keys = new long[512];
    private long[] vals = new long[512];
    private int size = 0;
    private final int maxSize;

    public LongLongMap(int maxSize) {
        this.maxSize = maxSize;
    }

    private static int index(long key, int mask) {
        long h = key * 0x9E3779B97F4A7C15L;
        return (int) ((h ^ (h >>> 33)) & mask);
    }

    public synchronized long get(long key, long def) {
        if (key == 0L) {
            return def;
        }
        int mask = keys.length - 1;
        int i = index(key, mask);
        while (true) {
            long k = keys[i];
            if (k == 0L) {
                return def;
            }
            if (k == key) {
                return vals[i];
            }
            i = (i + 1) & mask;
        }
    }

    public synchronized void put(long key, long value) {
        if (key == 0L) {
            return;
        }
        int mask = keys.length - 1;
        int i = index(key, mask);
        while (true) {
            long k = keys[i];
            if (k == 0L) {
                if (size >= maxSize) {
                    // 满了就不再增长，宁可少缓存一些（命中率下降但不会无限吃内存）
                    return;
                }
                keys[i] = key;
                vals[i] = value;
                if (++size * 3 > keys.length * 2) {
                    grow();
                }
                return;
            }
            if (k == key) {
                vals[i] = value;
                return;
            }
            i = (i + 1) & mask;
        }
    }

    public synchronized int size() {
        return size;
    }

    private void grow() {
        long[] oldKeys = keys;
        long[] oldVals = vals;
        keys = new long[oldKeys.length << 1];
        vals = new long[oldVals.length << 1];
        size = 0;
        int mask = keys.length - 1;
        for (int i = 0; i < oldKeys.length; i++) {
            long k = oldKeys[i];
            if (k == 0L) {
                continue;
            }
            int j = index(k, mask);
            while (keys[j] != 0L) {
                j = (j + 1) & mask;
            }
            keys[j] = k;
            vals[j] = oldVals[i];
            size++;
        }
    }
}