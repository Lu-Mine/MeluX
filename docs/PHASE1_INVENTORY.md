# Phase 1 — 上游协议/模型/Schema 盘点与 MeluX 落地边界

> **分支**：`feat/phase1-core-source-shell`
> **只读上游基线**：`E:\AgentProjects\_External\MeiloX\meilox`（`main@9d997800`，GPL-3.0）
> **本阶段落地模块**：`:melux-core`、`:melux-source`、`:melux-windows`
> **盘点依据**：上游 `docs/source-plugin-spec.md`（302 行）、`docs/multi-source-architecture.md`、`app/src/main/java/com/ljyh/mei/source/**`、`app/src/main/java/com/ljyh/mei/data/network/**`、`app/src/main/java/com/ljyh/mei/data/model/room/**`、`app/src/main/java/com/ljyh/mei/di/**`，以及随包发布的 `app/src/main/assets/music-sources/netease.meisource`（60,255 字节）。

---

## 1. `.meisource` 插件协议

### 1.1 包与身份

| 项 | 上游约定 | MeluX 落地 |
| --- | --- | --- |
| 包结构 | 根目录仅 `manifest.json`、`index.js`、可选 `LICENSE` / `NOTICE`，以及 `assets/` 下的音频文件 | `MeisourcePackage` 白名单校验：条目 ≤ 64、禁止目录项/重复项/穿越路径/其它可执行文件 |
| 体积上限 | `index.js` 256 KiB、manifest/法律文件各 64 KiB、单资源 4 MiB、解包总量 8 MiB | 常量与校验一致（`MeisourcePackage.MAX_*`） |
| 身份 | `id` / `providerId` 为 3–80 字符小写标识；`providerId` 默认等于 `id`；`local` 保留；仅 `org.meilox.source.netease` 可声明 `netease` | `PluginManifest.parse` 保留全部约束，含 `netease` 命名空间保护（`NETEASE_PACKAGE_ID`） |
| 实例 | 安装实例 ID 为 `script:<package-id>:default` | `PluginManifest.instanceId` |
| API 版本 | `apiVersion` 1（仅 `catalog.search` / `catalog.track` / `playback.resolve` / `lyrics.get`）或 2（类型化内容、feature、link、effect）；无 API 3 | `PluginManifest.supported`，API 1 的附加声明一律拒绝 |

### 1.2 能力与声明面

- **核心操作**：`catalog.search`、`catalog.track`、`catalog.tracks`、`album.get/tracks`、`artist.get/tracks/albums`、`playlist.get/tracks`、`feed.home/discover`、`account.get`、`library.*`、`track.liked/like`、`collection.saved/save`、`playlist.*` 编辑、`playback.resolve/qualities`、`lyrics.get`、`links.resolve`、`feature.invoke`。
- **声明面**：`capabilities`、`permissions.{network,storage,nativeSdks,effects}`、`features`/`featureRoutes`、`sessionKeys`/`sessionCookieNames`、`searchTypes`/`collectionTypes`、`catalogBatchSize`、`discardStorageKeys`、`concurrentReadOperations`/`concurrentReadFeatures`、`linkHosts`、`config`。
- **MeluX 映射**：`PluginManifest.CAPABILITIES` 只把 Phase 1 真正实现的操作映射到 `SourceCapability`；`playback.*`、`lyrics.get`、`links.resolve`、歌单编辑等名称仍被识别（否则 `netease.meisource` 会被拒绝），但不会出现在 `capabilities` 里。

### 1.3 调用协议（宿主 ↔ 脚本）

```text
1. 每次操作新建隔离运行时 → 载入 index.js（3 s）
2. 求值 __p[<operation>](params, context)（3 s），必须同步返回，禁止 Promise
3. 结果信封含 request → 宿主执行受限 HTTP → 求值 __p.onResponse(operation, response, state, context)
4. 最多 5 轮（4 次请求）；最终信封 {result} / {result, storage} / {error} / {result:{hostEffect, continuation}}
```

- `context` 字段：`account.userId`（宿主已验证身份）、`apiVersion`、`readOnlyStorage`、`config`、`storage`、`secureRandomBase64`（每次 256 字节 CSPRNG）、`device`（安装标识、分辨率、系统版本、进程信息）。
- **预算**：32 MiB 堆、1 MiB 栈、单次求值 3 s、整操作 20 s、默认结果 256 KiB，批量目录/歌单元数据 2 MiB；storage ≤ 64 键 / 64 KiB；`state`/`storage` 深度 ≤ 64、节点 ≤ 65,536。
- **MeluX 落地**：`ScriptRuntime` + `SourceIsolate`（quickjs-kt JVM，Windows x64 `libquickjs.dll`），逐操作新建运行时、不注入任何宿主对象/定时器/模块/网络绑定；超时既用引擎内建中断，也用协程看门狗 + `interruptEvaluation()`；quickjs-kt 的 `QuickJsInterruptedException` 归一为 `TIMEOUT`，其余引擎异常按阶段映射为 `PLUGIN`（载入期）或 `INVALID_RESPONSE`（运行期）。

### 1.4 网络与安全边界

- **授权**：精确主机名或单层前导 `*.` 子树（最多 32 条），禁止公共后缀、IP 字面量、本地后缀；仅 HTTPS/443；拒绝 userinfo/fragment；请求 256 KiB、响应 4 MiB；禁止显式代理；DNS 解析后校验公网地址（放行系统代理的 `198.18.0.0/15` Fake-IP）。
- **请求字段**：`url`、`method`、`headers`、`body`/`bodyEncoding`、`responseEncoding`、`errorResponse`、`sdk`/`sdkConfig`、`state`。
- **响应字段**：`status`、`headers`、`setCookies`、`body`/`bodyBase64`；`errorResponse: true` 时把 `NETWORK`/`TIMEOUT`/超大响应转成 `{status:0, body:"", error:<code>}` 交给插件自救。
- **MeluX 落地**：`ScriptNetworkPolicy`（OkHttp 4.12 单一 JVM 依赖）实现上述全部约束，并额外提供 `artwork(url, directory)`（流式落盘 + 原子替换 + 128 MiB / 256 文件 LRU）。

### 1.5 宿主效果（host effects）

上游支持 `source.continue`、`files.pick`、`files.upload`、`sdk.call`、`web.auth`、`web.page`、`qr.scan`、`audio.capture`、`audio.fingerprint`、`sms.compose`；`source.continue` 为内部续段（最多 9 段），其余为特权效果。

- **MeluX Phase 1**：仅实现 `source.continue`（宿主自动成功、回填 `$continuation{state, effect, token}`）；任何特权效果返回 `UNSUPPORTED`。`web.auth`（WebView2）、`files.*`、`sdk.call`、`qr.scan` 属于 Phase 3。
- **直接后果**：网易云插件的 `webLogin`、`pcQrLogin` 系列（依赖 `qr.scan` / `netease.securityHeaders`）在 Phase 1 不可用；扫码登录走插件 `login.qrKey` + `login.qrStatus` 轮询，Cookie 可经 `login.importCookie` 导入。自动化测试只覆盖离线匿名状态和协议/调用逻辑；用户已报告有效 Cookie 在线导入验证通过。真人扫码仍待确认。

### 1.6 网易云插件（`netease.meisource`）实测事实

- `id=org.meilox.source.netease`、`providerId=netease`、`version=0.1.16`、`apiVersion=2`、`catalogBatchSize=1000`。
- 网络授权 12 条（含 `*.music.126.net`），`nativeSdks` 6 个，`effects` 7 个，`sessionKeys=["cookie","sessionType"]`，`sessionCookieNames={"cookie":["MUSIC_U"]}`。
- 登录族动作：`qrKey`、`qrStatus`、`importCookie`、`sessionState`、`logout`、`exportSession`、`accountProfile`、`parsePcQr`，以及需要移动端会话与特权 SDK 的 `pcQrLogin` 系列。
- 全部请求经 `sdk: "netease.transport"`（`sdkConfig.mode` = `api` / `eapi` / `weapi`），宿主只负责字节编解码；Cookie 由插件从 `context.storage` / `context.config` 读取并在 `setCookies` 中回写。

---

## 2. NeteaseWireCodec / NcblCodec

### 2.1 `NeteaseWireCodec`（上游 `data/network/NeteaseWireCodec.kt`）

| 模式 | 请求编码 | 说明 |
| --- | --- | --- |
| `api` | JSON 字段 → `application/x-www-form-urlencoded`；纯 GET 查询直接透传 | 明文接口 |
| `eapi` | `params = hex(AES-128-ECB("$path-36cd479b6b5-$data-36cd479b6b5-$md5("nobody$path" + "use$data" + "md5forencrypt")"))` | 响应需 AES-ECB 解密，若为 gzip 再解压 |
| `weapi` | 两次 AES-128-CBC（固定 preset key + 随机 16 位 key，IV `0102030405060708`）+ `encSecKey = RSA(反转 key)`（256 位十六进制） | 网页接口 |

- 参数白名单仅 `mode` / `signingPath` / `formFields` / `weapiKey`；`signingPath` 必须以 `/` 开头且不含 `?#`/CR/LF；`formFields` ≤ 32 项、每项字符串 ≤ 16 KiB，且不得覆盖 `params` / `encSecKey`。
- 请求体 ≤ 256 KiB、响应 ≤ 4 MiB，超限抛 `INVALID_RESPONSE`（上游用独立异常以支持 `errorResponse` 恢复）。
- **MeluX 落地**：`sdk/NeteaseWireCodec.kt` 为 OkHttp `Interceptor`；AES/MD5/RSA 全部走 JDK（`javax.crypto`、`MessageDigest`、`BigInteger`），不引入 korlibs；协议常量集中在 `NeteaseProtocol`，值与上游逐字节核对一致。

### 2.2 `NcblCodec`（上游 `data/network/netease/NcblCodec.kt`）

- NCBL v3 客户端日志信封：70 字节固定头（`NCBL` 魔数、版本 3、头长、UUID、RSA 包裹的会话密钥、起止序列号、尾部长度）+ `0x4343` 元数据块 + 分帧（每帧 ≤ 32 KiB，6 字节帧头含长度与序列号）。
- 密码学：原始 ChaCha20 流变换（非 AEAD），计数器取 UUID 末 4 字节 `ushr 2`；32 字节密钥用 RSA（指数 65537）包裹，密钥首字节 ≥ `0xa3` 时钳制为 `0xa2`；正文先 zstd 压缩再分帧加密。
- **MeluX 落地**：`sdk/NcblCodec.kt` + `zstd-jni`；宿主入口（`netease.history` SDK / 播放历史上报）属于 Phase 2，因此 Phase 1 只有带黄金向量的单测消费者。

### 2.3 已验证的字节级一致性

- ChaCha20 通过 RFC 8439 §2.4.2 官方向量。
- NCBL 通过上游固定的 JavaScript 黄金夹具：解码 + 用同一压缩体重新编码后与夹具逐字节相等；`0xa3` 钳制后的 RSA 包裹结果与参考实现一致。
- `NeteaseWireCodec` 覆盖 `api` 表单化、GET 透传、`eapi` 往返与 gzip 解码、`weapi` 的 256 位 `encSecKey`、非法参数与超限拒绝。

---

## 3. 核心领域模型

上游 `source/api`（5 文件 / 513 行）与 `data/model/room`：

- **身份**：`ContentRef` 密封体系（`TrackRef` / `AlbumRef` / `ArtistRef` / `PlaylistRef`）+ `ProviderIds` + `ProviderInstanceId` / `ProviderAccountId`；`TrackRefCodec` 用可逆 base64 组件编码保持外部 ID 原样（Unicode、斜杠、前导零）。
- **内容**：`Track`、`SourceArtist`、`SourceAlbum`、`SourcePlaylist`、`SourceAlbumInfo`、`SourceArtistInfo`、`SourceItem`（tagged item）、`SourceFeedPage/Section/Card/Target`、`SourceAccount`、`LibraryCollection`、`PlaylistEditAction`、`PageRequest` / `SourcePage`。
- **能力接口**：`MusicProvider`、`CatalogCapability`、`TypedSearchCapability`、`AlbumCapability`、`ArtistCapability`、`PlaylistCapability`、`FeedCapability`、`AccountCapability`、`LibraryCapability`、`LikeCapability`、`CollectionCapability` 等。
- **错误**：`SourceErrorCode` 14 值 + `SourceException`（宿主自有文案，绝不外泄远端响应体或凭据）。

**MeluX 落地差异**：

- `ContentRefKey` 取代 `TrackRefCodec`：MeluX 没有 Android 遗留数字 ID，因此去掉 legacy 数字/本地负号分支，只保留可逆编码与"非规范编码即拒绝"。
- 领域模型全部放在 `:melux-core` 的 `commonMain`，不依赖任何 JSON 库（艺人列表用 `\u001F` 分隔存储），保证 KMP 源集纯净。
- 播放相关模型（`AudioResource`、`CachePolicy`、`SourceLyrics`、`PlaybackResolution`）随 Phase 2 播放链路落地，Phase 1 不预埋。

---

## 4. Room Schema

上游 `di/AppDatabase.kt`（250 行）+ 14 个实体 + 11 个 DAO + 12 段迁移（v8 → v20）：

| 上游表 | 用途 | MeluX Phase 1 |
| --- | --- | --- |
| `song` / `qqSong` | 曲目元数据（含本地文件字段、provider 溯源） | `tracks`（`key` + `providerId` + `trackId` + 元数据，无本地文件/Android 字段）；`qqSong` 砍掉（QQ 由插件体系承载） |
| `playlist` / `playlist_song_cross_ref` | 歌单与曲目关联（含 `sortScore` 排序） | `playlists` + `playlist_tracks`（主键为 `(playlistKey, position)`，保留重复录音位次） |
| `like` / `playback_history` / `playback_count` | 喜欢、播放历史、播放次数 | Phase 2 随播放链路落地 |
| `cached_lyric` / `color` | 歌词缓存、封面主色 | 歌词 Phase 2；主色缓存未引入 |
| `albums` / `artists` / `album_artist_cross_ref` | 专辑/歌手实体 | 未引入（Phase 1 直接消费插件类型化结果） |
| `download_task` / `scan_folder` | 下载队列、本地扫描 | Phase 3（本地曲库与下载） |
| `source_track_search_index` | 源内歌单检索索引 | Phase 2（配合完整索引水合） |

**MeluX 落地**：Room 2.8.5 KMP（`@ConstructedBy` + 生成的 `actual` 构造器）+ `BundledSQLiteDriver`（`androidx.sqlite:sqlite-bundled` 2.7.1）+ KSP（`kspJvm`），schema 导出到 `melux-core/schemas/`；数据库文件位于 `%LOCALAPPDATA%\MeluX\melux.db`。Phase 1 只有 3 张表，且都有真实消费者（浏览缓存 + 失败回退），不预埋无消费者的表。歌单页缓存回退当前只允许 `NETWORK`、`TIMEOUT`、`INVALID_RESPONSE`；缓存身份键仍是 provider + playlist ID，不含账号隔离，因此不能把私有歌单跨账号回退视为安全能力。

---

## 5. 上游宿主实现盘点与处置

| 上游文件 | 规模 | 处置 |
| --- | --- | --- |
| `script/ScriptRuntime.kt` | 660 行 | **洁净重写**为 `ScriptRuntime`：保留调用协议、跳数/预算/存储提交与错误映射；删除 Android `isolatedProcess` + Binder IPC + `ListenableFuture` + 连接池/租约状态机 |
| `script/QuickJsSandbox.kt` + `QuickJsEngineService.kt` | 363 + 408 行 | **删除**（AIDL 隔离进程）；改为 `SourceIsolate`（quickjs-kt JVM 单进程内隔离运行时） |
| `script/ScriptNetworkPolicy.kt` | 404 行 | **洁净复用**为同名类（OkHttp 受限客户端、授权/DNS/体积/头部校验、artwork 落盘） |
| `script/ScriptContentParser.kt` | 232 行 | **洁净复用**（类型化校验、feed/card/target 规则），artwork 改为"不在授权内则丢弃 URL"，不再在解析期下载 |
| `script/ScriptMusicProvider.kt` | 951 行 | **按 Phase 1 裁剪重写**：保留能力适配、并发读/串行写、存储提交与会话指纹、`source.continue` 续段；删除宿主目录快照缓存、完整索引水合、变更授权上下文、批量喜欢、播放解析与资源注册 |
| `script/PluginManifest.kt` | 189 行 | **洁净复用**（全部校验规则 + `netease` 命名空间保护） |
| `script/ScriptPluginManager.kt` / `PluginInstallJournal.kt` / `PluginRevisionGate.kt` / `BundledSourceProvisioner.kt` / `SourceMarket*.kt` | 435 / 79 / 29 / 185 / — | **重写**为 `PluginStore`（暂存目录 + 原子替换 + 启动清理残留）+ `SourceManager`（代数式 revision gate、启用/配置/卸载、捆绑包一次性下发）；插件市场与自动更新留到 Phase 3 |
| `script/PluginSecretStore.kt` | 85 行 | Phase 1 用 `state.json` 持久化配置与 storage；**Phase 3 换 Windows DPAPI** |
| `script/SourceArtworkStore.kt` / `SourceArtworkRegistry.kt` | 169 + 44 行 | **删除**加密描述符与内存句柄体系；artwork 保留授权 URL，由 UI 通过 `provider.artwork(url)` 走源策略下载 |
| `script/ScriptAudioDataSource.kt` | 233 行 | Phase 2 播放链路重写 |
| `data/network/NeteaseWireCodec.kt` / `netease/NcblCodec.kt` / `utils/encrypt/*` | — | **洁净复用**为 `:melux-source` 的 `sdk` 包（纯 JDK 密码学） |
| `source/api/*` | 513 行 | **洁净复用**为 `:melux-core` 领域模型与能力接口 |

---

## 6. Phase 1 明确不做（避免预埋死代码）

- 宿主目录快照缓存与完整索引水合（`playlist.get` 的 `trackIds` / `metadataLimit` 语义）：Phase 1 直接分页 `playlist.tracks` / `album.tracks`。
- `playback.resolve` / `playback.qualities` / `lyrics.get` 适配与音频句柄注册。
- 插件市场、自动更新、安装日志恢复。
- 特权宿主效果（WebView2 登录、文件选择/上传、扫码、短信、听歌识曲）。
- `netease.urs` / `netease.securityHeaders` / `netease.ursPuzzle` / `netease.ursCaptcha` / `netease.history` SDK（声明可通过校验，调用时返回 `UNSUPPORTED`）。

## 7. 本阶段验证基线与验收状态

- 自动化命令：`./gradlew :melux-core:jvmTest :melux-source:test :melux-windows:test --offline --console=plain`。
- 最近一次完整执行：构建成功；core 6 项、source 51 项、windows 2 项，失败/错误/跳过均为 0。还应在最终提交前从干净构建环境重跑。
- `:melux-core` 覆盖内容身份可逆编码、Room + BundledSQLiteDriver 读写/分页尾部清理、DataStore 损坏恢复。
- `:melux-source` 覆盖包结构与体积上限、manifest 规则、运行时协议/预算/超时/存储、provider revision gate、`NeteaseWireCodec` 和 `NcblCodec` 向量。
- `:melux-windows` 覆盖内置包摘要校验、临时目录首次安装、重复 provision 与匿名离线 `sessionState`；尚无在线第三方包导入浏览测试。
- **实机验收**：用户已确认前述 Phase 1 验收清单通过，包含启动与窗口/侧栏、扫码与 Cookie 登录、首页/发现/搜索/歌单/专辑/歌手浏览、分页重试、网络错误缓存回退和会话隔离。此次未记录冷启动的具体秒数，也未单独确认第三方插件包导入（若验收清单中无可用测试包，该项不适用）。计划所列可浏览版验收门禁现已通过；播放/下载与 Phase 2/3 功能仍不属于本阶段。
