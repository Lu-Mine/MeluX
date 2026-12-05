package io.github.lumine.melux.core.model

/** Catalog identities stay separate from the account and the plugin instance serving them. */
object ProviderIds {
    const val NETEASE = "netease"
    const val LOCAL = "local"
}

sealed interface ContentRef {
    val providerId: String
    val contentId: String
}

data class TrackRef(
    override val providerId: String,
    val trackId: String,
) : ContentRef {
    override val contentId: String get() = trackId

    init {
        require(providerId.isNotBlank() && trackId.isNotEmpty()) { "Blank track identity" }
    }
}

data class AlbumRef(
    override val providerId: String,
    val albumId: String,
) : ContentRef {
    override val contentId: String get() = albumId

    init {
        require(providerId.isNotBlank() && albumId.isNotEmpty()) { "Blank album identity" }
    }
}

data class ArtistRef(
    override val providerId: String,
    val artistId: String,
) : ContentRef {
    override val contentId: String get() = artistId

    init {
        require(providerId.isNotBlank() && artistId.isNotEmpty()) { "Blank artist identity" }
    }
}

data class PlaylistRef(
    override val providerId: String,
    val playlistId: String,
) : ContentRef {
    override val contentId: String get() = playlistId

    init {
        require(providerId.isNotBlank() && playlistId.isNotEmpty()) { "Blank playlist identity" }
    }
}

enum class ContentType(val wireName: String) {
    TRACK("track"),
    ALBUM("album"),
    ARTIST("artist"),
    PLAYLIST("playlist"),
}

val ContentRef.type: ContentType
    get() = when (this) {
        is TrackRef -> ContentType.TRACK
        is AlbumRef -> ContentType.ALBUM
        is ArtistRef -> ContentType.ARTIST
        is PlaylistRef -> ContentType.PLAYLIST
    }

@JvmInline
value class ProviderInstanceId(val value: String) {
    init {
        require(value.isNotBlank()) { "Blank provider instance id" }
    }
}

@JvmInline
value class ProviderAccountId(val value: String) {
    init {
        require(value.isNotBlank()) { "Blank provider account id" }
    }
}

/**
 * Reversible database key for an opaque source identity. External IDs keep Unicode, punctuation,
 * slashes and leading zeros, so components are encoded instead of concatenated.
 */
object ContentRefKey {
    private const val PREFIX = "melux:ref:v1:"
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun encode(providerId: String, contentId: String): String =
        PREFIX + component(providerId) + ":" + component(contentId)

    fun decode(key: String): Pair<String, String>? {
        if (!key.startsWith(PREFIX)) return null
        val components = key.removePrefix(PREFIX).split(':')
        if (components.size != 2) return null
        val decoded = runCatching {
            readComponent(components[0]) to readComponent(components[1])
        }.getOrNull() ?: return null
        // Reject non-canonical encodings instead of allowing aliases for one identity.
        return decoded.takeIf { (providerId, contentId) -> encode(providerId, contentId) == key }
    }

    private fun component(value: String): String = base64Url(value.encodeToByteArray())

    private fun readComponent(value: String): String = unbase64Url(value).decodeToString(throwOnInvalidSequence = true)

    private fun base64Url(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var index = 0
        while (index + 2 < bytes.size) {
            val chunk = (bytes[index].toInt() and 0xff shl 16) or
                (bytes[index + 1].toInt() and 0xff shl 8) or
                (bytes[index + 2].toInt() and 0xff)
            out.append(ALPHABET[chunk ushr 18 and 63])
                .append(ALPHABET[chunk ushr 12 and 63])
                .append(ALPHABET[chunk ushr 6 and 63])
                .append(ALPHABET[chunk and 63])
            index += 3
        }
        when (bytes.size - index) {
            1 -> {
                val chunk = bytes[index].toInt() and 0xff shl 16
                out.append(ALPHABET[chunk ushr 18 and 63]).append(ALPHABET[chunk ushr 12 and 63])
            }
            2 -> {
                val chunk = (bytes[index].toInt() and 0xff shl 16) or (bytes[index + 1].toInt() and 0xff shl 8)
                out.append(ALPHABET[chunk ushr 18 and 63])
                    .append(ALPHABET[chunk ushr 12 and 63])
                    .append(ALPHABET[chunk ushr 6 and 63])
            }
        }
        return out.toString()
    }

    private fun unbase64Url(value: String): ByteArray {
        val out = ByteArray(value.length * 3 / 4 + 3)
        var size = 0
        var buffer = 0
        var bits = 0
        for (char in value) {
            val index = ALPHABET.indexOf(char)
            require(index >= 0) { "Invalid key character" }
            buffer = buffer shl 6 or index
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[size++] = (buffer ushr bits and 0xff).toByte()
            }
        }
        require(bits < 6 || buffer and ((1 shl bits) - 1) == 0) { "Non-canonical key padding" }
        return out.copyOf(size)
    }
}
