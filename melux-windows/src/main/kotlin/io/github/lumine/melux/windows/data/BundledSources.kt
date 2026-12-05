package io.github.lumine.melux.windows.data

import io.github.lumine.melux.source.script.BundledSource
import io.github.lumine.melux.source.script.SourceManager
import java.security.MessageDigest

/**
 * The NetEase package MeluX ships with. The digest is verified before installation, so a tampered
 * or stale resource is skipped instead of being installed.
 */
object BundledSources {
    const val NETEASE_PACKAGE_ID = "org.meilox.source.netease"
    const val NETEASE_SHA256 = "97591b04b704e476493d5d7aa6a1758746ef14a0a5ec5e08c90faaa35f569713"

    private const val NETEASE_RESOURCE = "/music-sources/netease.meisource"

    fun neteaseBytes(): ByteArray? =
        BundledSources::class.java.getResourceAsStream(NETEASE_RESOURCE)?.use { it.readBytes() }

    fun netease(): BundledSource? = neteaseBytes()?.let { BundledSource(NETEASE_PACKAGE_ID, it, NETEASE_SHA256) }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Installs the shipped package once. Never throws: a failed provisioning must not stop startup. */
    suspend fun provision(manager: SourceManager) {
        val bundled = netease() ?: return
        runCatching { manager.provisionBundled(bundled) }
    }
}
