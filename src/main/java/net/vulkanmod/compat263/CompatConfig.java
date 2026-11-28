package net.vulkanmod.compat263;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 极简配置：config/vk11compat.properties
 */
public final class CompatConfig {
    private static final String FILE_NAME = "vk11compat.properties";
    private static volatile Properties props;

    static {
        // 尽早触发：此时 MC 还没有创建任何窗口
        try {
            properties();
        } catch (Throwable ignored) {
        }
        try {
            Stage0.runEarly();
        } catch (Throwable ignored) {
        }
    }

    private CompatConfig() {
    }

    /** 把用户选择的 OpenGL 后端在前端替换为系统 Vulkan（即 VulkanMod 的“劫持”行为） */
    public static boolean hijackGlBackend() {
        return getBoolean("hijackGlBackend", true);
    }

    /** 允许在 Vulkan 1.1 设备上继续（否则 26.3 官方后端硬性要求 1.2） */
    public static boolean allowVulkan11() {
        return getBoolean("allowVulkan11", true);
    }

    /** 使用 1.1 可用的扩展结构（KHR_timeline_semaphore / EXT_host_query_reset）替代 Vulkan12Features */
    public static boolean legacyFeatureSet() {
        return getBoolean("legacyFeatureSet", true);
    }

    /** 把物理设备上报的 apiVersion 上调到 1.2 以通过内部门槛检查 */
    public static boolean spoofApiVersion() {
        return getBoolean("spoofApiVersion", true);
    }

    /** 打印设备能力报告（扩展/缺失项），用于排查 */
    public static boolean logCapabilities() {
        return getBoolean("logCapabilities", true);
    }

    /** 强行让 MC 的 Vulkan 后端通过 loader/特性门槛（用于验证设备链路） */
    public static boolean forceBackend() {
        return getBoolean("forceBackend", false);
    }

    private static boolean getBoolean(String key, boolean def) {
        String v = System.getProperty("vk11compat." + key);
        if (v == null) {
            v = properties().getProperty(key);
        }
        if (v == null) {
            return def;
        }
        String t = v.trim();
        return t.equalsIgnoreCase("true") || t.equals("1");
    }

    private static Properties properties() {
        Properties p = props;
        if (p != null) {
            return p;
        }
        synchronized (CompatConfig.class) {
            if (props != null) {
                return props;
            }
            p = new Properties();
            try {
                Path dir = configDir();
                Path file = dir.resolve(FILE_NAME);
                if (Files.notExists(file)) {
                    writeDefault(file);
                }
                try (InputStream in = Files.newInputStream(file)) {
                    p.load(in);
                }
                log("已加载配置 " + file);
            } catch (Throwable t) {
                log("读取配置失败，使用内置默认值: " + t);
            }
            props = p;
            return p;
        }
    }

    private static Path configDir() {
        try {
            return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
        } catch (Throwable ignored) {
            return Path.of("config");
        }
    }

    private static void writeDefault(Path file) {
        String content = "# Vulkan11Compat for Minecraft 26.3\n"
                + "# hijackGlBackend: 选择 OpenGL 时在启动阶段改成 Vulkan 后端（失败自动回退 OpenGL）\n"
                + "hijackGlBackend=true\n"
                + "# allowVulkan11: 允许 Vulkan 1.1 设备\n"
                + "allowVulkan11=true\n"
                + "# legacyFeatureSet: 用 KHR/EXT 扩展结构替代 Vulkan12Features（1.1 设备必须 true）\n"
                + "legacyFeatureSet=true\n"
                + "# spoofApiVersion: 通过内部 1.2 版本门槛\n"
                + "spoofApiVersion=true\n"
                + "# logCapabilities: 启动时打印设备能力/缺失扩展\n"
                + "logCapabilities=true\n";
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(file, content);
        } catch (Throwable ignored) {
        }
    }

    public static void log(String msg) {
        System.out.println("[Vk11Compat] " + msg);
    }
}
