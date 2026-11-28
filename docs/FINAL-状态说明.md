# Vulkan11Compat 收尾说明（2026-11-28）

## 最终版本
- 版本：0.9.9
- 大小：361,153 字节
- md5：998eb05b9f91fc3e52953c3c7b8968ca
- 安装位置：versions/26.3 Fabric 0.20.1/mods/（与 fabric-api-0.167.0+26.3 并存）
- 源码：/root/work/vk11compat（release.sh 一键构建+归档）

## 设备与必须性
- 小米 21091116AC / MT6833P 天玑 810 / Mali-G57 MC2 / Android 13
- 系统 Vulkan 1.1.177（驱动报 1.2.0），无 multiDrawIndirect、无 VK_EXT_multi_draw
- 无本模组时 26.3 无法启动：
  - OpenGL：glGetError mismatch（renderpearl 的 GL 后端要 4.5 级，MobileGlues 只到 4.0）
  - Vulkan：Device missing capabilities（缺 dynamic_rendering / push_descriptor / synchronization2）
- 结论：本模组是 26.3 在此机型唯一可行运行路径

## 实测性能（renderDistance 8 / simulationDistance 5 / ao off）
- 看地形：15~21 fps（draw 约 880/帧）
- 抬头看天：约 45 fps（draw 约 105/帧）

## 瓶颈定量模型
帧时间 ≈ 10.5ms + draw数 × 105µs

| 项 | 耗时 | 占比 |
|---|---|---|
| push（描述符） | 1.3ms | 1.2% |
| begin（render pass） | 5.0ms | 4.6% |
| other（引擎+驱动逐 draw） | 103ms | 94% |

翻译层合计 6.3ms ≈ 6%，描述符缓存分配 0/frame（已全命中）。
上限来源：引擎逐 draw 提交 + Mali Vulkan 驱动每次调用开销；设备无批量提交特性。

## 已排除的方向（避免重复投入）
- Sodium 路线：Sodium 26.x 的设备层要求 VK_EXT_multi_draw 或 multiDrawIndirect（源码判定，本机两者皆无）；26.3 未做实测。26.2 + Sodium 0.9.4（OpenGL/MobileGlues）实测帧数低于本方案
- Vulky Enhanced 0.25.5：同类实现，落点同为 2~3 fps（旧版本），已移除
- MaliTune 0.1.0/0.2.0（独立辅助模组）：管线/scissor 去重收益≈0；indirect 0/frame 说明引擎从不批量提交；redirect 每次 draw 多一层转发 → 净亏，已移除
- MobileGlues 提 GL 版本：仅改版本字符串，功能上限仍是 GLES 3.2，未突破

## 回滚与日常游玩
- 任一新版不合适：cp /sdcard/mc/archive/Vulkan11Compat-0.9.x.jar 到 mods/ 覆盖
- 0.9.1 是首个“画面完全正确”的版本：archive/Vulkan11Compat-0.9.1-WORKING.jar
- 日常更流畅的另一条路：1.21 Fabric + VulkanMod_1.21-0.4.4.jar（已验证可进世界）
- 备用：26.2 Fabric 实例 + Sodium 0.9.4-beta.1（OpenGL/MobileGlues 4.0，可运行但不是最优）
