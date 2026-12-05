# Third-Party Notices & Open-Source Compliance

**MeluX** is a Windows-exclusive desktop music client built with Kotlin Multiplatform / Compose Desktop (Skiko) and a native Windows audio pipeline. It is derived from and inspired by upstream open-source projects, with strict separation from non-redistributable proprietary assets.

## Project License

- **MeluX**: Licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE).
- Because MeluX incorporates and adapts GPL-3.0 logic and domain architecture from **MeiloX**, the combined desktop application is distributed under **GPL-3.0**.

## Upstream Projects & Attributions

| Project | Role in MeluX | Upstream License | Upstream Baseline |
| --- | --- | --- | --- |
| [MeiloX](https://github.com/MeiloX/MeiloX) | Multi-source QuickJS plugin protocol, domain schemas, lyrics/AutoMix/EQ/BeatNet architecture reference & clean reusable modules | GPL-3.0 | `main` @ `9d997800` |
| [MeiloX-Netease-Source](https://github.com/NEORUAA/MeiloX-Netease-Source) | Default NetEase `.meisource` package vendored for first-run provisioning (see *Bundled Source Packages*) | GPL-3.0-only | package `0.1.16` |
| [Glasmio](https://github.com/NEORUAA/Glasmio) | Liquid Glass shaders, optical refraction math, spring motion, adaptive UI components (ported to Skiko Desktop backend) | Apache-2.0 (GPL-3.0 compatible) | `main` @ `64b2d00` |
| [AndroidLiquidGlass / Backdrop / Capsule / Shapes](https://github.com/Kyant0/AndroidLiquidGlass) | Refraction math, continuous rounded geometry & backdrop concepts retained via Glasmio | Apache-2.0 | via Glasmio |
| [quickjs-kt](https://github.com/dokar3/quickjs-kt) & QuickJS | Embedded JavaScript runtime for `.meisource` multi-source plugins | Apache-2.0 / MIT | JVM Desktop |
| [accompanist-lyrics-core / ui](https://github.com/MochaRealm/accompanist) | Word-by-word / syllable karaoke lyrics model & renderer | Apache-2.0 | JVM/CMP |
| [miniaudio](https://github.com/mackron/miniaudio) | Native WASAPI Shared & Exclusive audio output backend | MIT-0 / Public Domain | Native C |
| [FFmpeg](https://ffmpeg.org/) (LGPL/GPL) or [Symphonia](https://github.com/pdeljanov/Symphonia) (MPL-2.0) | Native audio demuxing and decoding (Route 2A) | LGPL-2.1+ / MPL-2.0 | Native |
| [JAudioTagger](https://www.jthink.net/jaudiotagger/) | Local audio metadata tag parsing | LGPL-2.1 | JVM |
| [WebView2](https://developer.microsoft.com/en-us/microsoft-edge/webview2/) | Windows system web runtime for plugin `web.auth` / `web.page` flows | Microsoft Edge WebView2 Runtime | OS-provided |

## Bundled Source Packages

| Package | Path in this repository | License | Notes |
| --- | --- | --- | --- |
| `netease.meisource` (`org.meilox.source.netease`, `0.1.16`) | `melux-windows/src/main/resources/music-sources/netease.meisource` | GPL-3.0-only | Unmodified upstream artifact; the package carries its own `LICENSE` and `NOTICE`. First-run provisioning verifies its SHA-256 before installing it into `%LOCALAPPDATA%\MeluX\plugins`. |

## Runtime Dependencies

| Dependency | Version | License | Used for |
| --- | --- | --- | --- |
| AndroidX Room / SQLite (bundled driver) / DataStore | 2.8.5 / 2.7.1 / 1.3.0 | Apache-2.0 | `:melux-core` persistence |
| Koin (`koin-core`, `koin-compose`) | 4.2.2 | Apache-2.0 | Dependency injection |
| Gson | 2.13.2 | Apache-2.0 | Plugin protocol JSON in `:melux-source` |
| OkHttp | 4.12.0 | Apache-2.0 | Restricted plugin HTTP client |
| quickjs-kt / QuickJS | 1.1.2 | Apache-2.0 / MIT | `.meisource` script sandbox |
| zstd-jni (Zstandard) | 1.5.7-29 | BSD-2-Clause | NCBL v3 envelope compression |
| ZXing Core | 3.5.3 | Apache-2.0 (upstream repository LICENSE; the published POM carries no license block) | QR rendering for source login |
| Kotlin / Compose Multiplatform / Skiko | 2.4.21 / 1.13.0 | Apache-2.0 | Application runtime and rendering |

## Non-Redistributable Asset Exclusions

To maintain strict legal compliance, the following proprietary assets from upstream reference repositories are **explicitly excluded** from the MeluX Git repository and release artifacts:

1. **Apple Fonts (`sf_pro.ttf` / SF Pro / SF Symbols font binaries)**:
   - Never committed to Git or bundled into MeluX installers.
   - MeluX defaults to open-source / Windows-native fonts (e.g. Segoe UI Variable / Inter + Microsoft YaHei UI / Noto Sans SC) and open-source vector icon fallbacks mapped to SF Symbol identifiers.
   - Optional local user-supplied font loading may be configured at runtime on the user's own machine without redistribution.
2. **Apple Extracted Artwork in Glasmio (`glasmio_tapback_*.webp`, `glasmio_adaptive_audio.png`, `glasmio_listening_*.png`, Apple Figma wallpapers)**:
   - Excluded from MeluX source and build outputs; replaced with clean vector/open-source assets where needed.
3. **NetEase Android Proprietary Native Binaries (`libnetmobsec.so`, `libcaesarson.so`, etc.)**:
   - Not used or bundled on Windows. Desktop authentication uses pure-JVM QR code login, WebView2 login, and cookie import.
