package io.github.lumine.melux.source.script

import java.awt.Toolkit
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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
        private val desktop by lazy {
            val display = runCatching { Toolkit.getDefaultToolkit().screenSize }.getOrNull()
            HostDevice(
                installationId = "",
                resolution = display?.let { "${it.width}x${it.height}" } ?: "1920x1080",
                osVersion = System.getProperty("os.version") ?: "unknown",
                model = "Windows Desktop",
                brand = "Microsoft",
                processName = "melux",
                pid = ProcessHandle.current().pid(),
                processEpoch = UUID.randomUUID().toString(),
                buildId = System.getProperty("os.build") ?: "unknown",
            )
        }

        fun system(installationId: String): HostDevice = desktop.copy(installationId = installationId)
    }
}

/** One stable installation identifier per source instance, never a hardware advertising ID. */
class InstallationIds(private val root: Path) {
    private val ids = ConcurrentHashMap<String, String>()

    fun of(instanceKey: String): String = ids.computeIfAbsent(instanceKey, ::load)

    private fun load(instanceKey: String): String {
        Files.createDirectories(root)
        val digest = MessageDigest.getInstance("SHA-256").digest(instanceKey.toByteArray(Charsets.UTF_8))
        val file = root.resolve(digest.joinToString("") { "%02x".format(it) })
        if (Files.isRegularFile(file)) return Files.readString(file).trim()
        // File locks serialize separate desktop processes. The JVM lock also covers managers
        // opened on the same directory in this process, where overlapping file locks would fail.
        return synchronized(creationLock) {
            FileChannel.open(root.resolve(".lock"), CREATE, WRITE).use { channel ->
                channel.lock().use {
                    if (Files.isRegularFile(file)) return@synchronized Files.readString(file).trim()
                    val value = UUID.randomUUID().toString()
                    val temporary = Files.createTempFile(root, ".id-", ".tmp")
                    try {
                        Files.writeString(temporary, value)
                        Files.move(temporary, file, ATOMIC_MOVE)
                    } finally {
                        Files.deleteIfExists(temporary)
                    }
                    value
                }
            }
        }
    }

    private companion object {
        val creationLock = Any()
    }
}
