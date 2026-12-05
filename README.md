# MeluX

**MeluX** 是一款**仅面向 Windows** 的原生体验多音源音乐桌面客户端，基于 **Kotlin Multiplatform / Compose Desktop（Skiko/Skia）** 与 **自研轻量原生 Windows 音频内核（WASAPI）** 构建。

项目源自 [MeiloX](https://github.com/MeiloX/MeiloX) 与 [Glasmio](https://github.com/NEORUAA/Glasmio) 的视觉语言与多音源生态，保留 **Liquid Glass 液态玻璃光学材质、音频驱动流体封面背景、逐字卡拉 OK 歌词、多音源 `.meisource` 插件生态与 Smart AutoMix**，同时以**清理历史性能债务 + Windows 高分屏 GPU/内存治理**为第一原则进行架构重建。

## 核心技术决策

| 维度 | 决策 |
| --- | --- |
| **目标平台** | **仅 Windows（Windows 10/11 x64，重点优化 Windows 11）**，不承担 macOS/Linux 跨端包袱 |
| **UI 与渲染路线** | **方案 A**：Kotlin Multiplatform + Compose Desktop（Skiko/Skia Direct3D/OpenGL），将 `Glasmio` 抽离为干净的 SkSL 渲染后端 |
| **音频引擎路线** | **方案 2A**：自研轻量原生音频流水线（FFmpeg / Rust Symphonia 解码 + `miniaudio` WASAPI Shared/Exclusive 输出），EQ / 双卡座混音 / 同步频谱下沉原生实时线程 |
| **Windows 原生集成** | WebView2（按音源独立 `userDataFolder`）、Windows SMTC、Windows DPAPI 凭据加密、Win11 无边框标题栏、独立透明悬浮歌词窗、`.msi`/`.exe` 安装包 |
| **工程治理原则** | **分层复用 + 脏核心重写**：复用干净插件/协议/模型/Shader，拒绝照搬巨石文件与 `@Suppress("INVISIBLE_MEMBER")` 越权 hack |
| **仓库策略** | **独立项目仓库**，不污染本地上游参照仓库 `Glasmio` 与 `meilox` 的主线 |

## 文档索引

- **[docs/PLAN.md](docs/PLAN.md)** — MeluX 完整 Windows 专属架构与分阶段实施规划（技术栈收敛、上游边界与分支策略、去屎山重构清单、方案 2A 音频流水线设计、Compose 与 2K/4K GPU 性能治理、开源与字体合规、Phase 0–3 实施路线）
- **[docs/PHASE0_INVENTORY.md](docs/PHASE0_INVENTORY.md)** — Glasmio Skiko 桌面渲染盘点与最小工程改造清单
- **[docs/PHASE1_INVENTORY.md](docs/PHASE1_INVENTORY.md)** — `.meisource` 插件协议、网易云编解码、领域模型与 Room Schema 盘点及 MeluX 落地边界
- **[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)** — 上游致谢、许可证矩阵与非开源资产排除清单
- **[LICENSE](LICENSE)** — GNU General Public License v3.0

## 当前阶段

- **Phase 0（已完成）**：`phase0/glasmio-skiko-poc` 分支交付 `:glasmio-skiko` Skiko 渲染后端与 `:poc-desktop` 验证窗口（Liquid Glass 折射/模糊、单窗口 Overlay Host、2K/4K 治理 HUD）。
- **Phase 1（已完成）**：`feat/phase1-core-source-shell` 已包含 `:melux-core`、`:melux-source` 与 `:melux-windows` 的可浏览客户端、插件运行时及持久化实现；自动化测试与 Windows 实机可浏览版验收均已通过。范围不含播放与下载。验收记录见 [docs/PHASE1_INVENTORY.md](docs/PHASE1_INVENTORY.md)。
- **启动开发版**：在 Windows 开发环境运行 `./gradlew :melux-windows:run`（或 `gradlew.bat :melux-windows:run`）。
- **盘点文档**：[docs/PHASE1_INVENTORY.md](docs/PHASE1_INVENTORY.md) 记录上游插件协议、编解码、领域模型、Room Schema、自动化测试和尚待实机签收的门禁。
- **下一步（Phase 2）**：方案 2A 原生 Windows 音频引擎与沉浸式播放器。
