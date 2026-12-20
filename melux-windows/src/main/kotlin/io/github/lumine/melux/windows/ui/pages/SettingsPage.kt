/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Settings as iOS grouped cards: account, appearance, playback and audio, and source management.
 */

package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.PlaybackQuality
import io.github.lumine.melux.core.model.SourceStatus
import io.github.lumine.melux.core.prefs.ThemeModePreference
import io.github.lumine.melux.glasmio.components.GlasmioGroupedList
import io.github.lumine.melux.glasmio.components.GlasmioIconButton
import io.github.lumine.melux.glasmio.components.GlasmioListRow
import io.github.lumine.melux.glasmio.components.LiquidGlassSegmentedControl
import io.github.lumine.melux.glasmio.components.LiquidGlassSwitch
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.MeluXIconResolver
import io.github.lumine.melux.glasmio.overlay.LiquidMenuItem
import io.github.lumine.melux.glasmio.overlay.LocalGlasmioOverlayController
import io.github.lumine.melux.playback.WasapiMode
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.AccountLookup
import io.github.lumine.melux.windows.di.AppDependencies
import io.github.lumine.melux.windows.ui.LocalBackdrop
import io.github.lumine.melux.windows.ui.LargePageTitle
import io.github.lumine.melux.windows.ui.MeluXPinnedPage
import io.github.lumine.melux.windows.ui.components.LoadingBlock
import io.github.lumine.melux.windows.ui.describeFailure
import java.awt.FileDialog
import java.awt.Window
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsPage(app: AppDependencies, owner: Window, modifier: Modifier = Modifier) {
    val backdrop = LocalBackdrop.current
    val overlay = LocalGlasmioOverlayController.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val sources by app.session.installed.collectAsState()
    val active by app.session.current.collectAsState()
    val accountLookup by app.session.accountLookup.collectAsState()
    val account = (accountLookup as? AccountLookup.Loaded)?.account
    val themeMode by app.preferences.themeMode.collectAsState(ThemeModePreference.SYSTEM)
    val dynamicAccent by app.preferences.dynamicAccent.collectAsState(false)
    val colorful by app.preferences.colorfulPageBackgrounds.collectAsState(true)
    val glass by app.preferences.liquidGlassEnabled.collectAsState(true)
    val quality by app.playback.selectedQuality.collectAsState()
    val wasapi by app.playback.wasapiMode.collectAsState()
    var autoMixEnabled by remember { mutableStateOf(false) }
    LaunchedEffect(app.playback) {
        app.playback.autoMixState.collect { autoMixEnabled = it.phase != io.github.lumine.melux.playback.AutoMixPhase.IDLE }
    }

    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = describeFailure(failure)
            } finally {
                busy = false
            }
        }
    }

    val openLogin: () -> Unit = {
        val source = active
        if (source != null && source.status == SourceStatus.READY) {
            overlay.showSheet(source.displayName) { dismiss ->
                LoginSheet(source, app.login, app.session::refreshAccount)
                dismiss
            }
        }
    }

    MeluXPinnedPage(
        title = "设置",
        backdrop = backdrop,
        scrollOffsetPx = {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            when {
                first == null -> 0f
                first.index > 0 -> 999f
                else -> -first.offset.toFloat()
            }
        },
        modifier = modifier,
    ) { insets ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = insets.start, end = insets.end, top = insets.top, bottom = insets.bottom),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "settings-title") {
                LargePageTitle(title = "设置", scrollOffsetPx = { 0f }, subtitle = "外观、播放与音源")
            }
            item(key = "account") {
                SectionHeader("账号")
                GlasmioGroupedList {
                    GlasmioListRow(
                        title = when (accountLookup) {
                            AccountLookup.Loading -> "正在检查账号"
                            is AccountLookup.Failed -> "账号状态获取失败 · 点击重试"
                            is AccountLookup.Loaded -> account?.displayName ?: "点击登录"
                        },
                        subtitle = active?.displayName,
                        showTopSeparator = false,
                        leading = {
                            if (account?.avatarUrl.isNullOrBlank()) {
                                Icon(
                                    imageVector = MeluXIconResolver.resolve("person.crop.circle"),
                                    contentDescription = null,
                                    tint = GlasmioTheme.colors.accent,
                                    modifier = Modifier.size(28.dp),
                                )
                            } else {
                                io.github.lumine.melux.windows.ui.ArtworkImage(
                                    url = account.avatarUrl,
                                    size = 28.dp,
                                    corner = 14.dp,
                                )
                            }
                        },
                        onClick = openLogin,
                    )
                    if (account != null) {
                        GlasmioListRow(
                            title = "退出登录",
                            systemName = "xmark.circle.fill",
                            showDisclosure = false,
                            onClick = {
                                perform {
                                    active?.let { app.login.logout(it) }
                                    app.session.refreshAccount()
                                }
                            },
                        )
                    }
                }
            }

            item(key = "appearance") {
                SectionHeader("外观")
                GlasmioGroupedList {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(
                            text = "外观模式",
                            style = IosTypography.body,
                            color = GlasmioTheme.colors.content,
                        )
                        Spacer(Modifier.height(8.dp))
                        val modes = ThemeModePreference.entries
                        LiquidGlassSegmentedControl(
                            backdrop = backdrop,
                            options = listOf("跟随系统", "浅色", "深色"),
                            selectedIndex = modes.indexOf(themeMode).coerceAtLeast(0),
                            onSelect = { index ->
                                scope.launch { app.preferences.setThemeMode(modes[index]) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SwitchRow(
                        title = "封面动态主题色",
                        subtitle = "用当前播放封面提取的色相驱动界面强调色",
                        checked = dynamicAccent,
                        onChange = { scope.launch { app.preferences.setDynamicAccent(it) } },
                    )
                    SwitchRow(
                        title = "详情页封面环境色背景",
                        subtitle = "歌单、专辑与歌手页使用封面主色的渐变底",
                        checked = colorful,
                        onChange = { scope.launch { app.preferences.setColorfulPageBackgrounds(it) } },
                    )
                    SwitchRow(
                        title = "液态玻璃光学折射",
                        subtitle = "关闭后以纯色代替折射与模糊采样，降低 GPU 占用",
                        checked = glass,
                        onChange = { scope.launch { app.preferences.setLiquidGlassEnabled(it) } },
                    )
                }
            }

            item(key = "playback") {
                SectionHeader("播放与音频")
                GlasmioGroupedList {
                    GlasmioListRow(
                        title = "默认播放音质",
                        detail = quality.labelCn(),
                        showDisclosure = false,
                        onClick = {
                            overlay.showLiquidDropdown(
                                anchorBoundsInRoot = androidx.compose.ui.geometry.Rect.Zero,
                                width = 238.dp,
                                items = listOf(
                                    PlaybackQuality.STANDARD,
                                    PlaybackQuality.EXHIGH,
                                    PlaybackQuality.LOSSLESS,
                                    PlaybackQuality.HIRES,
                                ).map { candidate ->
                                    LiquidMenuItem(
                                        title = candidate.labelCn(),
                                        selected = candidate == quality,
                                        onClick = { app.playback.selectQuality(candidate) },
                                    )
                                },
                            )
                        },
                    )
                    GlasmioListRow(
                        title = "WASAPI 输出模式",
                        detail = if (wasapi == WasapiMode.EXCLUSIVE) "独占直通" else "共享模式",
                        showDisclosure = false,
                        onClick = {
                            overlay.showLiquidDropdown(
                                anchorBoundsInRoot = androidx.compose.ui.geometry.Rect.Zero,
                                width = 238.dp,
                                items = listOf(
                                    LiquidMenuItem(
                                        title = "共享模式",
                                        subtitle = "跟随系统混音，可与其他应用同时发声",
                                        selected = wasapi != WasapiMode.EXCLUSIVE,
                                        onClick = { app.playback.setWasapiMode(WasapiMode.SHARED) },
                                    ),
                                    LiquidMenuItem(
                                        title = "独占直通",
                                        subtitle = "按源采样率直接驱动 DAC，优先原样输出",
                                        selected = wasapi == WasapiMode.EXCLUSIVE,
                                        onClick = { app.playback.setWasapiMode(WasapiMode.EXCLUSIVE) },
                                    ),
                                ),
                            )
                        },
                    )
                    SwitchRow(
                        title = "Smart AutoMix 无缝混音",
                        subtitle = "按节拍点自动交叉淡入淡出到下一首",
                        checked = autoMixEnabled,
                        onChange = { enabled ->
                            app.playback.setAutoMixConfig(
                                io.github.lumine.melux.playback.AutoMixConfig(enabled = enabled),
                            )
                        },
                    )
                    GlasmioListRow(
                        title = "重置播放记录",
                        systemName = "trash",
                        showDisclosure = false,
                        onClick = {
                            overlay.showAlert(
                                title = "清空播放记录？",
                                message = "会删除本机的播放历史与播放次数统计。",
                                confirmLabel = "清空",
                                cancelLabel = "取消",
                                destructive = true,
                            ) {
                                perform { app.historyDao.clearHistory() }
                            }
                        },
                    )
                }
            }

            item(key = "sources") {
                SectionHeader("音源管理")
                GlasmioGroupedList {
                    GlasmioListRow(
                        title = "从文件导入 .meisource",
                        systemName = "square.and.arrow.down",
                        showTopSeparator = false,
                        enabled = !busy,
                        onClick = {
                            val dialog = FileDialog(owner as java.awt.Frame, "选择 .meisource 音源包", FileDialog.LOAD)
                            val picked = try {
                                dialog.file = "*.meisource"
                                dialog.isVisible = true
                                dialog.files.firstOrNull()
                            } finally {
                                dialog.dispose()
                            }
                            if (picked != null) {
                                val file: File = picked
                                overlay.showAlert(
                                    title = "安装 ${file.name}？",
                                    message = "请只安装你信任的音源。相同标识的已安装版本会被替换。",
                                    confirmLabel = "安装",
                                    cancelLabel = "取消",
                                ) {
                                    perform { app.manager.install(file) }
                                }
                            }
                        },
                    )
                }
                if (error != null) {
                    Text(
                        text = error.orEmpty(),
                        style = IosTypography.footnote,
                        color = GlasmioTheme.colors.destructive,
                        modifier = Modifier.padding(start = 16.dp, top = 6.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (sources.isEmpty()) {
                    LoadingBlock()
                } else {
                    GlasmioGroupedList {
                        sources.forEachIndexed { index, source ->
                            SourceRow(
                                source = source,
                                isActive = active?.id == source.id,
                                enabledBusy = busy,
                                backdrop = backdrop,
                                onSelect = { app.session.select(source.id) },
                                onToggle = { enable ->
                                    perform { app.manager.setEnabled(source.manifest.id, enable) }
                                },
                                onConfigure = {
                                    overlay.showSheet("${source.displayName}配置") { dismiss ->
                                        ConfigFields(app, source, dismiss)
                                    }
                                },
                                onUninstall = {
                                    overlay.showAlert(
                                        title = "卸载${source.displayName}？",
                                        message = "这会删除此音源的本地配置与登录会话。要恢复需要重新安装。",
                                        confirmLabel = "卸载",
                                        cancelLabel = "取消",
                                        destructive = true,
                                    ) {
                                        perform { app.manager.uninstall(source.manifest.id) }
                                    }
                                },
                                showTopSeparator = index > 0,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = IosTypography.subheadline.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
        color = GlasmioTheme.colors.secondaryContent,
        modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 2.dp),
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val backdrop = LocalBackdrop.current
    GlasmioListRow(
        title = title,
        subtitle = subtitle,
        showDisclosure = false,
        trailing = {
            LiquidGlassSwitch(backdrop = backdrop, checked = checked, onCheckedChange = onChange)
        },
    )
}

@Composable
private fun SourceRow(
    source: ScriptMusicProvider,
    isActive: Boolean,
    enabledBusy: Boolean,
    backdrop: io.github.lumine.melux.glasmio.render.LayerBackdrop,
    onSelect: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onConfigure: () -> Unit,
    onUninstall: () -> Unit,
    showTopSeparator: Boolean,
) {
    val colors = GlasmioTheme.colors
    val enabled = source.status != SourceStatus.DISABLED
    GlasmioListRow(
        title = source.displayName,
        subtitle = buildString {
            append(source.version)
            append(" · ")
            append(if (enabled) statusLabel(source.status) else "已停用")
            if (isActive) append(" · 当前音源")
        },
        showTopSeparator = showTopSeparator,
        showDisclosure = false,
        onClick = if (isActive) null else onSelect,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (source.configFields.isNotEmpty()) {
                    GlasmioIconButton(backdrop = backdrop, onClick = onConfigure, size = 32.dp) {
                        Icon(
                            imageVector = MeluXIconResolver.resolve("slider.horizontal.3"),
                            contentDescription = "配置",
                            tint = colors.secondaryContent,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                GlasmioIconButton(backdrop = backdrop, onClick = onUninstall, size = 32.dp) {
                    Icon(
                        imageVector = MeluXIconResolver.resolve("trash"),
                        contentDescription = "卸载",
                        tint = colors.destructive,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                LiquidGlassSwitch(
                    backdrop = backdrop,
                    checked = enabled,
                    onCheckedChange = { if (!enabledBusy) onToggle(it) },
                )
            }
        },
    )
}

@Composable
private fun ConfigFields(app: AppDependencies, source: ScriptMusicProvider, dismiss: () -> Unit) {
    var values by remember { mutableStateOf<Map<String, String>?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(source.instanceId) {
        values = withContext(Dispatchers.IO) { app.store.state(source.manifest.id).config }
    }
    val fields = values ?: run {
        LoadingBlock()
        return
    }
    Column(
        Modifier.height(320.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        source.configFields.forEach { field ->
            Text(
                text = field.label,
                style = IosTypography.subheadline,
                color = GlasmioTheme.colors.secondaryContent,
            )
            io.github.lumine.melux.windows.ui.components.TextField(
                value = fields[field.key].orEmpty(),
                onValueChange = { values = fields + (field.key to it) },
                placeholder = if (field.required) "必填" else "选填",
                secret = field.secret,
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    io.github.lumine.melux.windows.ui.components.ActionButton(
        text = if (saving) "正在保存" else "保存配置",
        enabled = !saving && source.configFields.none { it.required && fields[it.key].isNullOrBlank() },
        onClick = {
            saving = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        app.manager.updateConfig(source.manifest.id, fields.filterValues { it.isNotBlank() })
                    }
                    dismiss()
                } finally {
                    saving = false
                }
            }
        },
    )
}

private fun SourceStatus.label(): String = when (this) {
    SourceStatus.READY -> "就绪"
    SourceStatus.DISABLED -> "已停用"
    SourceStatus.FAILED -> "执行失败"
    else -> name
}

private fun statusLabel(status: SourceStatus): String = when (status) {
    SourceStatus.READY -> "就绪"
    SourceStatus.DISABLED -> "已停用"
    SourceStatus.FAILED -> "执行失败"
    else -> status.name
}

private fun PlaybackQuality.labelCn(): String = label
