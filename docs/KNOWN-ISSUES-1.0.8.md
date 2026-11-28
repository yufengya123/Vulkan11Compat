# 已知问题：打开背包/物品栏会崩溃（v1.0.8 未修复）

> 状态：**已定性，未修复。** 维护者已停止在此问题上的迭代，本文件用于把结论完整记录下来，便于以后有人接手时不必重走弯路。

## 现象

- 正常游玩（走路、挖矿、看天、战斗）一切正常，渲染正确，帧率与懒开方案一致。
- **打开背包（按 E）或任何会调用 `GuiItemAtlas.drawToSlot` 的界面后，翻动/拖动物品若干次必崩。**
- 崩溃是原生 SIGSEGV，地址每次完全相同：

```
#  SIGSEGV (0xb) at pc=0x0000007ba98d4a28
#  Problematic frame: C  [libGLES_mali.so+0x6b4a28]

Native frames:
  libGLES_mali.so+0x6b4a28
  org.lwjgl.vulkan.VK12.vkCmdClearAttachments
  com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder.clearColorAndDepthTextures(GpuTexture, Vector4fc, GpuTexture, D, IIIII)V+260
  com.mojang.renderpearl.frontend.FrontendCommandEncoder.clearColorAndDepthTextures(...)V+87
  net.minecraft.client.gui.render.GuiItemAtlas.drawToSlot(IIZLItemStackRenderState;)V+71
```

## 根因（已定性，证据充分）

`vkCmdClearAttachments` **只能在 render pass 内调用**。本项目把 `vkCmdBeginRendering` 降级为 `vkCmdBeginRenderPass`，并把真正的 begin 推迟到 `setPipeline`（“懒开”，这是帧数的来源）。

而 `GuiItemAtlas.drawToSlot` 的路径是**先清 slot 再画物品**：

```
clearColorAndDepthTextures(texture, CLEAR_COLOR, depthTexture, 0, x, y, slot, slot, 0)
```

该方法内部顺序（字节码逐行核实）：

```
createTextureView(color) -> createTextureView(depth)
createRenderPass(descriptor)      // 内部调 vkCmdBeginRenderingKHR，被我们拦下（懒开）
vkCmdClearAttachments(...)        // ← 此时没有真正的 render pass，Mali 直接段错误
submitRenderPass()
```

Mali（`libGLES_mali.so`）对“pass 外清附件”不做任何防御检查，因此是**硬崩溃**而不是校验错误。

## 已验证的结论（都是实测，不是推测）

| 结论 | 证据 |
|---|---|
| 崩溃点固定，8 次以上 pc 完全相同 | `hs_err_pid*.log` |
| 崩溃与“有没有提前开 pass”无关 | v1.0.14 日志：`清屏路径提前开 ok=true 2400x1080 depth=true` 成功 20 次，仍崩在同一地址 |
| 崩溃与“附件格式是否已知”无关 | 同上，`已知格式=1/1`，无任何“提前开失败”记录 |
| 崩溃与“command buffer 是否同一条”无关 | 入口处的编码器 cmd 与提前开时的 cmd 一致 |
| **“每个范围都提前开”（v1.0.3 策略）在背包里不崩** | v1.0.3 实机验证：可反复开关背包、拖动物品，稳定；代价是每帧约 240 次 begin，约 5 ms/帧 |
| “稀疏提前开”（只提前开清屏那一层）**必定崩** | v1.0.11 ~ v1.0.18 共 8 版，pc 全部相同 |

最后一条是本问题的核心矛盾：**同样的 begin 代码，全开不崩，只开清屏那一层却崩**。说明 Mali 驱动不接受的是“稀疏提前开”留下的某种中间状态，而不是 begin 本身。

## 已尝试且失败的方案

| 版本 | 思路 | 结果 |
|---|---|---|
| v1.0.5 | 懒开 + 清屏时补开 pass | 快，但背包崩 |
| v1.0.6/1.0.7 | 等“清屏来证明钩子可用”再启用快模式 | 条件永远不满足，全程慢 |
| v1.0.8 | 修正钩子判定字符串，真正启用懒开 | **快、渲染正确，但背包崩 ← 本版** |
| v1.0.9 | 补开失败时跳过清屏（`ci.cancel`） | 不崩，但 GUI 残留/花屏 |
| v1.0.10 | `Pending` 单槽改栈 | 仍崩；`栈为空` 诊断证明状态记录不可信 |
| v1.0.11 | 按渲染面积动态调节（小范围提前开） | 判据无区分度（世界里也有大量小范围） |
| v1.0.12 | 面积阈值 + 全局 `passOpen` | 渲染错误 + 帧数崩 |
| v1.0.13/1.0.14 | 清屏入口置位，其内部 `createRenderPass` 强制提前开 | `ok=true` 仍崩 |
| v1.0.15/1.0.16 | 加诊断（入口/提前开/保命网/编码器 cmd） | 只用于定性，行为不变 |
| v1.0.17 | 检测到清屏即切“稳定模式”3 秒 | 普通游玩（快捷栏/HUD）也清屏，窗口永不熄灭，等效永久慢模式 |
| v1.0.18 | eager 语义对齐 v1.0.3（格式未知不开、fallback 用默认 37/126） | 仍崩 |

另尝试过 `@Redirect`（`Scanned 0 target(s)`）与 `@Inject(at = INVOKE, target = vkCmdClearAttachments)`（未命中，崩溃栈字节码偏移 `+260` 与 v1.0.8 完全一致可证未插入），因此 Mixin 在该类上只能用 `@At("HEAD")` 做方法级注入。

## 绕不过去的原因

要真正修好只有两条路，都超出当前条件：

1. **在 `@At("HEAD")` 里用九个参数自建 textureView + render pass + framebuffer，自己发 `vkCmdClearAttachments`**。需要正确还原 rect 语义、layer、aspectMask 以及**图像当前 layout**；layout 拿不到（依赖引擎内部 tracker），猜错同样会崩。
2. **让 Mali 能报出具体违反项**。需要 Vulkan validation layer，本机无 root，无法挂载。

## 使用建议

```
日常游玩（快）：Vulkan11Compat-1.0.8.jar    ← 不要打开背包
需要整理物品（稳、慢）：Vulkan11Compat-1.0.3.jar
```

两版可随时互换，无存档风险（模组不改世界数据）。

## 归档

全部版本与源码 tar 包均在本机 `/sdcard/mc/archive/`（含 1.0.3 / 1.0.4 / 1.0.7 / 1.0.8 / 1.0.11~1.0.18 及各阶段 `src-*.tar.gz`）。
