package net.vulkanmod.compat263.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import net.vulkanmod.compat263.CompatConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 26.3 的 VulkanBackend.loadLibrary() 会检查“loader 是否已被加载”，
 * 而我们（以及 VulkanMod）会先一步加载 lwjgl 的 Vulkan，于是它直接抛
 * BackendCreationException("Vulkan loader library already loaded")。
 *
 * forceBackend=true 时跳过这个检查——库已经加载好了，不需要再加载一次。
 */
@Mixin(VulkanBackend.class)
public abstract class VkLoadSkipMixin {

    @Inject(method = "loadLibrary", at = @At("HEAD"), cancellable = true)
    private static void vk11compat$skipLoadLibrary(CallbackInfo ci) {
        if (CompatConfig.forceBackend()) {
            CompatConfig.log("跳过 VulkanBackend.loadLibrary 检查（库已由本模组加载）");
            ci.cancel();
        }
    }
}