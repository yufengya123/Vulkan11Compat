# NOTICE

## 关于 `prebuilt/`

`prebuilt/` 目录下包含 170 个 `.class` 文件，包路径为 `net.vulkanmod.*`
（`vulkan/memory`、`vulkan/shader`、`vulkan/queue`、`render/chunk` 等），
来源是 **VulkanMod（作者 xCollateral）在 Minecraft 1.21 上的编译产物**，
在本项目的早期实验阶段被引入，作为编译期 classpath 与少数类的引用目标。

这些文件**不是**本项目的原创代码，本项目也**没有**使用其源码。
它们的存在会导致两个问题：

1. **许可证问题。** VulkanMod 有其自身许可证（请查阅其官方仓库确认条款），
   把它的编译类随本项目一同分发可能不符合其许可要求。
2. **体积问题。** 它们使发布 jar 从约 90 KB 膨胀到约 360 KB，
   其中绝大部分在 Minecraft 26.3 上根本不会被加载。

**公开发布 / 再分发前，建议执行以下清理并重新验证：**

```bash
rm -rf prebuilt/
bash build.sh
# 装入游戏实测：能进世界且帧数不变，即可确认这些类是无用的遗留物
```

清理后 `src/main/java/net/vulkanmod/vulkan/Renderer.java` 与
`src/main/java/org/lwjgl/glfw/GLFW.java` 中的少量引用可能需要一并处理，
其余 40 个源文件不受影响。

## 关于包名

项目代码位于 `net.vulkanmod.compat263` 包下，是早期参照 VulkanMod 工程形态时
的遗留命名。本项目与 VulkanMod 项目**无隶属关系、未获其授权**。
若正式公开发布，建议把包名改为自有命名空间（例如 `io.github.<你的ID>.vk11compat`），
并同步修改 `src/main/resources/vk11compat.mixins.json` 的 `package` 字段。

## 关于第三方依赖

本项目在运行期依赖（不打包）：

- Minecraft 26.3 及其内置渲染后端 `com.mojang.renderpearl`
- Fabric Loader / Sponge Mixin
- LWJGL 3.4.3
- Fabric API（用户自行安装）

以上均属各自权利人所有。
