package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanPhysicalDevice;
import java.util.ArrayList;
import java.util.List;
import net.vulkanmod.compat263.CompatConfig;
import net.vulkanmod.compat263.Vulkan11Compat;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties2;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 采集设备能力，并在允许时把上报的 apiVersion 提升到 1.2。
 *
 * 26.3 的 VulkanBackend#checkDeviceSuitability 里有一句硬编码比较：
 *   if (properties.apiVersion() < VK_API_VERSION_1_2) -> 判定设备不可用
 * 该判断在 VulkanPhysicalDevice 构造完成后进行，因此直接改这里的属性即可通过门槛，
 * 而真实驱动能力仍然通过下面的日志暴露出来。
 */
@Mixin(VulkanPhysicalDevice.class)
public abstract class VulkanPhysicalDeviceMixin {

    @Shadow
    @Final
    private VkPhysicalDeviceProperties2 vkPhysicalDeviceProperties;

    @Shadow
    @Final
    private VkExtensionProperties.Buffer vkDeviceExtensions;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void vk11compat$collectCapabilities(VkPhysicalDevice vkPhysicalDevice, CallbackInfo ci) {
        try {
            VkPhysicalDeviceProperties properties = this.vkPhysicalDeviceProperties.properties();
            int apiVersion = properties.apiVersion();
            int deviceExtensionCount = this.vkDeviceExtensions.capacity();
            List<String> extensions = new ArrayList<>(Math.max(deviceExtensionCount, 0));
            for (int i = 0; i < deviceExtensionCount; i++) {
                extensions.add(this.vkDeviceExtensions.get(i).extensionNameString());
            }
            Vulkan11Compat.recordDevice(
                    apiVersion,
                    properties.deviceNameString(),
                    "0x" + Integer.toHexString(properties.driverVersion()),
                    extensions);

            if (CompatConfig.allowVulkan11() && CompatConfig.spoofApiVersion() && apiVersion < VK12.VK_API_VERSION_1_2) {
                MemoryUtil.memPutInt(
                        properties.address() + VkPhysicalDeviceProperties.APIVERSION,
                        VK12.VK_API_VERSION_1_2);
                CompatConfig.log("设备 apiVersion 已从 " + Vulkan11Compat.versionToString(apiVersion)
                        + " 上调到 1.2 以通过 26.3 的内部门槛（驱动真实能力见上方报告）");
            }
        } catch (Throwable t) {
            CompatConfig.log("采集设备能力失败: " + t);
        }
    }
}