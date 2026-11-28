package net.vulkanmod.compat263;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 vkCmdPushDescriptorSetKHR 降级成「从描述符池分配一个临时集合 + vkUpdateDescriptorSets +
 * vkCmdBindDescriptorSets」。
 *
 * 关键点：池必须按「布局实际需要」配比。26.3 的集合里有数组型 binding，
 * 统一配比会导致 vkAllocateDescriptorSets 永远返回 OUT_OF_POOL_MEMORY。
 * 所以这里为每个 layout 单独建池（maxSets 按需求大小自适应），
 * 池用尽后换新池，旧池在「后续提交完成」后 vkResetDescriptorPool 复用。
 */
public final class PushDescriptorEmu {

    private static final LongKeyMap<long[]> CURRENT = new LongKeyMap<>();       // layout -> {pool, used, maxSets}
    private static final LongKeyMap<ArrayDeque<Long>> FREE = new LongKeyMap<>(); // layout -> 空闲池
    private static final List<long[]> LIVE = new ArrayList<>();             // {pool, retireSubmit}

    private static int submitCount = 0;
    private static int failLogged = 0;
    private static int poolLogged = 0;
    private static int okLogged = 0;

    // 连续相同描述符复用：完全相同的 (layout,set,writes) 直接绑定上次的集合，跳过一次分配 + 一次更新
    private static long lastLayout = 0L;
    private static int lastSetIndex = -1;
    private static long lastSetHandle = 0L;
    private static long lastHash = 0L;
    private static int reuseHits = 0;
    private static int reuseMisses = 0;
    // 全局描述符组合缓存：相同 (layout,set,writes) 内容哈希 → 已分配的集合，之后直接绑定
    private static final LongLongMap SET_CACHE = new LongLongMap(65536);
    private static int cacheHits = 0;

    private PushDescriptorEmu() {
    }

    /** 由 QueueSubmitCompat 在每次队列提交后调用 */
    public static void onSubmit() {
        submitCount++;
        Stats.onSubmit();
        // 注意：这里刻意不 reset 描述符池。
        // 「已提交」不等于「已执行完成」，reset 可能改写 GPU 仍在读的集合，
        // Mali 上表现为下一次 vkCmdBeginRenderPass 里随机段错误。宁可先泄漏内存。
    }

    public static void push(VkCommandBuffer commandBuffer, int pipelineBindPoint, long layout, int set,
                            VkWriteDescriptorSet.Buffer writes) {
        long t0 = System.nanoTime();
        try {
            push0(commandBuffer, pipelineBindPoint, layout, set, writes);
        } finally {
            Stats.pushNanos(System.nanoTime() - t0);
        }
    }

    private static void push0(VkCommandBuffer commandBuffer, int pipelineBindPoint, long layout, int set,
                            VkWriteDescriptorSet.Buffer writes) {
        try {
            VkDevice device = DynamicRenderingEmu.device();
            if (device == null) {
                return;
            }
            long pipelineLayout = layout;
            long setLayout = DescriptorLayoutRegistry.setLayout(pipelineLayout, set);
            long sigHash = hashOf(pipelineLayout, set, writes);
            // —— 快速路径：与上一次推送内容完全相同，直接复用集合，省掉分配 + 更新两个驱动调用 ——
            if (lastSetHandle != 0L && lastLayout == pipelineLayout && lastSetIndex == set
                    && sigHash == lastHash) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    VK10.vkCmdBindDescriptorSets(commandBuffer, pipelineBindPoint, pipelineLayout, set,
                            stack.longs(lastSetHandle), null);
                }
                reuseHits++;
                return;
            }
            long cachedSet = SET_CACHE.get(sigHash, 0L);
            if (cachedSet != 0L) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    VK10.vkCmdBindDescriptorSets(commandBuffer, pipelineBindPoint, pipelineLayout, set,
                            stack.longs(cachedSet), null);
                }
                lastLayout = pipelineLayout;
                lastSetIndex = set;
                lastSetHandle = cachedSet;
                lastHash = sigHash;
                cacheHits++;
                return;
            }
            int[] counts = DescriptorLayoutRegistry.counts(setLayout);
            boolean exact = counts != null;
            if (!exact) {
                counts = fallbackCounts(writes);
            }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                LongBuffer out = stack.callocLong(1);
                out.put(0, 0L);
                for (int attempt = 0; attempt < 3 && out.get(0) == 0L; attempt++) {
                    long pool = pool(device, setLayout, counts, exact);
                    if (pool == 0L) {
                        return;
                    }
                    VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                            .sType(VK10.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO)
                            .descriptorPool(pool)
                            .pSetLayouts(stack.longs(setLayout));
                    int result = VK10.vkAllocateDescriptorSets(device, allocInfo, out);
                    if (result == VK10.VK_SUCCESS) {
                        long[] cur = CURRENT.get(setLayout);
                        if (cur != null) {
                            cur[1]++;
                        }
                        break;
                    }
                    if (failLogged < 4) {
                        failLogged++;
                        StringBuilder types = new StringBuilder();
                        if (writes != null) {
                            for (int i = 0; i < writes.remaining() && i < 8; i++) {
                                types.append(writes.get(writes.position() + i).descriptorType()).append(' ');
                            }
                        }
                        StringBuilder need = new StringBuilder();
                        for (int t = 0; t < counts.length; t++) {
                            if (counts[t] > 0) {
                                need.append(t).append('=').append(counts[t]).append(' ');
                            }
                        }
                        CompatConfig.log("alloc 失败 detail: result=" + result + " attempt=" + attempt
                                + " writes=" + (writes == null ? -1 : writes.remaining())
                                + " types[" + types.toString().trim() + "] need[" + need.toString().trim() + "]");
                    }
                    retire(setLayout, device);
                }
                if (out.get(0) == 0L) {
                    return;
                }
                if (writes != null && writes.remaining() > 0) {
                    for (int i = 0; i < writes.remaining(); i++) {
                        writes.get(writes.position() + i).dstSet(out.get(0));
                    }
                    Stats.setAllocated();
                    VK10.vkUpdateDescriptorSets(device, writes, null);
                }
                VK10.vkCmdBindDescriptorSets(commandBuffer, pipelineBindPoint, layout, set, out, null);
                lastLayout = pipelineLayout;
                lastSetIndex = set;
                lastSetHandle = out.get(0);
                lastHash = sigHash;
                SET_CACHE.put(sigHash, out.get(0));
                if (okLogged < 3) {
                    okLogged++;
                    CompatConfig.log("pushDescriptor 成功: set=0x" + Long.toHexString(out.get(0)));
                }
            }
        } catch (Throwable t) {
            CompatConfig.log("pushDescriptor 翻译失败: " + t);
        }
    }
    /**
     * 把 (layout, set, writes 的全部内容) 压成一个 64 位哈希，用于“同一组描述符”判定。
     *
     * 旧实现每次都 new 一个 long[] 存签名，再逐元素比较；26.3 每帧几百次 push，
     * 这些临时数组直接变成 GC 压力（日志里 alloc rate 834MB/s 的一部分）。
     * 这里改成边算边混，零分配；碰撞概率对 64 位哈希可忽略，且命中后仍会绑定真实集合。
     */
    private static long hashOf(long layout, int set, VkWriteDescriptorSet.Buffer writes) {
        long h = 0xcbf29ce484222325L ^ layout;
        h = (h ^ (set & 0xffffffffL)) * 0x100000001b3L;
        int n = writes == null ? 0 : writes.remaining();
        h = (h ^ n) * 0x100000001b3L;
        for (int i = 0; i < n; i++) {
            VkWriteDescriptorSet w = writes.get(writes.position() + i);
            h = (h ^ w.descriptorType()) * 0x100000001b3L;
            h = (h ^ (((long) w.dstBinding() << 32) | (w.descriptorCount() & 0xffffffffL))) * 0x100000001b3L;
            h = (h ^ w.dstArrayElement()) * 0x100000001b3L;
            long v = 0L;
            try {
                if (w.pBufferInfo() != null && w.pBufferInfo().remaining() > 0) {
                    org.lwjgl.vulkan.VkDescriptorBufferInfo bi = w.pBufferInfo().get(0);
                    v = bi.buffer() ^ (bi.offset() * 31L) ^ (bi.range() * 131L);
                } else if (w.pImageInfo() != null && w.pImageInfo().remaining() > 0) {
                    org.lwjgl.vulkan.VkDescriptorImageInfo ii = w.pImageInfo().get(0);
                    v = ii.imageView() ^ (ii.sampler() * 31L) ^ ((long) ii.imageLayout() * 131L);
                } else if (w.pTexelBufferView() != null && w.pTexelBufferView().remaining() > 0) {
                    v = w.pTexelBufferView().get(0);
                }
            } catch (Throwable ignored) {
            }
            h = (h ^ v) * 0x100000001b3L;
        }
        return h;
    }

    private static int[] fallbackCounts(VkWriteDescriptorSet.Buffer writes) {
        int[] counts = new int[DescriptorLayoutRegistry.TYPE_COUNT];
        if (writes != null) {
            for (int i = 0; i < writes.remaining(); i++) {
                VkWriteDescriptorSet w = writes.get(writes.position() + i);
                int type = w.descriptorType();
                if (type >= 0 && type < counts.length) {
                    counts[type] += 1;
                }
            }
        }
        counts[1] = Math.max(counts[1], 64);
        counts[2] = Math.max(counts[2], 16384);
        counts[0] = Math.max(counts[0], 64);
        counts[6] = Math.max(counts[6], 64);
        counts[3] = Math.max(counts[3], 1024);
        counts[7] = Math.max(counts[7], 1024);
        counts[4] = Math.max(counts[4], 256);
        counts[5] = Math.max(counts[5], 256);
        counts[10] = Math.max(counts[10], 256);
        return counts;
    }

    private static void retire(long layout, VkDevice device) {
        long[] cur = CURRENT.remove(layout);
        if (cur != null && cur[0] != 0L) {
            LIVE.add(new long[] { cur[0], submitCount, layout });
        }
    }

    private static long pool(VkDevice device, long layout, int[] counts, boolean exact) {
        int sets = maxSetsFor(counts, exact);
        long[] cur = CURRENT.get(layout);
        if (cur != null && cur[1] < cur[2]) {
            return cur[0];
        }
        retire(layout, device);
        ArrayDeque<Long> free = FREE.get(layout);
        Long recycled = free == null ? null : free.pollFirst();
        if (recycled != null && recycled != 0L) {
            CURRENT.put(layout, new long[] { recycled, 0L, sets });
            return recycled;
        }
        return createPool(device, layout, counts, sets);
    }

    /**
     * 每个池能装多少个描述符集。
     *
     * 参考 Vulky 的 descriptorBlockSets：池是“块”，一块尽量装多个集合，
     * 避免每帧都去 vkCreateDescriptorPool（那是驱动里的重活，会卡渲染线程）。
     *
     * 旧逻辑是 min(512, 8192/max)；当某个 layout 含大数组（例如 16384 个 texel buffer）
     * 时 8192/16384 = 0 → 被夹成 1，等于“一个池只装一个集合”，池子数量爆炸。
     * 现在按“描述符预算”给块大小：精确 layout 用小预算换取更多集合，
     * 兜底 layout 保守一些，失败路径本身还有 3 次重试 + 换池。
     */
    private static int maxSetsFor(int[] counts, boolean exact) {
        int max = 1;
        for (int c : counts) {
            max = Math.max(max, c);
        }
        int budget = exact ? 131072 : 32768;
        int cap = exact ? 2048 : 512;
        return Math.max(1, Math.min(cap, budget / max));
    }

    private static long createPool(VkDevice device, long layout, int[] counts, int maxSets) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            List<int[]> sizes = new ArrayList<>();
            for (int t = 0; t < counts.length; t++) {
                if (counts[t] > 0) {
                    sizes.add(new int[] { t, counts[t] * maxSets });
                }
            }
            VkDescriptorPoolSize.Buffer poolSizes = VkDescriptorPoolSize.calloc(sizes.size(), stack);
            for (int i = 0; i < sizes.size(); i++) {
                poolSizes.get(i).type(sizes.get(i)[0]).descriptorCount(sizes.get(i)[1]);
            }
            VkDescriptorPoolCreateInfo info = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO)
                    .maxSets(maxSets)
                    .pPoolSizes(poolSizes);
            LongBuffer handle = stack.callocLong(1);
            int result = VK10.vkCreateDescriptorPool(device, info, null, handle);
            if (result != VK10.VK_SUCCESS) {
                if (poolLogged < 4) {
                    poolLogged++;
                    StringBuilder sb = new StringBuilder();
                    for (int[] s : sizes) {
                        sb.append(s[0]).append('x').append(s[1]).append(' ');
                    }
                    CompatConfig.log("vkCreateDescriptorPool 失败: " + result + " maxSets=" + maxSets
                            + " sizes[" + sb.toString().trim() + "]");
                }
                return 0L;
            }
            long pool = handle.get(0);
            CURRENT.put(layout, new long[] { pool, 0L, maxSets });
            if (poolLogged < 4) {
                poolLogged++;
                StringBuilder sb = new StringBuilder();
                for (int[] s : sizes) {
                    sb.append(s[0]).append('x').append(s[1]).append(' ');
                }
                CompatConfig.log("已建池 handle=0x" + Long.toHexString(pool) + " layout=0x"
                        + Long.toHexString(layout) + " maxSets=" + maxSets + " sizes[" + sb.toString().trim() + "]");
            }
            return pool;
        }
    }
}