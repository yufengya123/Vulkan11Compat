# Vulkan11Compat

**让 Minecraft 26.3 在只支持 Vulkan 1.1 的手机 GPU 上真正跑起来。**

作者：bilibili@宇风吖 ｜ 版本：1.0.8 ｜ 许可：MIT ｜ 环境：客户端（Fabric）

> ## ⚠️ 选版必看
>
> 本项目有两个可用的版本轨道，**都不完美**，请按需要选：
>
> | 版本 | 世界帧数 | 打开背包 | 适合 |
> |---|---|---|---|
> | **1.0.8**（性能版） | 高（100+ fps） | ❌ 若干次后必崩 | 日常游玩、不整理物品 |
> | **1.0.3**（稳定版） | 低 | ✅ 不崩、渲染正确 | 整理物品、长时间稳定跑 |
>
> 背包崩溃已彻底定性但**未修复**（1.0.9~1.0.18 共 10 版尝试全部失败），详见 [`docs/KNOWN-ISSUES-1.0.8.md`](docs/KNOWN-ISSUES-1.0.8.md) 与 [`docs/RELEASE-NOTES-1.0.3.md`](docs/RELEASE-NOTES-1.0.3.md)。

---

## 这是什么

Minecraft 26.3 使用了全新的渲染后端（`com.mojang.renderpearl`），它默认要求 Vulkan 1.2 级别特性：

| 要求 | Mali-G57 MC2（本机） |
|---|---|
| `VK_KHR_dynamic_rendering` | ❌ |
| `VK_KHR_push_descriptor` | ❌ |
| `VK_KHR_synchronization2` | ❌ |
| `VK_EXT_multi_draw` / `multiDrawIndirect` | ❌ |
| Vulkan 版本 | 1.1.177（驱动字符串报 1.2.0） |

同时它自带的 OpenGL 后端要求 GL 4.5 级特性，而移动端只有 GLES 3.2（MobileGlues 之类包装层最高报 GL 4.0），也起不来。

裸机（不装任何模组）启动 26.3 的实际结果：

```
- Tried OpenGL: glGetError mismatch
- Tried Vulkan: Device missing capabilities
```

**两个后端全部失败，游戏无法进入。**

Vulkan11Compat 做的事：不改游戏资源、不改世界逻辑，**只在这两个地方动手**——

1. 启动阶段把后端的尝试顺序从 `[OpenGL, Vulkan]` 改成 `[Vulkan, OpenGL]`；
2. 在 Vulkan 后端内部补齐 26.3 依赖、但 Vulkan 1.1 驱动没有的那几个特性（用模拟实现替代）。

所以在 26.3 这条版本线上，它**不是加速器，而是入场券**：没有它进不去，有它才谈帧数。

## 原理概要

| 模块 | 做法 |
|---|---|
| 后端选择 | `GraphicsApiHijackMixin` 在 `PreferredGraphicsApi.getBackendsToTry()` 返回处重排数组，Vulkan 优先；Vulkan 初始化失败时仍会自动回落 OpenGL，不破坏原版行为 |
| 动态渲染模拟 | `DynamicRenderingEmu`：把 `vkCmdBeginRendering` 之类的调用翻译成 render pass + framebuffer 的传统路径 |
| render pass 帧缓冲模拟 | `BeginRenderingEmu`：为每个渲染目标组合缓存 framebuffer，自动处理 load/store op 与附件布局转换 |
| push descriptor 模拟 | `PushDescriptorEmu`：把 push descriptor 写入转成描述符集更新，配合分块池（2048/4096）与零装箱缓存，实测每帧分配 = 0 |
| 启动两阶段同步 | `Stage0` / `Stage1`：在 GL 上下文与 Vulkan 实例生命周期之间做时序对齐，避免早期窗口与 swapchain 竞争 |
| 能力伪装 | `spoofApiVersion`：只对游戏侧能力查询报告可用特性，不伪造驱动行为，避免驱动侧未定义状态 |

全部实现集中在 `net.vulkanmod.compat263` 包（43 个 java 文件，约 3,900 行），mixin 只触碰两个目标：

- `net.minecraft.client.PreferredGraphicsApi`（1 个方法）
- `com.mojang.renderpearl.backend.vulkan.*`（25 个类）

**完全不碰**世界逻辑、区块存储、网络、GUI、实体、声音、资源加载，因此与绝大多数功能类模组不冲突。

## 实测数据（小米 21091116AC）

设备：MT6833P 天玑 810 / Mali-G57 MC2 / Android 13 / Vulkan 1.1.177 / 8GB

| 场景 | 帧数 | 每帧 draw 数 |
|---|---|---|
| 8 区块，看地形 | 15 ~ 21 fps | 约 880 |
| 抬头看天 | 约 45 fps | 约 105 |

帧耗时拟合模型：

```
帧时间 ≈ 10.5 ms + draw数 × 105 µs
```

分段统计（每帧）：

```
push descriptor  1.3 ms (1.2%)
begin rendering  5.0 ms (4.6%)
其他            103  ms (94%)
翻译层合计       6.3 ms (约 6%)
描述符分配      0 / frame
```

**结论：瓶颈在「引擎逐 draw 提交 + Mali Vulkan 驱动入口校验」上，不在填充率，也不在翻译层。** 因此分辨率缩放的预期收益极低，这不是没优化，是这条路的物理上限。

## 安装

### 依赖

- Minecraft **26.3**（Fabric）
- Fabric Loader **0.20.1+**
- Fabric API（对应 26.3 的版本，例如 `fabric-api-0.167.0+26.3`）
- Java **21+**

### 步骤

1. 把 `Vulkan11Compat-1.0.jar` 放进 `.minecraft/mods/`
2. 同目录放 Fabric API
3. 启动游戏

可选：在 `config/vk11compat.properties` 调整行为（文件不存在时使用默认值，一般不需要动）：

```properties
stage0=false          # 启动阶段0同步
stage1=false          # 启动阶段1同步
earlyWindow=false     # 早期窗口处理
hijackGlBackend=true  # 强制 Vulkan 优先（核心开关）
forceBackend=true     # 强制指定后端
allowVulkan11=true    # 允许在 Vulkan 1.1 上运行
legacyFeatureSet=true # 启用特性模拟
spoofApiVersion=true  # 伪装能力查询返回值
logCapabilities=false # 打印设备能力（排错用）
```

## 构建

本仓库没有使用 Gradle，而是直接 `javac` + `jar`。原因：需要拿 26.3 的实际运行 jar、Fabric Loader、Sponge Mixin、LWJGL 3.4.3 作为编译 classpath，Gradle 的依赖解析对这套「本地已安装游戏」的场景反而累赘。

```bash
export VK_JDK_HOME=/path/to/jdk-25          # 必须是 JDK 25（class 版本 JAVA_25）
export VK_MC_JAR=/path/to/26.3 Fabric 0.20.1.jar
export VK_MIXIN_JAR=/path/to/sponge-mixin-0.17.5+mixin.0.8.7.jar
export VK_LOADER_JAR=/path/to/fabric-loader-0.20.1.jar
export VK_LIBS_DIR=/path/to/.minecraft/libraries      # 整个目录，脚本会拼成 classpath
export VK_LWJGL_DIR=/path/to/lwjgl                    # 需含 lwjgl-3.4.3.jar / lwjgl-vulkan-3.4.3.jar / slf4j-api-2.0.16.jar
bash build.sh
```

产物：`build-out/Vulkan11Compat-0.1.0.jar`（文件名由 `release.sh` 重命名，见下）

发布版脚本：

```bash
bash release.sh 1.0 "本次改动说明"
```

会编译 → 复制到 `dist/` → 打印字节数与 md5 → 追加 `CHANGELOG.md`。

> `prebuilt/` 目录说明：内含早期实验遗留的 VulkanMod 1.21 编译类（170 个 `.class`），构建时会被一并打包，供少数几个类引用。**公开发布前建议删除该目录并重新编译验证**；详见 `NOTICE.md`。

## 兼容性

| 类型 | 代表模组 | 结论 |
|---|---|---|
| 同样接管渲染后端 | Sodium 26.x / Vulky / Iris | ❌ 冲突，二者只能取一 |
| 管线钩子 | ImmediatelyFast / EntityCulling | ⚠️ 需实测，可能出现 mixin 注入失败 |
| 逻辑优化 | Lithium / C2ME / Krypton | ✅ 可用，已装 Lithium 0.26.4 使用 |
| 内存优化 | FerriteCore | ✅ 可用，且对本模组有利（见下） |
| 光影 / shader pack | — | ❌ 不支持，本模组不是渲染管线替换 |

## 已知限制

1. **描述符池不回收。** 为规避 in-flight reset 引起的段错误，`PushDescriptorEmu` 彻底停用了池回收，长时间运行内存会持续增长。FerriteCore 只能削减其他部分的开销。
2. **性能天花板由结构决定。** 引擎抽象层 + 翻译层双层结构，在无批量提交能力的 GPU 上，逐 draw 提交成本无法消除。
3. **Sodium 26.3 未实测。** 从源码看，Sodium 26.x 的 `DrawBackend` 只在支持 `multiDrawIndirect` 或 `VK_EXT_multi_draw` 时启用 Vulkan 后端，本机两者皆无，因此判断不兼容；但这是源码判定，**没有在 26.3 上实际跑过**。26.2 + Sodium 0.9.4 是实测过的，帧数低于本方案。
4. **包名遗留。** 代码位于 `net.vulkanmod.compat263` 下，是早期以 VulkanMod 工程形态为参照时的遗留命名，与本项目无隶属关系。分发前建议改名。
5. **仅在一台设备上验证。** Mali-G57 / 天玑 810。其他 Vulkan 1.1 设备可能需要调整配置，属未验证区域。

## 借鉴与致谢

本项目的**思路**来自以下项目，**未复制其任何代码**：

- **VulkanMod** —— 工程形态与「GL 换 Vulkan」的整体思路（其 1.21 的 blaze3d 层代码对 26.3 不可用）
- **Vulky Enhanced** —— 描述符池分块策略、帧耗时分段统计法（仅通过 `javap` / `strings` 研究，无源码）
- **Sodium** —— 多绘 / 合批可行性判定的参照
- **MobileGlues** —— 仅用于环境判定（`customGLVersion`、multidraw 顺序）

三个模拟器（动态渲染 / render pass 帧缓冲 / push descriptor）、启动两阶段同步、零装箱描述符缓存均为自研。

## 许可与声明

- 代码以 **MIT** 许可发布，见 `LICENSE`。
- 本项目为**非官方**第三方模组，与 Mojang Studios、Microsoft、FabricMC 均无关联，未获其背书。
- 不包含任何 Minecraft 代码或资源，使用时需自备正版游戏。
- 按「现状」提供，不保证在任意设备上可用；因使用本模组造成的存档损坏、设备异常等风险由使用者自行承担（建议先备份存档）。

## 版本记录

见 `CHANGELOG.md`；收尾阶段的技术判断与死路清单见 `docs/FINAL-状态说明.md`。
