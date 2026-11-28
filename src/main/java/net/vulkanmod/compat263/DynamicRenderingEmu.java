package net.vulkanmod.compat263;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkAttachmentDescription;
import org.lwjgl.vulkan.VkAttachmentReference;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineRenderingCreateInfoKHR;
import org.lwjgl.vulkan.VkPipelineVertexInputStateCreateInfo;
import org.lwjgl.vulkan.VkRenderPassCreateInfo;
import org.lwjgl.vulkan.VkSubpassDescription;

import java.nio.LongBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 把 dynamic rendering 的管线创建方式降级成 Vulkan 1.1 的 render pass。
 *
 * 26.3 的 VulkanRenderPipeline.compile 会：
 *  - 在 pNext 里挂 VkPipelineRenderingCreateInfoKHR（描述颜色/深度附件格式）
 *  - VkGraphicsPipelineCreateInfo.renderPass 留空（dynamic rendering 不需要）
 *
 * Mali 1.1 驱动不认识 dynamic rendering，renderPass 为空时 vkCreateGraphicsPipelines
 * 直接在驱动里 SIGSEGV（libGLES_mali.so+0x6cb320）。
 *
 * 这里按“附件格式”造出一组等价 VkRenderPass，写回 renderPass 字段，
 * 并把不被支持的 VkPipelineRenderingCreateInfoKHR 从 pNext 链上摘掉。
 */
public final class DynamicRenderingEmu {

    /** VK_STRUCTURE_TYPE_PIPELINE_RENDERING_CREATE_INFO_KHR（LWJGL 3.4.3 实际取值 1000044002） */
    private static final int S_TYPE_PIPELINE_RENDERING_INFO = 1000044002;
    /** 兼容其它编号版本 */
    private static final int S_TYPE_PIPELINE_RENDERING_INFO_ALT1 = 1000044001;
    private static final int S_TYPE_PIPELINE_RENDERING_INFO_ALT2 = 1000044000;

    private static boolean isPipelineRenderingInfo(int sType) {
        return sType == S_TYPE_PIPELINE_RENDERING_INFO
                || sType == S_TYPE_PIPELINE_RENDERING_INFO_ALT1
                || sType == S_TYPE_PIPELINE_RENDERING_INFO_ALT2;
    }

    private static final Map<Long, Map<String, Long>> CACHE = new HashMap<>();
    private static volatile VkDevice DEVICE = null;

    public static VkDevice device() {
        return DEVICE;
    }

    private DynamicRenderingEmu() {
    }

    public static long[] patch(VkGraphicsPipelineCreateInfo.Buffer infos, VkDevice device) {
        DEVICE = device;
        int count = infos.remaining();
        long[] rps = new long[count];
        CompatConfig.log("patch: 管线数=" + count);
        for (int i = 0; i < count; i++) {
            VkGraphicsPipelineCreateInfo info = infos.get(infos.position() + i);
            try {
                rps[i] = patchOne(info, device, i);
            } catch (Throwable t) {
                CompatConfig.log("管线 renderPass 注入失败: " + t);
            }
        }
        return rps;
    }

    /** VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_DIVISOR_STATE_CREATE_INFO_EXT */
    private static final int S_TYPE_VERTEX_DIVISOR = 1000190001;

    private static long patchOne(VkGraphicsPipelineCreateInfo info, VkDevice device, int index) {
        StringBuilder chain = new StringBuilder();
        long node = info.pNext();
        long prev = info.address();
        long renderingInfo = 0L;
        while (node != 0L) {
            int sType = MemoryUtil.memGetInt(node);
            long next = MemoryUtil.memGetAddress(node + 8L);
            chain.append(sType).append(' ');
            if (isPipelineRenderingInfo(sType)) {
                renderingInfo = node;
                // 从链上摘掉：驱动不认识这个 sType 时可能直接崩
                if (prev == info.address()) {
                    info.pNext(next);
                } else {
                    MemoryUtil.memPutAddress(prev + 8L, next);
                }
            }
            prev = node;
            node = next;
        }

        // pVertexInputState 上可能挂着 VK_EXT_vertex_attribute_divisor 的结构，驱动不支持时必须摘掉
        VkPipelineVertexInputStateCreateInfo vertexInput = info.pVertexInputState();
        if (vertexInput != null) {
            long viNode = vertexInput.pNext();
            long viPrev = vertexInput.address();
            while (viNode != 0L) {
                int sType = MemoryUtil.memGetInt(viNode);
                long next = MemoryUtil.memGetAddress(viNode + 8L);
                chain.append("|vi:").append(sType);
                if (sType == S_TYPE_VERTEX_DIVISOR) {
                    if (viPrev == vertexInput.address()) {
                        vertexInput.pNext(next);
                    } else {
                        MemoryUtil.memPutAddress(viPrev + 8L, next);
                    }
                    CompatConfig.log("已摘除 divisor 结构");
                }
                viPrev = viNode;
                viNode = next;
            }
        }

        CompatConfig.log("patch[" + index + "]: renderPass=0x" + Long.toHexString(info.renderPass())
                + " pNext 链=" + chain);

        if (renderingInfo == 0L) {
            return 0L;
        }
        VkPipelineRenderingCreateInfoKHR ri = VkPipelineRenderingCreateInfoKHR.create(renderingInfo);
        int depth = ri.depthAttachmentFormat();
        int stencil = ri.stencilAttachmentFormat();
        int[] colors;
        var formats = VkPipelineRenderingCreateInfoKHR.npColorAttachmentFormats(renderingInfo);
        int colorCount = ri.colorAttachmentCount();
        if (formats == null) {
            colors = new int[0];
        } else {
            colors = new int[Math.min(colorCount, formats.remaining())];
            for (int c = 0; c < colors.length; c++) {
                colors[c] = formats.get(c);
            }
        }
        if (colors.length == 0 && depth == 0) {
            return 0L;
        }
        long renderPass = renderPass(device, device.address(), colors, depth, stencil);
        if (renderPass != 0L) {
            info.renderPass(renderPass);
            int[] withDepth = Arrays.copyOf(colors, colors.length + 1);
            withDepth[colors.length] = depth != 0 ? depth : stencil;
            BeginRenderingEmu.recordRenderPassFormats(renderPass, withDepth);
        }
        return renderPass;
    }

    /** 直接用 device + 附件格式造一个兼容的 VkRenderPass（带缓存） */
    public static long renderPass(VkDevice device, long deviceHandle, int[] colors, int depth, int stencil) {
        Map<String, Long> perDevice = CACHE.computeIfAbsent(deviceHandle, k -> new HashMap<>());
        StringBuilder keyBuilder = new StringBuilder();
        for (int c : colors) {
            keyBuilder.append(c).append(',');
        }
        keyBuilder.append('d').append(depth).append('s').append(stencil);
        String key = keyBuilder.toString();
        Long cached = perDevice.get(key);
        if (cached != null) {
            return cached;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int attachmentCount = colors.length + ((depth != 0 || stencil != 0) ? 1 : 0);
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(attachmentCount, stack);
            for (int c = 0; c < colors.length; c++) {
                attachments.get(c)
                        .format(colors[c])
                        .samples(VK10.VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(VK10.VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK10.VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(VK10.VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                        .stencilStoreOp(VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE)
                        .initialLayout(VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                        .finalLayout(VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }
            boolean hasDepth = depth != 0 || stencil != 0;
            if (hasDepth) {
                attachments.get(colors.length)
                        .format(depth != 0 ? depth : stencil)
                        .samples(VK10.VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(VK10.VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK10.VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(VK10.VK_ATTACHMENT_LOAD_OP_LOAD)
                        .stencilStoreOp(VK10.VK_ATTACHMENT_STORE_OP_STORE)
                        .initialLayout(VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL)
                        .finalLayout(VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
            }

            VkAttachmentReference.Buffer colorRefs = VkAttachmentReference.calloc(Math.max(colors.length, 1), stack);
            for (int c = 0; c < colors.length; c++) {
                colorRefs.get(c).attachment(c).layout(VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }
            VkAttachmentReference.Buffer depthRef = VkAttachmentReference.calloc(1, stack);
            depthRef.get(0).attachment(hasDepth ? colors.length : VK10.VK_ATTACHMENT_UNUSED)
                    .layout(VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
            subpass.get(0)
                    .pipelineBindPoint(VK10.VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(colors.length)
                    .pColorAttachments(colors.length > 0 ? colorRefs : null)
                    .pDepthStencilAttachment(depthRef.get(0));

            VkRenderPassCreateInfo createInfo = VkRenderPassCreateInfo.calloc(stack)
                    .sType(VK10.VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO)
                    .pAttachments(attachments)
                    .pSubpasses(subpass);

            LongBuffer handle = stack.callocLong(1);
            int result = VK10.vkCreateRenderPass(device, createInfo, null, handle);
            if (result != VK10.VK_SUCCESS) {
                CompatConfig.log("vkCreateRenderPass 失败: " + result);
                return 0L;
            }
            long value = handle.get(0);
            perDevice.put(key, value);
            CompatConfig.log("已创建等价 RenderPass key=" + key + " handle=0x" + Long.toHexString(value));
            return value;
        }
    }
}