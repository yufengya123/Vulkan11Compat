package net.vulkanmod.compat263;

/**
 * 极简 long 键 → 对象 的开放寻址哈希表。
 *
 * 存在的理由：热路径（每个 draw 至少一次 pushDescriptor）用 HashMap&lt;Long,V&gt; 会为每次
 * get/put 产生临时 Long 对象；26.3 在弱机上 alloc rate 已经几百 MB/s，这些垃圾会被
 * 直接计入帧时间（GC + 分配器压力）。这里全部用原始 long，零装箱。
 *
 * 约定：key 不能为 0（Vulkan 句柄/布局句柄都不为 0），0 被用作空槽标记。
 */
public final class LongKeyMap<V> {

    private long[] keys = new long[64];
    private Object[] vals = new Object[64];
    private int size = 0;

    private static int index(long key, int mask) {
        long h = key * 0x9E3779B97F4A7C15L;
        return (int) ((h ^ (h >>> 32)) & mask);
    }

    @SuppressWarnings("unchecked")
    public synchronized V get(long key) {
        int mask = keys.length - 1;
        int i = index(key, mask);
        while (true) {
            long k = keys[i];
            if (k == 0L) {
                return null;
            }
            if (k == key) {
                return (V) vals[i];
            }
            i = (i + 1) & mask;
        }
    }

    public synchronized V put(long key, V value) {
        int mask = keys.length - 1;
        int i = index(key, mask);
        while (true) {
            long k = keys[i];
            if (k == 0L) {
                keys[i] = key;
                vals[i] = value;
                if (++size * 3 > keys.length * 2) {
                    grow();
                }
                return null;
            }
            if (k == key) {
                @SuppressWarnings("unchecked")
                V old = (V) vals[i];
                vals[i] = value;
                return old;
            }
            i = (i + 1) & mask;
        }
    }

    @SuppressWarnings("unchecked")
    public synchronized V remove(long key) {
        int mask = keys.length - 1;
        int i = index(key, mask);
        while (true) {
            long k = keys[i];
            if (k == 0L) {
                return null;
            }
            if (k == key) {
                V old = (V) vals[i];
                // 向后搬运，维持线性探测链不中断
                int j = i;
                while (true) {
                    int next = (j + 1) & mask;
                    if (keys[next] == 0L) {
                        keys[j] = 0L;
                        vals[j] = null;
                        break;
                    }
                    keys[j] = keys[next];
                    vals[j] = vals[next];
                    j = next;
                }
                size--;
                return old;
            }
            i = (i + 1) & mask;
        }
    }

    public synchronized int size() {
        return size;
    }

    private void grow() {
        long[] oldKeys = keys;
        Object[] oldVals = vals;
        keys = new long[oldKeys.length << 1];
        vals = new Object[oldVals.length << 1];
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
