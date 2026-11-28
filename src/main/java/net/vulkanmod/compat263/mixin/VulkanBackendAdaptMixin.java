package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.api.device.BackendCreationException;
import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanPhysicalDevice;
import com.mojang.renderpearl.backend.vulkan.init.FeatureSet;
import java.util.Set;
import net.vulkanmod.compat263.CompatConfig;
import net.vulkanmod.compat263.Vulkan11Compat;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * 让“特性集选择”变成**按设备**决定：
 *  - 1.1 设备（Mali 闭源驱动）→ 换成 KHR/EXT 结构的 1.1 兼容集
 *  - 1.2/1.3 设备（PanVK 等）→ 原样使用官方特性集
 *
 * 之前是全局替换 requiredFeatureSets()，在 PanVK 这类 1.2+ 驱动上会因为
 * VK_KHR_timeline_semaphore 已被提升为 core 而误判，所以改成在调用点按设备判断。
 */
@Mixin(VulkanBackend.class)
public abstract class VulkanBackendAdaptMixin {

    @Redirect(
            method = "findPhysicalDevice",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanBackend;checkDeviceSuitability(Lorg/lwjgl/vulkan/VkPhysicalDevice;Ljava/util/Set;Ljava/util/Set;)Lcom/mojang/renderpearl/api/device/BackendCreationException;"))
    private static BackendCreationException vk11compat$adaptSuitability(
            VkPhysicalDevice device, Set<FeatureSet> required, Set<FeatureSet> requiredIfExtensionsAvailable)
            throws BackendCreationException {
        Set<FeatureSet> adapted = required;
        try {
            if (CompatConfig.forceBackend()) {
                Set<FeatureSet> pass = new java.util.LinkedHashSet<>();
                pass.add(Vulkan11Compat.passThroughSet());
                return VulkanBackendInvoker.vk11compat$checkDeviceSuitability(device, pass, requiredIfExtensionsAvailable);
            }
            adapted = Vulkan11Compat.adaptRequiredSets(required, device);
        } catch (Throwable t) {
            CompatConfig.log("按设备适配特性集失败，使用原始集合: " + t);
        }
        return VulkanBackendInvoker.vk11compat$checkDeviceSuitability(device, adapted, requiredIfExtensionsAvailable);
    }

    @Redirect(
            method = "createDevice(Lcom/mojang/renderpearl/api/device/GpuDebugOptions;)Lcom/mojang/renderpearl/api/device/GpuDevice;",
            at = @At(value = "INVOKE",
                    target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanBackend;createDevice(Lcom/mojang/renderpearl/backend/vulkan/init/FeatureSet;Lcom/mojang/renderpearl/backend/vulkan/VulkanPhysicalDevice;)Lorg/lwjgl/vulkan/VkDevice;"))
    private static VkDevice vk11compat$adaptDeviceCreation(
            FeatureSet mergedFeatures, VulkanPhysicalDevice physicalDevice) throws BackendCreationException {
        FeatureSet adapted = mergedFeatures;
        try {
            if (CompatConfig.forceBackend()) {
                VkPhysicalDevice vkDev = physicalDevice.vkPhysicalDevice();
                FeatureSet candidate = Vulkan11Compat.buildForceSet(vkDev);
                Throwable first = null;
                try {
                    return VulkanBackendInvoker.vk11compat$createDevice(candidate, physicalDevice);
                } catch (Throwable t) {
                    first = t;
                    CompatConfig.log("force 特性集创建设备失败: " + t);
                }
                // 退化：只带扩展、不带任何特性；用于区分“特性不支持”还是“结构体不被接受”
                try {
                    FeatureSet bare = Vulkan11Compat.buildBareSet(candidate);
                    VkDevice dev = VulkanBackendInvoker.vk11compat$createDevice(bare, physicalDevice);
                    CompatConfig.log("退化（无特性）创建设备成功，说明失败原因是特性而非结构体");
                    return dev;
                } catch (Throwable t2) {
                    CompatConfig.log("退化（无特性）创建设备也失败: " + t2);
                }
                throw new RuntimeException("force device creation failed", first);
            }
            adapted = Vulkan11Compat.adaptMergedFeatureSet(mergedFeatures, physicalDevice.vkPhysicalDevice());
        } catch (Throwable t) {
            CompatConfig.log("重建设备特性集失败，使用原始集合: " + t);
        }
        return VulkanBackendInvoker.vk11compat$createDevice(adapted, physicalDevice);
    }
}