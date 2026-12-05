package io.github.lumine.melux.windows.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.*
import io.github.lumine.melux.glasmio.core.GlasmioTheme
import io.github.lumine.melux.glasmio.governance.*
import io.github.lumine.melux.glasmio.overlay.*
import io.github.lumine.melux.glasmio.render.*
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.BundledSources
import io.github.lumine.melux.windows.di.AppDependencies
import io.github.lumine.melux.windows.nav.*
import io.github.lumine.melux.windows.ui.components.*
import io.github.lumine.melux.windows.ui.pages.*
import kotlinx.coroutines.*
import org.koin.core.Koin
import java.awt.Frame
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent

@Composable
internal fun DesktopShell(window: ComposeWindow, graph: Koin, onClose: () -> Unit) {
    var app by remember { mutableStateOf<AppDependencies?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        try { app = withContext(Dispatchers.IO) { graph.get<AppDependencies>().also { BundledSources.provision(it.manager) } } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = describeFailure(e) }
    }
    val governance = remember { DesktopRenderGovernanceState() }
    DisposableEffect(window) {
        fun sync() { governance.windowState = when {
            window.extendedState and Frame.ICONIFIED != 0 -> DesktopWindowState.Minimized
            window.isFocused -> DesktopWindowState.Focused
            else -> DesktopWindowState.Unfocused
        } }
        val listener = object : WindowAdapter() {
            override fun windowStateChanged(e: WindowEvent) = sync()
            override fun windowGainedFocus(e: WindowEvent) = sync()
            override fun windowLostFocus(e: WindowEvent) = sync()
        }
        window.addWindowFocusListener(listener); window.addWindowStateListener(listener); sync()
        onDispose { window.removeWindowFocusListener(listener); window.removeWindowStateListener(listener) }
    }
    CompositionLocalProvider(LocalDesktopRenderGovernance provides governance) {
        GlasmioTheme {
            Column(Modifier.fillMaxSize().background(GlasmioTheme.colors.groupedBackground)) {
                TitleBar(window, remember(window) { WindowFrameController(window) }, onClose)
                val deps = app
                if (deps != null) ShellContent(window, deps)
                else error?.let { ErrorBlock(it, onRetry = { attempt++ }) } ?: LoadingBlock()
            }
        }
    }
}

@Composable
private fun ShellContent(window: ComposeWindow, app: AppDependencies) {
    val source by app.session.current.collectAsState()
    val installed by app.session.installed.collectAsState()
    val accountLookup by app.session.accountLookup.collectAsState()
    val account = (accountLookup as? io.github.lumine.melux.windows.data.AccountLookup.Loaded)?.account
    val collapsed by app.preferences.sidebarCollapsed.collectAsState(false)
    var compactExpanded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val overlay = rememberGlasmioOverlayController()
    val nav = remember { Navigator() }
    val pageLayer = rememberLayerBackdrop()
    val backgroundLayer = rememberLayerBackdrop()
    val revision = remember { BackdropRevision() }
    val entry = nav.entries.last()
    val active = source
    val ready = remember(active) { active?.status == SourceStatus.READY }
    val login: (() -> Unit)? = if (active == null || !ready || !app.login.supportsLogin(active)) null else {
        { overlay.showSheet(active.displayName) { LoginSheet(active, app.login, app.session::refreshAccount) } }
    }
    LaunchedEffect(active) { if (entry.destination !is Destination.Settings) nav.root(Destination.Home); overlay.dismiss() }
    BoxWithConstraints(Modifier.fillMaxSize().onPreviewKeyEvent {
        if (it.type != KeyEventType.KeyDown) false
        else if (it.key == Key.Escape && overlay.activeRequest != null) { overlay.dismiss(); true }
        else if (it.isAltPressed && it.key == Key.DirectionLeft && overlay.activeRequest == null) nav.back() else false
    }) {
        val compact = if (maxWidth < 800.dp) !compactExpanded else collapsed
        val width = if (compact) 76.dp else 200.dp
        val insets = ContentInsets(width + 40.dp, 24.dp)
        CompositionLocalProvider(LocalBackdrop provides backgroundLayer, LocalBackdropRevision provides revision,
            LocalContentInsets provides insets, LocalGlasmioOverlayController provides overlay, LocalArtworkLoader provides app.artwork) {
            // Controls read only the base layer. The sidebar/sheets sample the subsequent page layer,
            // never a layer containing their own draw commands.
            Box(Modifier.fillMaxSize().layerBackdrop(backgroundLayer).background(GlasmioTheme.colors.groupedBackground))
            Column(Modifier.fillMaxSize().layerBackdrop(pageLayer).background(GlasmioTheme.colors.groupedBackground)) {
                if (nav.canGoBack) IconAction(WindowsIcons.back, "返回", { nav.back() }, Modifier.padding(start = insets.start))
                val holder = rememberSaveableStateHolder()
                DisposableEffect(entry.id) { onDispose { if (nav.entries.none { it.id == entry.id }) holder.removeState(entry.id) } }
                holder.SaveableStateProvider(entry.id) { key(active, account?.ref) {
                    ShellPage(entry.destination, window, app, active, ready, login, account != null) { ref -> ref.toDestination()?.let(nav::push) }
                } }
            }
            Sidebar(pageLayer, compact, nav.entries.first().destination, nav, installed, active, account, accountLookup, login != null,
                {
                    if (maxWidth < 800.dp) compactExpanded = compact
                    else scope.launch { app.preferences.setSidebarCollapsed(!collapsed) }
                }, app.session::select,
                { if (accountLookup is io.github.lumine.melux.windows.data.AccountLookup.Failed) app.session.refreshAccount() else login?.invoke() },
                Modifier.align(Alignment.CenterStart).padding(start = 12.dp, top = 8.dp, bottom = 16.dp).width(width).fillMaxHeight())
            GlasmioOverlayHost(pageLayer, overlay)
        }
    }
}

@Composable
private fun ShellPage(destination: Destination, window: ComposeWindow, app: AppDependencies, source: ScriptMusicProvider?, ready: Boolean,
                      login: (() -> Unit)?, signedIn: Boolean, open: (ContentRef) -> Unit) {
    when {
        destination == Destination.Settings -> SettingsPage(app, window)
        source == null -> EmptyBlock("没有可用音源，请在设置中安装音源")
        !ready -> EmptyBlock("${source.displayName}：${source.status.describe()}，请检查音源设置")
        else -> when (destination) {
            Destination.Home -> HomePage(source, app.catalog, open)
            Destination.Search -> SearchPage(source, app.catalog, open)
            Destination.Playlists -> PlaylistsPage(source, app.catalog, signedIn, login, open)
            is Destination.Playlist -> PlaylistDetailPage(source, app.catalog, destination.ref, false, {})
            is Destination.Album -> ReleasePage(destination.ref, source, app.catalog, open)
            is Destination.Artist -> ReleasePage(destination.ref, source, app.catalog, open)
            Destination.Settings -> Unit
        }
    }
}
