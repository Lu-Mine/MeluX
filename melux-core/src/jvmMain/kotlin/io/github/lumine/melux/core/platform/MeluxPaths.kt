package io.github.lumine.melux.core.platform

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** All MeluX state lives under the per-user Windows application data directory. */
object MeluxPaths {
    val root: Path = Paths.get(
        System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"),
        "MeluX",
    )
    val database: Path = root.resolve("melux.db")
    val preferences: Path = root.resolve("melux.preferences_pb")
    val plugins: Path = root.resolve("plugins")
    val artwork: Path = root.resolve("artwork")

    fun ensureDirectories() {
        listOf(root, plugins, artwork).forEach(Files::createDirectories)
    }
}
