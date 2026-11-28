package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.api.device.BackendCreationException;
import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanPhysicalDevice;
import com.mojang.renderpearl.backend.vulkan.init.FeatureSet;
import java.util.Set;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 访问 VulkanBackend 的私有静态方法，供 VulkanBackendAdaptMixin 改写参数后调用 */
@Mixin(VulkanBackend.class)
public interface VulkanBackendInvoker {

    @Invoker("checkDeviceSuitability")
    static BackendCreationException vk11compat$checkDeviceSuitability(
            VkPhysicalDevice device, Set<FeatureSet> required, Set<FeatureSet> requiredIfExtensionsAvailable)
            throws BackendCreationException {
        throw new AssertionError();
    }

    @Invoker("createDevice")
    static VkDevice vk11compat$createDevice(FeatureSet featureSet, VulkanPhysicalDevice physicalDevice)
            throws BackendCreationException {
        throw new AssertionError();
    }
}