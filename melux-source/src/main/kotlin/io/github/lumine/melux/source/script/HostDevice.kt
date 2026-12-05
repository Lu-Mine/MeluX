package io.github.lumine.melux.source.script

import java.awt.Toolkit
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.UUID

/** Bounded, non-identifying host facts a source may read through `context.device`. */
data class HostDevice(
    val installationId: String,
    val resolution: String,
    val osVersion: String,
    val model: String,
    val brand: String,
    val processName: String,
    val pid: Long,
    val processEpoch: String,
    val buildId: String,
) {
    companion object {
        private val processEpoch = UUID.randomUUID().toString()

        fun system(installationId: String): HostDevice {
            val display = runCatching { Toolkit.getDefaultToolkit().screenSize }.getOrNull()
            return HostDevice(
                installationId = installationId,
                resolution = display?.let { "${it.width}x${it.height}" } ?: "1920x1080",
                osVersion = System.getProperty("os.version") ?: "unknown",
                model = "Windows Desktop",
                brand = "Microsoft",
                processName = ProcessHandle.current().info().commandLine().orElse("melux"),
                pid = ProcessHandle.current().pid(),
                processEpoch = processEpoch,
                buildId = System.getProperty("os.build") ?: "unknown",
            )
        }
    }
}

/** One stable installation identifier per source instance, never a hardware advertising ID. */
class InstallationIds(private val root: Path) {
    fun of(instanceKey: String): String {
        Files.createDirectories(root)
        val digest = MessageDigest.getInstance("SHA-256").digest(instanceKey.toByteArray(Charsets.UTF_8))
        val file = root.resolve(digest.joinToString("") { "%02x".format(it) })
        if (Files.isRegularFile(file)) return Files.readString(file).trim()
        val value = UUID.randomUUID().toString()
        Files.writeString(file, value)
        return value
    }
}
