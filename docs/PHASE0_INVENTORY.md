# Phase 0 — Glasmio Skiko Desktop 盘点结论与最小工程改造清单

> **分支**：`phase0/glasmio-skiko-poc`  
> **只读上游基线**：`E:\AgentProjects\_External\MeiloX\Glasmio` (`main@64b2d00`, Apache-2.0)  
> **目标模块**：`:glasmio-skiko`（洁净桌面 Skiko 后端）+ `:poc-desktop`（Windows 验证演示窗）

---

## 1. 上游 `glasmio-core` 与 `glasmio-glass` 最小核心盘点

经过对 `glasmio-core`（6 文件）与 `glasmio-glass`（~80 文件）的完整静态扫描，除 Android 平台胶水（`DisplayCutout`、`ViewTreeObserver`、`WindowInsets`、`RuntimeXfermode`、`Build.VERSION`、`android.graphics.RenderNode`）外，核心光学数学与 Shader 均高度内聚，可直接无损迁移至 Skiko/Skia（Windows D3D12/OpenGL）：

### 1.1 最小移植文件与 Skiko 替换对照表

| 维度 | 上游文件（只读参照） | Android 专属依赖 | MeluX `:glasmio-skiko` 洁净替代方案 |
| :--- | :--- | :--- | :--- |
| **主题与 Token** | `glasmio-core/GlassTokens.kt`, `GlasmioTheme.kt` | `Build.VERSION.SDK_INT`, `GlasmioDisplayCutoutFix`, `kyant0:capsule`（仅 Android AAR） | `core/GlassTokens.kt`（固定启用 SkSL）+ `core/ContinuousRoundedShape.kt`（纯 Compose G2 连续圆角，匹配 `1.5286649465560913` 曲率） |
| **字体与图标合规** | `glasmio-core/GlasmioTypography.kt`, `glasmio-icons` | Apple `sf_pro.ttf` / SF Symbols / Apple PNG/WebP 资产 | `core/MeluXTypography.kt`（本机 Segoe UI Variable / Segoe UI + 回退 SansSerif）+ `core/MeluXIconResolver.kt`（纯开源矢量 `ImageVector` 映射，零 Apple 资产） |
| **Shader 与 Filter 抽象** | `render/RuntimeShader.kt`, `render/RuntimeShaderCache.kt`, `render/internal/RenderEffect.kt` | `android.graphics.RuntimeShader`, `android.graphics.RenderEffect` | `render/SkikoRuntimeShader.kt`（进程级 `RuntimeEffect` 编译缓存 + `RuntimeShaderBuilder`）+ `render/SkikoRenderEffect.kt`（`ImageFilter.makeRuntimeShader` / `makeBlur` / `makeCompose` / `asComposeRenderEffect`） |
| **AGSL → SkSL 色彩空间（仅 2 文件）** | `render/GlassColorSpace.kt`, `NavigationShadowLift.kt` | AGSL 内建 `toLinearSrgb` / `fromLinearSrgb` | `render/GlassColorSpace.kt` 与 `render/GlassRefraction.kt`：改为纯 SkSL IEC 61966-2-1 `glassToLinearSrgb` / `glassFromLinearSrgb` |
| **CASDF 光学折射与 7 频段色散** | `render/optics/GlassSdf.kt`, `NativeGlassRefraction.kt`, `render/effects/Lens.kt`, `Vibrancy.kt` | `android.graphics.RenderEffect` | `render/GlassSdf.kt` + `render/GlassRefraction.kt`（100% 保留 iOS 27 AIR `supercircle_sdf`、内外双折射射线与 7 频段色散公式） |
| **13-tap Mip 金字塔模糊** | `NativeGlassMipPyramid.kt`, `NavigationGlassFilter.kt` | HWUI 多层 `RenderEffect` + `RenderNode` 注释假设 | `render/GlassMipPyramid.kt`（`Compute13Tap` 精确 13-tap 权重 `.10546875 / .0902099609375 / .07708740234375 / .05633544921875` + Compose `GraphicsLayer` 离屏多级降采样 + 连续 Mip Atlas 三线性 LOD 单 Pass 采样） |
| **高光与 `RenderNode` 替换（仅 2 文件）** | `render/highlight/HighlightStyle.kt`, `NativeGlassEdges.kt`, `NavigationDropShadow.kt`, `render/shadow/InnerShadowModifier.kt` | `android.graphics.RenderNode`, `android.graphics.RuntimeXfermode`, `layout(color)` | `render/GlassHighlightAndShadow.kt`：全部使用 Compose `GraphicsLayer`（离屏缓存模糊外阴影）+ `SkikoRuntimeShader`（CASDF 方向关键/补光高光 + 高斯环内阴影），彻底移除 `RenderNode` |
| **控制透镜** | `NativeControlLensOptics.kt`, `NativeControlLens.kt` | `android.graphics.RenderEffect` | `render/ControlLens.kt` + `components/LiquidControls.kt`（Switch / Slider / Segmented 交互放大折射 + 7 频段边缘色散） |
| **侧边栏镜像模糊** | `render/backdrops/SidebarBackgroundExtensionBackdrop.kt`, `SidebarGlassFilter.kt` | `android.graphics.Rect`, `RuntimeShader` | `render/SidebarGlass.kt`（临边水平镜像反射 + 倒数衰减遮罩 + 13-tap 可分离变半径高斯扩展模糊 + `SidebarFaceShader`） |
| **液态菜单形变与 FP16 纹理** | `LiquidMenuContour.kt`, `LiquidMenuMorphSurface.kt`, `LiquidMenuNativeField.kt`, `GlassMorphRenderer.kt` | `Bitmap.Config.RGBA_F16`, `android.util.Half`, `BitmapShader`, JNI `.so` | `render/LiquidMenuContour.kt`（纯 Kotlin CASDF 多项式并集 + 96 点割线求根 + 可分离高斯 SDF）+ `render/LiquidMenuFieldTexture.kt`（纯 Kotlin IEEE-754 `floatToHalfBits` + Skia `Image.makeRaster(ColorType.RGBA_F16, ColorAlphaType.UNPREMUL, ColorSpace.sRGBLinear)` + `SamplingMode.LINEAR`） |
| **单窗口 OverlayHost** | 无（Android 使用独立 `Dialog`/`PopupWindow`） | 桌面端跨 OS 窗口独立 Skia `DirectContext` 无法采样主窗口 `LayerBackdrop` | `overlay/GlasmioOverlayHost.kt`（主窗口内统一承载 Sheet / Alert / FP16 液态下拉菜单，100% 共享实时 `LayerBackdrop`） |
| **2K/4K 性能治理（Day 1）** | 无 | 桌面常驻高分屏静止帧重复模糊、后台空转 | `governance/DesktopRenderGovernance.kt`（`LayerBackdrop` 代际脏标记静止帧模糊缓存 + AWT 失焦降频 / 最小化 0Hz 休眠 + 叶子节点零重组 Telemetry HUD） |

---

## 2. 最小工程改造清单（已落地）

1. **根构建与工具链适配（JDK 25 + Gradle 9.6.0）**：
   - `settings.gradle.kts`、`build.gradle.kts`、`gradle/libs.versions.toml`、`gradle.properties`、`gradle/wrapper/`（Gradle 9.6.0 + Kotlin `2.4.21` + Compose Multiplatform `1.13.0`，目标字节码 `JVM_21`，原生运行于 Microsoft OpenJDK 25.0.5.1 LTS）。
2. **`:glasmio-skiko` 模块**：
   - `core/`：主题 Token、G2 连续圆角、合规系统字体与矢量图标解析器；
   - `render/`：11 个完整移植的 SkSL 着色器与 Skia `GraphicsLayer` 管线（零 `@Suppress("INVISIBLE_MEMBER")`，零反射）；
   - `overlay/`：单窗口 `GlasmioOverlayHost`（Sheet / Alert / FP16 液态菜单）；
   - `governance/`：窗口生命周期降频休眠 + 静止帧缓存 + 叶子隔离 Telemetry；
   - `components/`：公开 `GlassSurface`、`LiquidMorphSurface`、`LiquidGlassButton/Switch/Slider/SegmentedControl/Sidebar`；
   - `src/test/`：全量 SkSL 真实编译器验证测试 + FP16 编码与 Skia `RGBA_F16` 纹理绑定单测。
3. **`:poc-desktop` 验证窗口**：
   - 高对比度可滚动专辑封面/流体渐变背景（时钟隔离于叶子 Canvas）；
   - 实时拖动折射透镜卡、控制透镜面板、FP16 液态菜单形变实时拖拽滑块、侧边栏镜像模糊；
   - 单窗口 `GlasmioOverlayHost` 触发工具栏（Sheet / Alert / 锚点液态下拉菜单）；
   - 右上角叶子隔离 HUD（实时 FPS、帧耗时、Mip 重采样/秒、静止帧缓存命中率、已编译 SkSL 数量、容器重组次数）+ 侧边栏治理开关与 FHD/2K/4K 窗口预设切换。
