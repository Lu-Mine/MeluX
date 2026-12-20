/*
 * Copyright 2026 MeluX contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Window shell: full-bleed layout with the docked sidebar (or the floating top tab capsule when it is
 * collapsed), the page stack, the landscape mini player, the immersive player overlay, and the
 * single-window glass overlay host.
 */

package io.github.lumine.melux.windows.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.SourceStatus
import io.github.lumine.melux.core.prefs.ThemeModePreference
import io.github.lumine.melux.glasmio.components.GlasmioTabBar
import io.github.lumine.melux.glasmio.components.GlasmioTabItem
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.core.GlassAppearance
import io.github.lumine.melux.glasmio.core.IosTypography
import io.github.lumine.melux.glasmio.core.defaultGlassColors
import io.github.lumine.melux.glasmio.core.glasmioColorScheme
import io.github.lumine.melux.glasmio.governance.DesktopRenderGovernanceState
import io.github.lumine.melux.glasmio.governance.DesktopWindowState
import io.github.lumine.melux.glasmio.governance.LocalDesktopRenderGovernance
import io.github.lumine.melux.glasmio.overlay.GlasmioOverlayHost
import io.github.lumine.melux.glasmio.overlay.LocalGlasmioOverlayController
import io.github.lumine.melux.glasmio.overlay.rememberGlasmioOverlayController
import io.github.lumine.melux.glasmio.render.layerBackdrop
import io.github.lumine.melux.glasmio.render.rememberLayerBackdrop
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.AccountLookup
import io.github.lumine.melux.windows.nav.toDestination
import io.github.lumine.melux.windows.ui.components.LocalCurrentTrackKey
import io.github.lumine.melux.windows.ui.components.LocalIsPlaying
import io.github.lumine.melux.windows.ui.components.LocalPlayTracks
import io.github.lumine.melux.windows.di.AppDependencies
import io.github.lumine.melux.windows.data.BundledSources
import io.github.lumine.melux.windows.nav.Destination
import io.github.lumine.melux.windows.nav.Navigator
import io.github.lumine.melux.windows.ui.components.CoverBackground
import io.github.lumine.melux.windows.ui.components.ErrorBlock
import io.github.lumine.melux.windows.ui.components.LoadingBlock
import io.github.lumine.melux.windows.ui.components.rememberDynamicAccent
import io.github.lumine.melux.windows.ui.pages.DiscoverPage
import io.github.lumine.melux.windows.ui.pages.HomePage
import io.github.lumine.melux.windows.ui.pages.LibraryPage
import io.github.lumine.melux.windows.ui.pages.LoginSheet
import io.github.lumine.melux.windows.ui.pages.PlaylistDetailPage
import io.github.lumine.melux.windows.ui.pages.ReleasePage
import io.github.lumine.melux.windows.ui.pages.SearchPage
import io.github.lumine.melux.windows.ui.pages.SettingsPage
import io.github.lumine.melux.windows.ui.player.FullScreenPlayerOverlay
import io.github.lumine.melux.windows.ui.player.MiniPlayerBar
import io.github.lumine.melux.windows.ui.player.rememberPlayerBridge
import java.awt.Frame
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val SidebarWidth = 272.dp

@Composable
internal fun DesktopShell(window: ComposeWindow, graph: org.koin.core.Koin, onClose: () -> Unit) {
    var app by remember { mutableStateOf<AppDependencies?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        try {
            app = withContextIo { graph.get<AppDependencies>().also { BundledSources.provision(it.manager) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e::class.simpleName ?: "启动失败"
        }
    }

    val governance = remember { DesktopRenderGovernanceState() }
    DisposableEffect(window) {
        fun sync() {
            governance.windowState = when {
                window.extendedState and Frame.ICONIFIED != 0 -> DesktopWindowState.Minimized
                window.isFocused -> DesktopWindowState.Focused
                else -> DesktopWindowState.Unfocused
            }
        }
        val listener = object : WindowAdapter() {
            override fun windowStateChanged(e: WindowEvent) = sync()
            override fun windowGainedFocus(e: WindowEvent) = sync()
            override fun windowLostFocus(e: WindowEvent) = sync()
        }
        window.addWindowFocusListener(listener)
        window.addWindowStateListener(listener)
        sync()
        onDispose {
            window.removeWindowFocusListener(listener)
            window.removeWindowStateListener(listener)
        }
    }

    val deps = app
    if (deps == null) {
        GlasmioTheme { BootScreen(error, onRetry = { attempt++ }) }
        return
    }

    val systemDark = isSystemInDarkTheme()
    val themeMode by deps.preferences.themeMode.collectAsState(ThemeModePreference.SYSTEM)
    val dynamicAccent by deps.preferences.dynamicAccent.collectAsState(false)
    val colorful by deps.preferences.colorfulPageBackgrounds.collectAsState(true)
    val glassEnabled by deps.preferences.liquidGlassEnabled.collectAsState(true)
    val collapsed by deps.preferences.sidebarCollapsed.collectAsState(false)
    val isDark = when (themeMode) {
        ThemeModePreference.SYSTEM -> systemDark
        ThemeModePreference.LIGHT -> false
        ThemeModePreference.DARK -> true
    }

    val bridge = rememberPlayerBridge(deps.playback)
    val coverUrl = bridge.uiState.currentTrack?.artworkUrl
    val dynamic = remember(coverUrl, dynamicAccent, isDark) {
        mutableStateOf<androidx.compose.ui.graphics.Color?>(null)
    }

    CompositionLocalProvider(LocalDesktopRenderGovernance provides governance) {
        ShellTheme(
            isDark = isDark,
            glassEnabled = glassEnabled,
            dynamicAccentEnabled = dynamicAccent,
            colorful = colorful,
            deps = deps,
            onAccent = { dynamic.value = it },
            coverUrl = coverUrl,
        ) {
            ShellScaffold(
                window = window,
                deps = deps,
                bridge = bridge,
                collapsed = collapsed,
                onClose = onClose,
            )
        }
    }
}

/** Wraps the shell in the MeiloX music theme: Apple red by default, cover accent when enabled. */
@Composable
private fun ShellTheme(
    isDark: Boolean,
    glassEnabled: Boolean,
    dynamicAccentEnabled: Boolean,
    colorful: Boolean,
    deps: AppDependencies,
    onAccent: (androidx.compose.ui.graphics.Color?) -> Unit,
    coverUrl: String?,
    content: @Composable () -> Unit,
) {
    // The artwork loader is a composition local this function itself provides, so the accent is
    // resolved inside that scope rather than above it.
    CompositionLocalProvider(
        LocalColorfulPageBackgrounds provides colorful,
        LocalArtworkLoader provides deps.artwork,
        LocalPlaybackCoordinator provides deps.playback,
        LocalLikeDao provides deps.likeDao,
        LocalTrackDao provides deps.trackDao,
    ) {
        val accent = rememberDynamicAccent(coverUrl, dynamicAccentEnabled, isDark)
        LaunchedEffect(accent) { onAccent(accent) }
        val brandAccent = if (isDark) {
            androidx.compose.ui.graphics.Color(0xFFFF4245)
        } else {
            androidx.compose.ui.graphics.Color(0xFFFF3B30)
        }
        val effective = accent ?: brandAccent
        GlasmioTheme(
            isDark = isDark,
            colorScheme = glasmioColorScheme(isDark, effective),
            colors = defaultGlassColors(isDark, effective),
            appearance = GlassAppearance(liquidGlassEnabled = glassEnabled),
            content = content,
        )
    }
}

@Composable
private fun ShellScaffold(
    window: ComposeWindow,
    deps: AppDependencies,
    bridge: io.github.lumine.melux.windows.ui.player.PlayerBridgeState,
    collapsed: Boolean,
    onClose: () -> Unit,
) {
    val colors = GlasmioTheme.colors
    val frame = remember(window) { WindowFrameController(window) }
    val scope = rememberCoroutineScope()
    val nav = remember { Navigator() }
    val overlay = rememberGlasmioOverlayController()
    val pageLayer = rememberLayerBackdrop()
    val revision = remember { BackdropRevision() }

    val source by deps.session.current.collectAsState()
    val installed by deps.session.installed.collectAsState()
    val accountLookup by deps.session.accountLookup.collectAsState()
    val account = (accountLookup as? AccountLookup.Loaded)?.account
    val ready = source?.status == SourceStatus.READY

    val navWidth by animateDpAsState(
        targetValue = if (collapsed) 0.dp else SidebarWidth,
        animationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow),
        label = "sidebarWidth",
    )

    val entry = nav.entries.last()
    LaunchedEffect(entry.id, source?.id, account?.ref, colors.isDark, bridge.uiState.currentTrack?.artworkUrl) {
        revision.bump()
    }

    val openLogin: () -> Unit = {
        val active = source
        if (active != null && ready) {
            overlay.showSheet(active.displayName) { dismiss ->
                LoginSheet(active, deps.login, deps.session::refreshAccount)
                dismiss
            }
        }
    }

    val tabItems: List<GlasmioTabItem<Destination>> = listOf(
        GlasmioTabItem(Destination.Home, "首页", "house"),
        GlasmioTabItem(Destination.Discover, "浏览", "safari"),
        GlasmioTabItem(Destination.Library(), "资料库", "music.note.list"),
        GlasmioTabItem(Destination.Settings, "设置", "gearshape"),
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.groupedBackground)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) {
                    false
                } else if (event.key == Key.Escape && bridge.fullScreenOpen) {
                    bridge.actions.onDismissFullScreen()
                    true
                } else if (event.key == Key.Escape && overlay.activeRequest != null) {
                    overlay.dismiss()
                    true
                } else if (event.isAltPressed && event.key == Key.DirectionLeft) {
                    nav.back()
                } else {
                    false
                }
            },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val hasTrack = bridge.uiState.currentTrack != null
            val insets = ContentInsets(
                start = 24.dp,
                end = 24.dp,
                top = 12.dp,
                bottom = if (hasTrack) 108.dp else 28.dp,
            )
            CompositionLocalProvider(
                LocalBackdrop provides pageLayer,
                LocalBackdropRevision provides revision,
                LocalContentInsets provides insets,
                LocalGlasmioOverlayController provides overlay,
                LocalPlayTracks provides { tracks, index -> deps.playback.playTracks(tracks, index) },
                LocalCurrentTrackKey provides bridge.uiState.currentTrack?.id,
                LocalIsPlaying provides bridge.uiState.isPlaying,
                LocalOpenContent provides { ref ->
                    ref.toDestination()?.let(nav::push)
                },
            ) {
                Box(Modifier.fillMaxSize().padding(start = navWidth)) {
                    // Only the page material (base tint + cover gradient) is captured. Scrollable
                    // content stays outside the capture, so glass chrome can sample this layer
                    // without ever sampling the subtree it is being painted into.
                    Box(
                        Modifier
                            .fillMaxSize()
                            .layerBackdrop(pageLayer) { revision.value },
                    ) {
                        CoverBackground(
                            artworkUrl = bridge.uiState.currentTrack?.artworkUrl,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    AnimatedContent(
                        targetState = entry,
                        transitionSpec = {
                            when (nav.lastMotion) {
                                io.github.lumine.melux.windows.nav.NavMotionKind.Tab ->
                                    fadeIn(tween(180)) togetherWith fadeOut(tween(140))

                                io.github.lumine.melux.windows.nav.NavMotionKind.Pop ->
                                    (fadeIn(tween(200)) + slideInHorizontally { -it / 8 }) togetherWith
                                        (fadeOut(tween(160)) + slideOutHorizontally { it / 8 })

                                io.github.lumine.melux.windows.nav.NavMotionKind.Push ->
                                    (fadeIn(tween(200)) + slideInHorizontally { it / 10 }) togetherWith
                                        (fadeOut(tween(160)) + slideOutHorizontally { -it / 10 })
                            }
                        },
                        label = "page",
                    ) { navEntry ->
                        ShellPage(
                            destination = navEntry.destination,
                            deps = deps,
                            source = source,
                            ready = ready,
                            account = account,
                            canGoBack = nav.canGoBack,
                            onBack = { nav.back() },
                            onNavigate = { nav.root(it) },
                            onOpen = { ref -> ref.toDestination()?.let(nav::push) },
                            onSearch = { query ->
                                deps.preferences.also { prefs -> scope.launch { prefs.addSearchHistory(query) } }
                                nav.root(Destination.Search(query))
                            },
                            onOpenAccount = openLogin,
                            installedCount = installed.size,
                            window = window,
                        )
                    }


                }

                if (collapsed) {
                    // Drawn outside the captured page layer: the tab capsule refracts the page.
                    GlasmioTabBar(
                        backdrop = pageLayer,
                        items = tabItems,
                        selectedKey = nav.current.toTabKey(),
                        onSelected = { nav.root(it) },
                        onSearchClick = { nav.root(Destination.Search()) },
                        searchSelected = nav.current is Destination.Search,
                        onSidebarToggle = { scope.launch { deps.preferences.setSidebarCollapsed(false) } },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(start = 8.dp, top = 10.dp),
                    )
                }

                if (navWidth > 0.dp) {
                    Sidebar(
                        backdrop = pageLayer,
                        current = entry.destination,
                        installedSources = installed.size,
                        account = account,
                        accountLookup = accountLookup,
                        onToggleCollapse = { scope.launch { deps.preferences.setSidebarCollapsed(true) } },
                        onNavigate = { nav.root(it) },
                        onSearch = { query ->
                            scope.launch { deps.preferences.addSearchHistory(query) }
                            nav.root(Destination.Search(query))
                        },
                        onOpenAccount = openLogin,
                        modifier = Modifier.width(navWidth).fillMaxSize(),
                    )
                }

                if (hasTrack) {
                    MiniPlayerBar(
                        state = bridge.uiState,
                        positionMsProvider = bridge.positionMsProvider,
                        backdrop = pageLayer,
                        actions = bridge.actions,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = navWidth, bottom = 14.dp)
                            .widthIn(max = 720.dp),
                    )
                }

                FullScreenPlayerOverlay(
                    visible = bridge.fullScreenOpen,
                    state = bridge.uiState,
                    positionMsProvider = bridge.positionMsProvider,
                    spectrumProvider = bridge.spectrumProvider,
                    actions = bridge.actions,
                    initialTab = bridge.initialRightTab,
                )

                GlasmioOverlayHost(pageLayer, overlay)

                // Window chrome: invisible drag strip plus caption buttons at the top trailing corner.
                WindowDragStrip(
                    window = window,
                    frame = frame,
                    modifier = Modifier.align(Alignment.TopStart),
                )
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 8.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WindowCaptionButtons(frame = frame, onClose = onClose)
                }
            }
        }
    }
}

private fun Destination.toTabKey(): Destination = when (this) {
    is Destination.Playlist, is Destination.Album, is Destination.Artist -> Destination.Home
    else -> this
}



@Composable
private fun ShellPage(
    destination: Destination,
    deps: AppDependencies,
    source: ScriptMusicProvider?,
    ready: Boolean,
    account: io.github.lumine.melux.core.model.SourceAccount?,
    canGoBack: Boolean,
    onBack: () -> Unit,
    onNavigate: (Destination) -> Unit,
    onOpen: (io.github.lumine.melux.core.model.ContentRef) -> Unit,
    onSearch: (String) -> Unit,
    onOpenAccount: () -> Unit,
    installedCount: Int,
    window: ComposeWindow,
) {
    when {
        destination is Destination.Settings -> SettingsPage(deps, window)
        source == null -> EmptySource("没有可用音源，请在设置中安装音源")
        !ready -> EmptySource("${source.displayName}：${source.status.name}，请检查音源设置")
        else -> when (destination) {
            Destination.Home -> HomePage(
                source = source,
                catalog = deps.catalog,
                onOpen = onOpen,
                onRegisterSearch = onSearch,
            )

            Destination.Discover -> DiscoverPage(
                source = source,
                catalog = deps.catalog,
                onOpen = onOpen,
            )

            is Destination.Library -> LibraryPage(
                source = source,
                catalog = deps.catalog,
                deps = deps,
                category = destination.category,
                onOpen = onOpen,
                onOpenAccount = onOpenAccount,
                account = account,
            )

            is Destination.Search -> SearchPage(
                source = source,
                catalog = deps.catalog,
                preferences = deps.preferences,
                initialQuery = destination.initialQuery,
                onOpen = onOpen,
            )

            is Destination.Playlist -> PlaylistDetailPage(
                provider = source,
                catalog = deps.catalog,
                ref = destination.ref,
                canGoBack = canGoBack,
                onBack = onBack,
            )

            is Destination.Album, is Destination.Artist -> ReleasePage(
                ref = (destination as? Destination.Album)?.ref ?: (destination as Destination.Artist).ref,
                source = source,
                catalog = deps.catalog,
                onOpen = onOpen,
                canGoBack = canGoBack,
                onBack = onBack,
            )

            Destination.Settings -> Unit
            Destination.Playlists -> Unit
        }
    }
}

@Composable
private fun EmptySource(message: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            text = message,
            style = IosTypography.body,
            color = GlasmioTheme.colors.secondaryContent,
        )
    }
}

@Composable
private fun BootScreen(error: String?, onRetry: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(GlasmioTheme.colors.groupedBackground),
        contentAlignment = Alignment.Center,
    ) {
        if (error == null) LoadingBlock() else ErrorBlock(error, onRetry = onRetry)
    }
}

private suspend fun <T> withContextIo(block: suspend () -> T): T =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }

@Composable
private fun isSystemInDarkTheme(): Boolean = androidx.compose.foundation.isSystemInDarkTheme()
