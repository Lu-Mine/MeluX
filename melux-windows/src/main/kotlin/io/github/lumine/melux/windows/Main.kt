package io.github.lumine.melux.windows

import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import io.github.lumine.melux.core.di.coreModule
import io.github.lumine.melux.core.db.MeluxDatabase
import io.github.lumine.melux.playback.PlaybackCoordinator
import io.github.lumine.melux.playback.cache.HttpRangeAudioCache
import io.github.lumine.melux.playback.di.playbackModule
import io.github.lumine.melux.source.di.sourceModule
import io.github.lumine.melux.windows.di.appModule
import io.github.lumine.melux.windows.ui.DesktopShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import org.koin.dsl.koinApplication
import java.awt.Dimension

fun main() {
    val graph = koinApplication { modules(coreModule, sourceModule, playbackModule, appModule) }
    try {
        application {
            Window(onCloseRequest = ::exitApplication, title = "MeluX", undecorated = true,
                state = rememberWindowState(position = WindowPosition(Alignment.Center), width = 1152.dp, height = 744.dp)) {
                remember(window) { window.minimumSize = Dimension(640, 480) }
                DesktopShell(window, graph.koin, ::exitApplication)
            }
        }
    } finally {
        runCatching { graph.koin.get<PlaybackCoordinator>().close() }
        runCatching { graph.koin.get<HttpRangeAudioCache>().close() }
        graph.koin.get<CoroutineScope>().cancel()
        graph.koin.get<MeluxDatabase>().close()
        graph.close()
    }
}
