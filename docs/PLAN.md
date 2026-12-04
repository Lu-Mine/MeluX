# MeluX — Windows 专属桌面端架构与实施规划

> **状态**：已立项（规划定稿）  
> **目标平台**：仅 Windows（Windows 10/11 x64，重点适配 Windows 11）  
> **技术路线**：方案 A（Kotlin Multiplatform / Compose Desktop Skiko）+ 方案 2A（自研轻量原生 Windows 音频流水线）  
> **上游参考基线**：`MeiloX` `main@9d997800`（GPL-3.0） / `Glasmio` `main@64b2d00`（Apache-2.0）

---

## 1. 立项目标与核心决策

MeluX 的目标不是把 Android 版 `MeiloX` 原封不动地套壳搬到桌面，而是在**完整保留核心功能与 Liquid Glass 视觉质感**的前提下，**彻底清理历史性能债务、去掉非 Windows 跨端包袱**，打造一款真正符合 Windows 桌面交互与功耗预期的原生体验多音源音乐客户端。

### 已确认的四大架构决策

1. **仅做 Windows（收敛复杂度）**：
   - 放弃 macOS / Linux 跨端适配包袱，所有系统级能力直接对接 Windows 原生 API（WebView2 / SMTC / WASAPI / DPAPI / Win11 DWM 无边框窗口 / `.msi` & `.exe` 安装包）。
2. **UI 与渲染走方案 A（KMP + Compose Desktop / Skiko）**：
   - `Glasmio` 与流体背景全部基于 AGSL Shader，无 OpenGL/Vulkan/EGL 生产代码；Compose Desktop 底层 Skia 的 **SkSL** 与之同源，可实现 **95%+ 视觉还原**。
   - 大量核心生态库已支持 JVM/Desktop（`quickjs-kt`、`accompanist-lyrics-core/ui`、`coil3`、`Room 2.8`、`DataStore`、`Navigation 3`、`miuix`、`kyant0:capsule/shapes`、`jaudiotagger`、`zstd-jni`）。
3. **音频引擎走方案 2A（自研轻量原生音频流水线）**：
   - 采用 **FFmpeg（或 Rust Symphonia）解码 + `miniaudio` WASAPI 输出**，将 10 段 EQ、双卡座 AutoMix 混音、同步 PCM 频谱采样全部下沉至原生实时音频线程，直接支持 **WASAPI Shared 与 Exclusive 独占直通**，避免双 `libmpv` 黑盒拼凑的同步与 hack 问题。
4. **独立项目与清屎山原则**：
   - 在 `E:\AgentProjects\MeluX` 独立立项并同步至 GitHub，**绝不污染** `E:\AgentProjects\_External\MeiloX` 下 `Glasmio` 与 `meilox` 的上游主线与远端。
   - 采用 **「分层复用 + 脏核心重写」** 策略，将 Compose 重组隔离与 2K/4K GPU 性能治理作为 Day 1 架构红线。

---

## 2. 仓库边界、模块拓扑与分支策略

### 2.1 上游隔离边界（严禁污染上游主线）

| 仓库路径 | 远端 | 角色与规则 |
| --- | --- | --- |
| `E:\AgentProjects\_External\MeiloX\Glasmio` | `origin` (NEORUAA/Glasmio), `nas` | **只读上游参照**（基线 `64b2d00`）。不修改其 `main` 分支与远端；所需光学 Shader 与基础组件以洁净方式迁入 MeluX 的 `:glasmio-skiko` 模块，保留原 Apache-2.0 版权头与变更记录。 |
| `E:\AgentProjects\_External\MeiloX\meilox` | `origin` (MeiloX/MeiloX), `nas` | **只读上游参照**（基线 `9d997800`）。不修改其 `main` 分支与远端；仅洁净复用协议、模型、插件体系与算法，巨石文件与 Android 胶水在 MeluX 中全部重写或裁剪。 |
| `E:\AgentProjects\MeluX` | `origin` (`Lu-Mine/MeluX`) | **MeluX 主开发仓库**，独立维护构建体系、文档、Skiko 渲染后端、原生 Windows 音频引擎与桌面端应用层。 |

### 2.2 MeluX 分支模型

- `main`：受保护主干，仅合入通过验收门禁的阶段里程碑与规划文档。
- `phase0/glasmio-skiko-poc`：Phase 0 渲染 PoC 独立分支，专门验证 Skiko Liquid Glass 还原度、单窗口 Overlay 架构与 2K/4K GPU 占用。
- `feat/<scope>`、`refactor/<scope>`、`fix/<scope>`：按模块/阶段切出的短生命周期开发分支，保持小步语义化提交，验收后合回 `main`。

### 2.3 目标模块拓扑

```text
E:\AgentProjects\MeluX\
├── docs/                        # 架构规划、性能基线、重构审计文档
├── glasmio-skiko/               # 洁净重构的 Glasmio Skiko 桌面渲染与组件库（无 Android 依赖）
│   ├── glasmio-core/            # 弹簧物理、几何形状、主题 Token
│   ├── glasmio-glass/           # SkSL Shader（13-tap Mip / CASDF 折射 / FP16 液态菜单）+ OverlayHost
│   ├── glasmio-icons/           # 矢量图标解析抽象 + 可选本机字体渲染（零内置 Apple 字体）
│   └── glasmio-ui/              # 桌面端适配的液态按钮、侧边栏、菜单、Sheet、滑块
├── melux-core/                  # 领域模型、Room 2.8 KMP (BundledSQLite)、DataStore、通用工具
├── melux-source/                # 多音源协议、JVM QuickJS 沙盒、Netease/QQ 纯 JVM 编解码、插件市场
├── melux-playback/              # DeckAudioEngine 接口、QueueSnapshot 状态机、AutoMix、BeatNet 调度、歌词仓库
├── melux-audio-native/          # 方案 2A 原生 Windows 音频引擎（C++/Rust + miniaudio WASAPI + BeatNet JNI）
├── melux-ui/                    # Compose 共享业务页面、流体封面渲染、逐字歌词 UI、队列与播放器视图
└── melux-windows/               # Windows 宿主壳：Win11 无边框窗口、WebView2、SMTC、DPAPI、托盘、悬浮歌词窗、打包
```

---

## 3. 仅 Windows 技术栈收敛

放弃跨端兼容后，全栈技术选型直接收敛到 Windows 最佳实践：

| 子系统 | MeiloX（Android 现状） | MeluX（Windows 专属方案） | 收敛收益 |
| --- | --- | --- | --- |
| **UI 框架与渲染** | Jetpack Compose + Android AGSL `RuntimeShader`/`RenderEffect` | Compose Multiplatform Desktop + **Skiko/Skia**（D3D12/OpenGL）`RuntimeEffect`/`ImageFilter` | 同源 SkSL，95%+ 视觉还原，无 Android API 碎片化 |
| **音频引擎** | Media3 (81 文件) + Oboe + `ModeAudioSink` / `UsbBitPerfectAudioSink` | **方案 2A**：FFmpeg/Symphonia + **`miniaudio` WASAPI（Shared + Exclusive 独占）** | 一条直通原生音频链，同时满足 EQ、AutoMix、频谱与 Hi-Fi 独占输出 |
| **Web 登录 / 验证码宿主** | `androidx.webkit` 多 Profile | **Windows 原生 WebView2**（按音源分配独立 `userDataFolder` 隔离 Cookie/Storage） | 复用 Windows 系统内置运行时，避免 JCEF 带来 +180MB 包体积膨胀 |
| **系统媒体控制** | `MediaSession` + 通知栏 | **Windows SMTC**（`SystemMediaTransportControls`） | 原生支持 Win11 任务栏/锁屏/音量浮层媒体卡片与键盘/耳机多媒体键 |
| **凭据安全存储** | `AndroidKeyStore`（`PluginSecretStore.kt`, 76 LOC） | **Windows DPAPI**（`CryptProtectData` / `CryptUnprotectData`） | 与当前 Windows 登录用户绑定加密，零外部钥匙串依赖 |
| **依赖注入** | Hilt（55 文件，仅 2 个 `@Module`） | **Koin**（或轻量显式容器）+ CMP `lifecycle-viewmodel-compose` | 摆脱 kapt/Android 编译耦合，编译速度显著提升 |
| **持久化与配置** | Room v20 + DataStore | **Room 2.8 KMP + `BundledSQLiteDriver`** + DataStore（存 `%LOCALAPPDATA%\MeluX`） | 沿用现有 14 实体 / 11 DAO 领域设计，数据落盘清晰可迁移 |
| **多音源脚本沙盒** | Android AIDL + `isolatedProcess` QuickJS | **`quickjs-kt` JVM**（独立看门狗线程池，进阶阶段可切轻量 stdio 子进程），保留 32 MiB 堆上限与 3s 超时强杀 | 现有 `.meisource` 插件零修改直接兼容 |
| **网易云登录策略** | 含 8 个 ARM64 专有 `.so`（仅手机密码/短信登录依赖） | **100% 纯 JVM 协议**：主推**网页扫码登录 + WebView2 登录 + Cookie 导入** | 彻底甩掉 ARM64 `.so` 依赖，曲库/搜索/歌单/播放/云盘/评论全功能保留 |
| **窗口与桌面交互** | `MainActivity` + 画中画歌词 | **Win11 无边框标题栏**（支持 DWM 拖拽与 Snap Layouts 悬停）+ **独立透明置顶悬浮歌词窗**（支持 `WS_EX_TRANSPARENT` 鼠标穿透）+ 系统托盘 + 全局快捷键 + 右键液态菜单 + 文件/插件拖放 | 完整原生 Windows 桌面体验 |
| **本地曲库 & 下载** | `MediaStore` + `WorkManager` | 文件夹扫描与 `WatchService` 监控 + `jaudiotagger`；协程并发下载队列 | 摆脱 Android 存储权限与后台限制 |
| **内置 AI 集成** | `mcp/`（~1.2k LOC，纯 `ServerSocket`） | **保留并增强**本地 MCP Server | Windows 桌面端天然适配本地 AI 客户端控制播放与歌单 |
| **分发与自动更新** | APK | Compose `packageDistribution` / `jpackage` 输出 **`.msi` / `.exe`**（内置精简 JRE，目标 60–100 MB）+ `VersionUpdateChecker` | 双击即装即用，无需用户预装 Java |

---

## 4. 「去屎山」重构与裁剪清单

`meilox` 历经长期迭代积累了大量巨石类、跨层状态耦合、越权反射/内部访问与 Android 历史胶水。MeluX 严格执行 **「三分类准入制」**：

### 4.1 洁净复用层（核查后迁移）

- **多音源体系**：`.meisource` 插件协议、`NeteaseWireCodec`、`NcblCodec`（+ `zstd-jni`）、`SourceErrorCode` 与插件管理器核心逻辑。
- **领域模型与存储 Schema**：核心数据实体、歌曲/歌单/专辑模型、Room 表结构与必要迁移逻辑。
- **歌词与算法**：`amll-ttml-db` 解析、`accompanist-lyrics-core/ui`（锁定 `0.4.5` + `1.0.19` 兼容 ABI）、`TenBandEqualizer` 滤波参数、`PcmSpectrumAnalyzer` 三频段算法、`beatnet_native.cpp`（141 行纯标准 C++17 Conv1D+LSTM）。
- **视觉数学与核心 Shader**：`Glasmio` 13-tap Mip 金字塔模糊、CASDF 光学折射、高光、控制透镜、`liquid_menu_sdf.cpp`（自带 `__SSE2__` 优化与 Kotlin 回退）、`MeshGradientRenderer` / `ShaderSource` 流体着色器。

### 4.2 强制拆解重写的巨石文件与越权 Hack（禁止照搬）

| 上游文件 | 现状规模 | 核心性能/架构病灶 | MeluX 重建方案 |
| --- | :---: | --- | --- |
| `playback/MusicService.kt` | **2,037 LOC** | 服务生命周期、Media3 封装、队列事件、通知栏、OEM 歌词桥、定时关闭、音频焦点全部揉在一起 | 拆解为单一职责组件：`PlaybackCoordinator`、`PlaybackStateStore`、`SmtcWindowsBridge`、`SleepTimerController`、`HistoryScrobbler` |
| `playback/PlaybackQueueManager.kt` | **1,656 LOC** | 可变集合与 UI 状态纠缠，队列变更、随机模式、私人 FM、持久化与自动缓存混写 | 重写为不可变 `QueueSnapshot` 单向数据流状态机 + 独立 `PlayOrderStrategy` + 异步 `QueuePersistenceStore` |
| `MainActivity.kt` | **1,921 LOC** | 顶层 Activity 承担窗口、主题、导航、弹窗、权限、深度链接、播放器容器等全部职责，极易触发根级重组 | 拆分为薄壳 `MeluXWindowHost`（仅管 Win11 窗口与托盘）+ `AppRootScaffold` + `GlobalShortcutRouter` + `FileDropHandler` |
| `ui/component/player/component/applemusic/PlayerQueuePage.kt` | **2,130 LOC** | 单文件超长 Composable，拖拽、状态推导、列表项与播放高频进度混合，重组范围失控 | 拆分为独立 `QueueListView`、`QueueRowItem`（稳定 `Immutable` 数据 + 精确 `key`）、外置拖拽控制器与懒加载封面 |
| `ui/component/sheet/PlayerSheetGlassMorphRenderer.kt` | **1,022 LOC** | 含 `@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")`，越权侵入 `glasmio-glass` 内部类与 Android `RuntimeShader` | **彻底废除**；在 `glasmio-skiko` 中设计正规公开 `GlassMorphSurface` 与 `GlasmioOverlayHost` API，禁止任何 `INVISIBLE_MEMBER` 抑制 |

### 4.3 直接砍除的 Android 历史包袱

- **OEM 歌词桥全家桶**：`ColorOsLyricsPublisher.kt`、`FlymeLyricsNotificationProvider.kt`、`FlymeStatusBarLyricsPublisher.kt`、`SuperLyricPublisher.kt`、`SystemLyricsBridge.kt`、`SystemLyricTimeline.kt`。
- **Android 音频与后台胶水**：`ModeAudioSink.kt`、`UsbBitPerfectAudioSink.kt`、`UsbAudioOutput.kt`、`DownloadWorker.kt`、`NotificationControls.kt`、`FloatingLyricsPip.kt`。
- **仅移动端模块**：32 个桌面小组件、CameraX/MLKit 扫码、网易云 8 个 ARM64 `.so` 桥接。

---

## 5. 方案 2A：Windows 原生音频流水线设计

### 5.1 架构拓扑与实时线程边界

```mermaid
flowchart LR
    Src["HTTP Range Disk Cache / Local File"] --> Dec["Native Decoder Thread<br/>(FFmpeg or Rust Symphonia)"]
    Dec -->|"Lock-Free SPSC Ring Buffer"| Mix["Real-Time Audio Callback (miniaudio)<br/>Dual-Deck A/B Mixer + AutoMix Crossfade"]
    Mix --> Eq["10-Band Biquad EQ + Gain / Limiter"]
    Eq --> Out["WASAPI Output<br/>(Shared / Exclusive Bit-Perfect)"]
    Eq -.->|"Lock-Free Tap (Zero-Alloc)"| Spec["Atomic 3-Band Energy & FFT Accumulator"]
    Spec -.->|"Polled at 30/60Hz (Read-Only Snapshot)"| UI["Compose Leaf Canvas<br/>(Fluid Background & Beat Meter)"]
    Src -.->|"Offline Pre-Decode"| BN["BeatNet C++17 JNI<br/>(BPM / Downbeat / Cue Points)"]
```

### 5.2 核心设计约束

1. **实时音频回调零阻塞、零分配**：
   - `miniaudio` WASAPI 回调线程内严禁做堆分配、锁竞争、文件 IO 或 JNI 回调。
   - 解码线程将浮点 PCM（f32 interleaved）推入无锁 SPSC 环形缓冲（借鉴并洁净重写原 `native_audio_output.cpp` 的环形缓冲思路）；音频回调仅消费环形缓冲完成双卡座混音与 10 段 EQ。
2. **双卡座（Deck A / Deck B）与 Smart AutoMix**：
   - 原生层维护两个独立解码通道（Active Deck + Preload Deck），支持无缝切歌（Gapless）与基于 BeatNet 节拍点的毫秒级交叉淡入淡出（Crossfade / Tempo Match）。
   - BeatNet 离线节拍分析直接复用同一原生解码器输出 22.05kHz Mono PCM 给 `beatnet_native.cpp`（彻底替代 Android `MediaCodec`）。
3. **WASAPI Shared 与 Exclusive 双模式**：
   - **Shared 模式（默认）**：自动重采样至 Windows 系统混音采样率，兼容多应用同时发声与系统音量。
   - **Exclusive 独占模式（Hi-Fi 直通）**：按音频源采样率/位深直通 DAC（可自动绕过 EQ 或走 32-bit float 高精度 EQ），并在切歌或失焦策略下优雅释放设备，避免卡死系统音频。
4. **解码器实现选型（C++ FFmpeg vs Rust Symphonia）**：
   - **首选 C++20（FFmpeg `libavformat`/`libavcodec` + `miniaudio` + 现有 `beatnet_native.cpp`）**：可与现成 C++17 的 `beatnet_native.cpp`、`liquid_menu_sdf.cpp` 共用一套 CMake/MSVC 工具链，全格式覆盖（FLAC/ALAC/MP3/AAC/OGG/Opus/M4A/WAV/DSD）无短板；若仅打包 LGPL 配置的 FFmpeg 动态库，许可证边界也完全清晰。
   - **备选 Rust（`symphonia` + `miniaudio`/WASAPI）**：内存安全极佳，但对部分冷门容器/AAC 变种需额外校验，且需维护 Rust + C++ 双原生构建链。
   - **结论**：Phase 2 默认采用 **CMake + C++20（FFmpeg LGPL + `miniaudio` + `beatnet_native.cpp`）** 统一构建单一 `melux_audio.dll`。
5. **Kotlin 侧抽象契约（`DeckAudioEngine`）**：
   - 向上层仅暴露极简命令接口：`loadDeck(deckId, handle)`、`play/pause/seek`、`crossfadeTo(deckId, durationMs, curve)`、`setEqBands(gainsDb)`、`setWasapiMode(shared/exclusive, deviceId)`、`readTelemetry(outProgress, outSpectrumSnapshot)`。
6. **HTTP Range 磁盘缓存**：
   - 在 `melux-playback` 中以 ~300 行纯 JVM 代码实现遵守 `AudioHandle` 鉴权头与 `NO_STORE` 策略的 Range 分块 LRU 缓存，支持本地回环代理或自定义 FFmpeg `AVIOContext` 回调直读。

---

## 6. Compose 重组与 Windows 2K/4K GPU 性能治理（Day 1 红线）

桌面端窗口面积通常是手机的 4–8 倍（2560×1440 / 3840×2160），且常驻前台或后台数小时。**以下规则必须在第一天写入编码规范并在每个阶段实测验收**：

### 6.1 Compose 状态与重组隔离铁律

1. **严禁高频状态上浮**：
   - 播放进度 `positionMs`、歌词逐字进度、频谱能量 `SpectrumSnapshot` **绝对禁止**在页面级/容器级 Composable 中 `collectAsState()`。
   - 所有高频状态必须下沉至**叶子节点**，通过 Lambda 提供者（`progressProvider: () -> Float`）在 `Modifier.drawWithCache` / `Modifier.drawBehind` / `Modifier.graphicsLayer` 的绘制阶段读取，做到**仅重绘（Draw）、零重组（Recomposition）**。
2. **原生频谱降频只读快照**：
   - 原生音频引擎不在每帧推送 Kotlin 对象，而是维护一块复用的原子结构体/Direct `ByteBuffer`；UI 侧在开启全屏播放器时才以 **30Hz 或 60Hz** 拉取只读快照，关闭全屏播放器时完全停止拉取。
3. **列表与图片稳定性**：
   - 所有列表 UI Model 强制使用不可变类（`@Immutable`），所有 `LazyColumn` / `LazyVerticalGrid` 必须提供稳定 `key` 与 `contentType`。
   - Coil 3 磁盘与内存缓存按 Windows 桌面窗口尺寸设置合理解码上限，避免把 3000×3000 原图直接解码进 64dp 缩略图。

### 6.2 Windows 2K/4K 渲染与 GPU 功耗治理

1. **单窗口内 Overlay Host（`GlasmioOverlayHost`）**：
   - Compose Desktop 中独立的 OS `Dialog`/`Popup` 拥有各自独立的 Skia `DirectContext`，跨上下文无法直接采样主窗口 `LayerBackdrop`。
   - 所有 Sheet、Alert、液态下拉菜单、悬浮搜索均统一渲染在主窗口内部的 `GlasmioOverlayHost` 层，既保证 Liquid Glass 100% 实时背景折射，又消除多原生窗口合成开销。
2. **流体封面背景低分辨率离屏渲染**：
   - `MeshGradientRenderer` 流体背景本质上是低频色彩渐变，**强制锁定低分辨率离屏 Surface**（如 `320×180` ~ `480×270`，与窗口物理分辨率解耦），渲染完成后由 GPU 双线性/Bicubic 放大铺满窗口。
   - 在 4K（3840×2160）全屏下，着色器像素计算量可减少 **64 倍**，视觉观感与全分辨率几乎无差别。
3. **静止帧缓存与按需重采样**：
   - `Glasmio` 13-tap Mip 金字塔模糊引入脏标记机制：当背景内容未滚动、无动画且封面未切换时，直接复用上一帧模糊结果，避免桌面静止浏览时显卡持续满载重采样。
4. **窗口生命周期自动降频与休眠**：
   - **窗口前台 + 播放中**：正常 60/120fps（跟随显示器刷新率）。
   - **窗口失焦（后台可见）**：流体背景与非关键动效降频至 15–20fps 或平滑冻结至静态帧。
   - **播放暂停**：流体背景经过 1.5s 阻尼衰减后停止帧调度。
   - **最小化 / 隐藏至系统托盘**：彻底挂起全部 Compose 动画时钟、Shader 与频谱拉取，GPU 占用归零。

### 6.3 量化性能红线（SLO）

| 场景（2K / 4K 窗口，中端独显或核显） | GPU 占用目标 | CPU 占用目标 | 内存目标 |
| --- | :---: | :---: | :---: |
| 最小化至托盘后台播放 | **~0%** | **< 1.5%** | 120–220 MB |
| 前台静止浏览歌单/首页（含 Liquid Glass 侧边栏） | **< 3–5%** | **< 2%** | 150–300 MB |
| 全屏播放器（低分辨率流体背景 + 逐字歌词 + 频谱） | **< 12–18%** | **< 5%** | 200–350 MB |
| 滚动长歌单 / 打开液态菜单 / 切换全屏播放器 | 稳定 60/120fps，无明显掉帧 | — | — |

---

## 7. 开源合规与非开源资产解耦

1. **许可证体系**：
   - `MeluX` 整体采用 **GPL-3.0**（承接 `MeiloX` 传染性条款）；`Glasmio`（Apache-2.0）与 GPL-3.0 兼容，迁移代码均保留原版权头与修改声明并在 `THIRD_PARTY_NOTICES.md` 列明。
   - `miniaudio` 为 MIT-0 / Public Domain；FFmpeg 仅采用 LGPL-2.1+ 编译配置（不启用非自由编码器）。
2. **禁止再分发 Apple 专有资产**：
   - `sf_pro.ttf`（21.2 MB）、SF Symbols 字体文件、Glasmio 中提取的 Apple Tapback WebP / Listening-mode PNG / iOS Figma 壁纸 **严禁进入 Git 仓库与构建产物**（已在 `.gitignore` 中硬性拦截）。
   - 字体层抽象为 `MeluXTypographyProvider`：默认使用 Windows 原生 **Segoe UI Variable + Microsoft YaHei UI**（或打包开源 **Inter + Noto Sans SC**），可选支持用户在设置中自行指定本机已安装的本地字体。
   - 图标层抽象为 `MeluXIconResolver`：保留 SF Symbol 语义名称索引，默认映射至开源矢量图标集（Lucide / Phosphor / Material Rounded）。

---

## 8. 开发工具链与分阶段实施路线图

### 8.1 本地构建环境前提

- **已就绪**：Microsoft OpenJDK 25.0.5.1 LTS（满足 Phase 0–1 Gradle / Kotlin / Compose Desktop 开发，Gradle Toolchain 可按需自动拉取 JDK 21/25）。
- **Phase 2 前需补齐**：Visual Studio Build Tools（MSVC x64 + Windows SDK，提供 WASAPI / WebView2 / WinRT 头文件）+ CMake + Ninja（以及预编译 LGPL FFmpeg Windows x64 SDK）。

### 8.2 分阶段实施计划与验收门禁

#### Phase 0：Glasmio Skiko 桌面渲染 PoC（1–2 周）—— 消除最大视觉与性能风险
- **分支**：`phase0/glasmio-skiko-poc`
- **交付物**：
  - 搭建 MeluX 根 Gradle 工程与 `:glasmio-skiko` 模块。
  - 完成 AGSL → SkSL 适配：`RuntimeEffect` / `RuntimeShaderBuilder` / `ImageFilter`；替换 `toLinearSrgb`/`fromLinearSrgb`（2 文件）；替换 `RenderNode`（2 文件）；FP16 `RGBA_F16` 液态菜单 SDF 纹理；`liquid_menu_sdf.cpp`（先走纯 Kotlin 回退或编译 x64 SSE2 DLL）。
  - 落地单窗口 **`GlasmioOverlayHost`**，承载 Sheet / Alert / 液态菜单。
  - 实现开源字体 + 矢量图标 `MeluXIconResolver`，搭建桌面版 Sample 验证窗口（含模拟 2K/4K 窗口、静止帧缓存与失焦降频开关）。
- **验收门禁（Go/No-Go）**：
  - 肉眼对比 Android 版：Liquid Glass 13-tap 模糊、CASDF 光学折射、高光、控制透镜、侧边栏镜像模糊与液态菜单形变达到 **95%+ 还原**。
  - 在 2K/4K 窗口下跑出真实 GPU/CPU 监控数据，确认满足第 6.3 节红线。

#### Phase 1：洁净架构骨架与“可浏览版”（2–3 周）
- **交付物**：
  - 落地 `:melux-core`（Room 2.8 KMP + `BundledSQLiteDriver`、DataStore、Koin DI、Compose Resources）。
  - 落地 `:melux-source`：`quickjs-kt` JVM 沙盒（32 MiB 堆上限 + 3s 看门狗）、网易云纯 JVM 协议（`NeteaseWireCodec` / `NcblCodec`）、`.meisource` 插件加载与导入。
  - 落地 Win11 无边框标题栏窗口（`:melux-windows`）与核心浏览页面（侧边栏、首页、发现、搜索、歌单、专辑、歌手、设置），先接通**二维码登录 + Cookie 导入**。
  - 按第 4.2 节规范重写 `MainActivity` 等效窗口宿主，确保零巨石文件、零 `INVISIBLE_MEMBER`。
- **验收门禁**：
  - Windows 桌面窗口秒级启动，可加载 `netease.meisource` 与第三方 `.meisource` 插件，扫码/Cookie 登录成功并流畅浏览全部目录页。

#### Phase 2：方案 2A 原生 Windows 音频引擎与沉浸式播放器（3–4 周）
- **交付物**：
  - 落地 `:melux-audio-native`：CMake 构建 `melux_audio.dll`（FFmpeg LGPL 解码 + 无锁 SPSC 缓冲 + 双卡座混音 + 10 段 Biquad EQ + `miniaudio` WASAPI Shared/Exclusive 输出 + `beatnet_native.cpp` JNI + 30/60Hz 降频频谱快照）。
  - 落地 `:melux-playback`：重写 `PlaybackCoordinator`、`QueueSnapshot` 状态机、AutoMix 控制器、纯 JVM HTTP Range 磁盘缓存、歌词仓库。
  - 落地沉浸式播放器 UI：低分辨率离屏 `MeshGradientRenderer` 流体背景、`accompanist-lyrics-ui` 逐字卡拉 OK、重写后的高性能 `QueueListView`、MiniPlayer ↔ 全屏播放器过渡动效（走 Glasmio 正规公开接口）。
- **验收门禁**：
  - 播放、Seek、切歌、音质切换、离线缓存、10 段 EQ、WASAPI 独占模式、Smart AutoMix 交叉淡化与全屏律动背景/逐字歌词全部稳定可用，且满足 6.3 节 GPU/CPU/内存红线。

#### Phase 3：Windows 原生体验补齐与发布（2–3 周）
- **交付物**：
  - **WebView2** 嵌入式登录宿主（按音源独立 `userDataFolder` 支持 `web.auth` / `web.page` / 滑块验证）+ **Windows DPAPI** 凭据加密。
  - **Windows SMTC** 媒体控制、系统托盘（关闭最小化到托盘/快捷控播）、全局与本地快捷键。
  - **独立透明置顶桌面悬浮歌词窗**（支持锁定鼠标穿透 `WS_EX_TRANSPARENT`、拖动、样式调节）。
  - 本地音乐文件夹扫描监控（`jaudiotagger`）、鼠标右键液态上下文菜单、音频/插件拖放导入、内置本地 MCP Server。
  - `jpackage` / Compose `packageDistribution` 输出签名就绪的 `.msi` / `.exe` 安装包与 Windows 自动更新检查。
- **验收门禁**：
  - 在一台未安装 Java 的干净 Windows 11 环境中双击安装包完成安装、登录、播放、独占输出、悬浮歌词、托盘驻留全流程验收。
