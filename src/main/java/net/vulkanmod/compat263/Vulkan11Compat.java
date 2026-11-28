package net.vulkanmod.compat263;

import com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets;
import com.mojang.renderpearl.backend.vulkan.init.FeatureSet;
import com.mojang.renderpearl.backend.vulkan.init.VulkanFeature;
import com.mojang.renderpearl.backend.vulkan.init.VulkanPNextStruct;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.EXTHostQueryReset;
import org.lwjgl.vulkan.KHRTimelineSemaphore;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures2;
import org.lwjgl.vulkan.VkPhysicalDeviceHostQueryResetFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceTimelineSemaphoreFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan11Features;
import org.lwjgl.vulkan.VkSemaphoreWaitInfo;

/**
 * 26.3 官方 Vulkan 后端在手机 Vulkan 1.1 驱动上的兼容层。
 *
 * 关键事实（逆向 26.3 得到）：
 *  - 后端选择入口：net.minecraft.client.PreferredGraphicsApi#getBackendsToTry()
 *  - Vulkan 后端硬性要求：apiVersion >= 1.2 + 一组扩展/特性
 *  - 设备创建使用 VkPhysicalDeviceVulkan12Features（1.2 设备才合法）
 */
public final class Vulkan11Compat {
    public static final String[] REQUIRED_EXTENSIONS = {
            "VK_KHR_dynamic_rendering",
            "VK_KHR_push_descriptor",
            "VK_KHR_synchronization2",
            "VK_EXT_vertex_attribute_divisor",
            "VK_KHR_swapchain"
    };

    /** 1.1 上必须改用扩展形式提供的特性 */
    public static final String[] LEGACY_ONLY_EXTENSIONS = {
            "VK_KHR_timeline_semaphore",
            "VK_EXT_host_query_reset"
    };

    private static volatile int rawApiVersion = 0;
    private static volatile String deviceName = "unknown";
    private static volatile String driverVersion = "unknown";
    private static volatile Set<String> deviceExtensions = Set.of();
    private static volatile boolean reported = false;
    private static volatile FeatureSet legacyFeatureSet = null;
    private static volatile FeatureSet passThroughSet = null;
    private static volatile FeatureSet forceSet = null;
    private static volatile boolean legacyFeatureSetFailed = false;

    public static final VulkanPNextStruct TIMELINE_SEMAPHORE_FEATURES_STRUCT;
    public static final VulkanPNextStruct HOST_QUERY_RESET_FEATURES_STRUCT;

    static {
        VulkanPNextStruct timeline = null;
        VulkanPNextStruct hostQueryReset = null;
        try {
            timeline = new VulkanPNextStruct(VkPhysicalDeviceTimelineSemaphoreFeatures.class);
            hostQueryReset = new VulkanPNextStruct(VkPhysicalDeviceHostQueryResetFeatures.class);
        } catch (Throwable t) {
            CompatConfig.log("构建 1.1 特性结构失败: " + t);
        }
        TIMELINE_SEMAPHORE_FEATURES_STRUCT = timeline;
        HOST_QUERY_RESET_FEATURES_STRUCT = hostQueryReset;
    }

    private Vulkan11Compat() {
    }

    public static void recordDevice(int apiVersion, String name, String driver, List<String> extensions) {
        rawApiVersion = apiVersion;
        deviceName = name;
        driverVersion = driver;
        deviceExtensions = Set.copyOf(new LinkedHashSet<>(extensions));
        if (!reported) {
            reported = true;
            report();
        }
    }

    public static int rawApiVersion() {
        return rawApiVersion;
    }

    public static void report() {
        if (!CompatConfig.logCapabilities()) {
            return;
        }
        CompatConfig.log("=== Vulkan 设备能力报告 ===");
        CompatConfig.log("设备: " + deviceName);
        CompatConfig.log("驱动版本(hex): " + driverVersion);
        CompatConfig.log("设备 apiVersion(原始): " + versionToString(rawApiVersion));
        List<String> missingCritical = new ArrayList<>();
        List<String> missingLegacy = new ArrayList<>();
        for (String ext : REQUIRED_EXTENSIONS) {
            if (!deviceExtensions.contains(ext)) {
                missingCritical.add(ext);
            }
        }
        for (String ext : LEGACY_ONLY_EXTENSIONS) {
            if (!deviceExtensions.contains(ext)) {
                missingLegacy.add(ext);
            }
        }
        CompatConfig.log("26.3 官方后端必需扩展缺失: " + (missingCritical.isEmpty() ? "无" : missingCritical));
        CompatConfig.log("1.1 兼容路径额外扩展缺失: " + (missingLegacy.isEmpty() ? "无" : missingLegacy));
        CompatConfig.log("设备扩展总数: " + deviceExtensions.size());
        CompatConfig.log("设备扩展: " + String.join(", ", deviceExtensions.stream().sorted().toList()));
        if (!missingCritical.isEmpty()) {
            CompatConfig.log("警告：缺少 VK_KHR_dynamic_rendering / VK_KHR_synchronization2 等扩展时，");
            CompatConfig.log("      官方 Vulkan 后端无法真正渲染（需要工程级 fallback，见分析报告第 5 节）。");
            CompatConfig.log("      此时请让游戏回退 OpenGL，或改用 PanVK 驱动。");
        }
        CompatConfig.log("==========================");
    }

    public static String versionToString(int version) {
        return (version >>> 22) + "." + ((version >>> 12) & 0x3FF) + "." + (version & 0xFFF);
    }

    /**
     * 供 VulkanFeatureSets#requiredFeatureSets 替换使用：把 Vulkan12Features 里的
     * timelineSemaphore / hostQueryReset 换成 1.1 可用的扩展结构。
     */
    public static Set<FeatureSet> legacyRequiredFeatureSets(Set<FeatureSet> original) {
        if (!CompatConfig.legacyFeatureSet()) {
            return original;
        }
        FeatureSet set = buildLegacyFeatureSet();
        if (set == null) {
            return original;
        }
        Set<FeatureSet> out = new LinkedHashSet<>();
        out.add(set);
        return out;
    }

    /** 放行用：只保留 swapchain，不要求任何 1.2/1.3 特性（用于验证设备链路） */
    public static FeatureSet passThroughSet() {
        FeatureSet cached = passThroughSet;
        if (cached != null) {
            return cached;
        }
        Set<String> extensions = new LinkedHashSet<>();
        extensions.add("VK_KHR_swapchain");
        passThroughSet = new FeatureSet("vk11 passthrough", extensions, new LinkedHashSet<>());
        return passThroughSet;
    }

    /**
     * forceBackend 用：直接向驱动查询，只启用真实支持的扩展与特性。
     */
    public static FeatureSet buildForceSet(VkPhysicalDevice vkDevice) {
        FeatureSet cached = forceSet;
        if (cached != null) {
            return cached;
        }
        Set<String> extensions = enumerateDeviceExtensions(vkDevice);
        Set<VulkanFeature> features = new LinkedHashSet<>();
        StringBuilder got = new StringBuilder();
        StringBuilder rejected = new StringBuilder();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceFeatures2 f2 = VkPhysicalDeviceFeatures2.calloc(stack);
            f2.sType$Default();
            VkPhysicalDeviceVulkan11Features f11 = VkPhysicalDeviceVulkan11Features.calloc(stack);
            f11.sType$Default();
            f2.pNext(f11.address());
            VK11.vkGetPhysicalDeviceFeatures2(vkDevice, f2);
            VkPhysicalDeviceFeatures f = f2.features();
            addK10(features, got, rejected, "multiDrawIndirect", f.multiDrawIndirect());
            addK10(features, got, rejected, "drawIndirectFirstInstance", f.drawIndirectFirstInstance());
            addK10(features, got, rejected, "samplerAnisotropy", f.samplerAnisotropy());
            addK11(features, got, rejected, "shaderDrawParameters", f11.shaderDrawParameters());
        } catch (Throwable t) {
            CompatConfig.log("查询设备特性失败: " + t);
        }
        Set<String> keep = new LinkedHashSet<>();
        for (String ext : new String[] {
                "VK_KHR_swapchain",
                "VK_KHR_synchronization2",
                "VK_KHR_dynamic_rendering",
                "VK_KHR_push_descriptor",
                "VK_EXT_vertex_attribute_divisor",
                "VK_KHR_timeline_semaphore",
                "VK_EXT_host_query_reset",
                "VK_KHR_create_renderpass2",
                "VK_KHR_descriptor_update_template" }) {
            if (extensions.contains(ext)) {
                keep.add(ext);
            }
        }
        if (keep.contains("VK_KHR_timeline_semaphore") && TIMELINE_SEMAPHORE_FEATURES_STRUCT != null) {
            tryAdd(features, got, TIMELINE_SEMAPHORE_FEATURES_STRUCT, "timelineSemaphore");
        }
        if (keep.contains("VK_EXT_host_query_reset") && HOST_QUERY_RESET_FEATURES_STRUCT != null) {
            tryAdd(features, got, HOST_QUERY_RESET_FEATURES_STRUCT, "hostQueryReset");
        }
        if (keep.contains("VK_KHR_synchronization2")) {
            tryAdd(features, got, VulkanFeatureSets.SYNC2_FEATURES_STRUCT, "synchronization2");
        }
        if (keep.contains("VK_KHR_dynamic_rendering")) {
            tryAdd(features, got, VulkanFeatureSets.DYNAMIC_RENDERING_FEATURES_STRUCT, "dynamicRendering");
        }
        if (keep.contains("VK_EXT_vertex_attribute_divisor")) {
            tryAdd(features, got, VulkanFeatureSets.VERTEX_ATTRIB_DIVISOR_FEATURES_STRUCT,
                    "vertexAttributeInstanceRateDivisor");
        }
        CompatConfig.log("驱动实际扩展(" + extensions.size() + "): " + new java.util.TreeSet<>(extensions));
        CompatConfig.log("启用特性: [" + got.toString().trim() + "] 不支持: [" + rejected.toString().trim() + "]");
        CompatConfig.log("force 特性集: 扩展 " + keep + " 特性 " + features.size() + " 项");
        forceSet = new FeatureSet("vk11 force", keep, features);
        return forceSet;
    }

    /** 只带扩展、不带任何特性；用于判断失败是特性导致还是结构体导致 */
    public static FeatureSet buildBareSet(FeatureSet base) {
        return new FeatureSet("vk11 bare", new LinkedHashSet<>(base.extensions()), new LinkedHashSet<>());
    }

    private static Set<String> enumerateDeviceExtensions(VkPhysicalDevice vkDevice) {
        Set<String> out = new LinkedHashSet<>();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            java.nio.IntBuffer count = stack.callocInt(1);
            VK11.vkEnumerateDeviceExtensionProperties(vkDevice, (String) null, count, null);
            if (count.get(0) <= 0) {
                return out;
            }
            VkExtensionProperties.Buffer buf = VkExtensionProperties.malloc(count.get(0), stack);
            VK11.vkEnumerateDeviceExtensionProperties(vkDevice, (String) null, count, buf);
            for (int i = 0; i < count.get(0); i++) {
                out.add(buf.get(i).extensionNameString());
            }
        } catch (Throwable t) {
            CompatConfig.log("枚举设备扩展失败: " + t);
        }
        return out;
    }

    private static void tryAdd(Set<VulkanFeature> out, StringBuilder got, VulkanPNextStruct struct, String name) {
        try {
            out.add(new VulkanFeature(struct, name));
            got.append(name).append(' ');
        } catch (Throwable t) {
            CompatConfig.log("特性 " + name + " 无法启用: " + t.getMessage());
        }
    }

    private static void addK10(Set<VulkanFeature> out, StringBuilder got, StringBuilder rejected, String name, boolean ok) {
        if (ok) {
            out.add(new VulkanFeature(VulkanFeatureSets.VK10_FEATURES_STRUCT, name));
            got.append(name).append(' ');
        } else {
            rejected.append(name).append(' ');
        }
    }

    private static void addK11(Set<VulkanFeature> out, StringBuilder got, StringBuilder rejected, String name, boolean ok) {
        if (ok) {
            out.add(new VulkanFeature(VulkanFeatureSets.VK11_FEATURES_STRUCT, name));
            got.append(name).append(' ');
        } else {
            rejected.append(name).append(' ');
        }
    }

    public static FeatureSet buildLegacyFeatureSet() {
        FeatureSet cached = legacyFeatureSet;
        if (cached != null || legacyFeatureSetFailed) {
            return cached;
        }
        synchronized (Vulkan11Compat.class) {
            if (legacyFeatureSet != null || legacyFeatureSetFailed) {
                return legacyFeatureSet;
            }
            try {
                if (TIMELINE_SEMAPHORE_FEATURES_STRUCT == null || HOST_QUERY_RESET_FEATURES_STRUCT == null) {
                    legacyFeatureSetFailed = true;
                    return null;
                }
                VulkanPNextStruct vk10 = VulkanFeatureSets.VK10_FEATURES_STRUCT;
                VulkanPNextStruct vk11 = VulkanFeatureSets.VK11_FEATURES_STRUCT;
                VulkanPNextStruct sync2 = VulkanFeatureSets.SYNC2_FEATURES_STRUCT;
                VulkanPNextStruct dynamicRendering = VulkanFeatureSets.DYNAMIC_RENDERING_FEATURES_STRUCT;
                VulkanPNextStruct vertexDivisor = VulkanFeatureSets.VERTEX_ATTRIB_DIVISOR_FEATURES_STRUCT;

                Set<String> extensions = new LinkedHashSet<>();
                for (String ext : REQUIRED_EXTENSIONS) {
                    extensions.add(ext);
                }
                for (String ext : LEGACY_ONLY_EXTENSIONS) {
                    extensions.add(ext);
                }

                Set<VulkanFeature> features = new LinkedHashSet<>();
                features.add(new VulkanFeature(vk10, "multiDrawIndirect"));
                features.add(new VulkanFeature(vk10, "drawIndirectFirstInstance"));
                features.add(new VulkanFeature(vk10, "samplerAnisotropy"));
                features.add(new VulkanFeature(vk11, "shaderDrawParameters"));
                features.add(new VulkanFeature(TIMELINE_SEMAPHORE_FEATURES_STRUCT, "timelineSemaphore"));
                features.add(new VulkanFeature(HOST_QUERY_RESET_FEATURES_STRUCT, "hostQueryReset"));
                features.add(new VulkanFeature(sync2, "synchronization2"));
                features.add(new VulkanFeature(dynamicRendering, "dynamicRendering"));
                features.add(new VulkanFeature(vertexDivisor, "vertexAttributeInstanceRateDivisor"));

                legacyFeatureSet = new FeatureSet("Minecraft base required (Vulkan 1.1 compat)", extensions, features);
                CompatConfig.log("已启用 Vulkan 1.1 兼容特性集: " + extensions);
                return legacyFeatureSet;
            } catch (Throwable t) {
                legacyFeatureSetFailed = true;
                CompatConfig.log("构建兼容特性集失败，回退原版特性集: " + t);
                return null;
            }
        }
    }

    public static boolean isVulkan11() {
        return rawApiVersion != 0 && rawApiVersion < VK12.VK_API_VERSION_1_2;
    }

    /** 直接问驱动真实 apiVersion（不受我们自己的 spoof 影响） */
    public static int queryApiVersion(org.lwjgl.vulkan.VkPhysicalDevice device) {
        try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
            org.lwjgl.vulkan.VkPhysicalDeviceProperties properties =
                    org.lwjgl.vulkan.VkPhysicalDeviceProperties.calloc(stack);
            org.lwjgl.vulkan.VK10.vkGetPhysicalDeviceProperties(device, properties);
            return properties.apiVersion();
        } catch (Throwable t) {
            return rawApiVersion;
        }
    }

    /**
     * 设备真实 API 版本 < 1.2 时才把必需特性集换成 1.1 兼容版本；
     * 1.2/1.3 设备（例如 PanVK）继续用官方原始特性集，避免因扩展被提升为 core 而误判。
     */
    public static Set<FeatureSet> adaptRequiredSets(Set<FeatureSet> original, org.lwjgl.vulkan.VkPhysicalDevice device) {
        if (!CompatConfig.legacyFeatureSet()) {
            return original;
        }
        int api = queryApiVersion(device);
        if (api >= VK12.VK_API_VERSION_1_2) {
            return original;
        }
        FeatureSet legacy = buildLegacyFeatureSet();
        if (legacy == null) {
            return original;
        }
        Set<FeatureSet> out = new LinkedHashSet<>();
        out.add(legacy);
        return out;
    }

    /** 特性结构 -> 提供它的扩展名；vk10/vk11 核心特性返回 null（不需要扩展） */
    private static String featureExtension(VulkanFeature feature) {
        Object struct = feature.struct();
        if (struct == TIMELINE_SEMAPHORE_FEATURES_STRUCT) {
            return "VK_KHR_timeline_semaphore";
        }
        if (struct == HOST_QUERY_RESET_FEATURES_STRUCT) {
            return "VK_EXT_host_query_reset";
        }
        if (struct == VulkanFeatureSets.SYNC2_FEATURES_STRUCT) {
            return "VK_KHR_synchronization2";
        }
        if (struct == VulkanFeatureSets.DYNAMIC_RENDERING_FEATURES_STRUCT) {
            return "VK_KHR_dynamic_rendering";
        }
        if (struct == VulkanFeatureSets.VERTEX_ATTRIB_DIVISOR_FEATURES_STRUCT) {
            return "VK_EXT_vertex_attribute_divisor";
        }
        return null;
    }

    /**
     * VulkanBackend 在 createDevice 时会把 required+optional 合并成一个 "Enabled" 特性集。
     * 1.1 设备上必须把其中的 VkPhysicalDeviceVulkan12Features 项换成 KHR/EXT 结构，
     * 否则 vkCreateDevice 会因为 pNext 中出现 1.2 专属结构而失败。
     */
    public static FeatureSet adaptMergedFeatureSet(FeatureSet merged, org.lwjgl.vulkan.VkPhysicalDevice device) {
        if (!CompatConfig.legacyFeatureSet()) {
            return merged;
        }
        int api = queryApiVersion(device);
        if (api >= VK12.VK_API_VERSION_1_2) {
            return merged;
        }
        FeatureSet legacy = buildLegacyFeatureSet();
        if (legacy == null) {
            return merged;
        }
        Set<String> supported = deviceExtensions;
        Set<String> extensions = new LinkedHashSet<>();
        for (String ext : merged.extensions()) {
            if (supported.isEmpty() || supported.contains(ext)) {
                extensions.add(ext);
            }
        }
        // 1.1 只能用 KHR/EXT 形式的特性，且必须确认驱动真的暴露了对应扩展
        for (String ext : legacy.extensions()) {
            if (supported.isEmpty() || supported.contains(ext)) {
                extensions.add(ext);
            }
        }

        Set<VulkanFeature> features = new LinkedHashSet<>();
        for (VulkanFeature feature : merged.features()) {
            if (feature.struct() == VulkanFeatureSets.VK12_FEATURES_STRUCT) {
                continue;
            }
            features.add(feature);
        }
        for (VulkanFeature feature : legacy.features()) {
            String ext = featureExtension(feature);
            if (ext == null || supported.isEmpty() || supported.contains(ext)) {
                features.add(feature);
            }
        }
        CompatConfig.log("已为 1.1 设备重建设备特性集: 扩展 " + extensions.size() + " 项, 特性 " + features.size() + " 项");
        return new FeatureSet(merged.name(), extensions, features, merged.condition());
    }

    /** vkResetQueryPool 在 1.1 上要用 VK_EXT_host_query_reset 的入口 */
    public static void resetQueryPool(VkDevice device, long queryPool, int firstQuery, int queryCount) {
        if (isVulkan11() && deviceExtensions.contains("VK_EXT_host_query_reset")) {
            EXTHostQueryReset.vkResetQueryPoolEXT(device, queryPool, firstQuery, queryCount);
        } else {
            VK12.vkResetQueryPool(device, queryPool, firstQuery, queryCount);
        }
    }

    /** vkWaitSemaphores 在 1.1 上要用 VK_KHR_timeline_semaphore 的入口 */
    public static int waitSemaphores(VkDevice device, VkSemaphoreWaitInfo waitInfo, long timeout) {
        if (isVulkan11() && deviceExtensions.contains("VK_KHR_timeline_semaphore")) {
            return KHRTimelineSemaphore.vkWaitSemaphoresKHR(device, waitInfo, timeout);
        }
        return VK12.vkWaitSemaphores(device, waitInfo, timeout);
    }
}