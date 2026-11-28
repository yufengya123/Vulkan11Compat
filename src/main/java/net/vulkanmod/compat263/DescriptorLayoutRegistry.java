package net.vulkanmod.compat263;

import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;

import java.nio.LongBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 记录每个 VkDescriptorSetLayout 需要多少描述符（按类型累计）。
 *
 * 26.3 的描述符集里有数组型 binding（bindless 贴图表），单个集合需要的数量
 * 可能远超「每类型几百个」的猜测值；池子按布局精确配比才不会 OUT_OF_POOL_MEMORY。
 */
public final class DescriptorLayoutRegistry {

    public static final int TYPE_COUNT = 11;

    private static final LongKeyMap<int[]> LAYOUTS = new LongKeyMap<>();
    private static int logged = 0;

    private DescriptorLayoutRegistry() {
    }

    public static void record(VkDescriptorSetLayoutCreateInfo info, long handle) {
        try {
            int[] counts = new int[TYPE_COUNT];
            VkDescriptorSetLayoutBinding.Buffer bindings = info.pBindings();
            if (bindings != null) {
                for (int i = 0; i < bindings.remaining(); i++) {
                    VkDescriptorSetLayoutBinding b = bindings.get(i);
                    int type = b.descriptorType();
                    if (type >= 0 && type < TYPE_COUNT) {
                        counts[type] += Math.max(1, b.descriptorCount());
                    }
                }
            }
            LAYOUTS.put(handle, counts);
            if (logged < 6) {
                logged++;
                StringBuilder sb = new StringBuilder();
                for (int t = 0; t < TYPE_COUNT; t++) {
                    if (counts[t] > 0) {
                        sb.append(t).append('=').append(counts[t]).append(' ');
                    }
                }
                CompatConfig.log("layout 0x" + Long.toHexString(handle) + " 需要描述符: " + sb);
            }
        } catch (Throwable t) {
            CompatConfig.log("记录 layout 失败: " + t);
        }
    }

    public static int[] counts(long layout) {
        return LAYOUTS.get(layout);
    }

    private static final LongKeyMap<long[]> PIPELINE_LAYOUTS = new LongKeyMap<>();

    /**
     * 记录 pipeline layout → 它包含的 set layout 列表。
     * vkCmdPushDescriptorSetKHR 的 layout 参数是 pipeline layout，
     * 而分配描述符集合需要的是真正的 set layout，两者必须分清。
     */
    public static void recordPipelineLayout(long handle, LongBuffer setLayouts) {
        try {
            if (setLayouts == null) {
                return;
            }
            long[] values = new long[setLayouts.remaining()];
            for (int i = 0; i < values.length; i++) {
                values[i] = setLayouts.get(setLayouts.position() + i);
            }
            PIPELINE_LAYOUTS.put(handle, values);
            if (logged < 8) {
                logged++;
                StringBuilder sb = new StringBuilder();
                for (long v : values) {
                    sb.append("0x").append(Long.toHexString(v)).append(' ');
                }
                CompatConfig.log("pipelineLayout 0x" + Long.toHexString(handle) + " -> [" + sb.toString().trim() + "]");
            }
        } catch (Throwable t) {
            CompatConfig.log("记录 pipelineLayout 失败: " + t);
        }
    }

    /** 由 pipeline layout + set 序号取真正的 set layout */
    public static long setLayout(long pipelineLayout, int set) {
        long[] values = PIPELINE_LAYOUTS.get(pipelineLayout);
        if (values == null || set < 0 || set >= values.length) {
            return pipelineLayout;
        }
        return values[set];
    }
}