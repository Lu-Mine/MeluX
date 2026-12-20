package io.github.lumine.melux.source.script

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.github.lumine.melux.core.model.AlbumRef
import io.github.lumine.melux.core.model.ArtistRef
import io.github.lumine.melux.core.model.AudioResource
import io.github.lumine.melux.core.model.CachePolicy
import io.github.lumine.melux.core.model.ContentType
import io.github.lumine.melux.core.model.LyricFormat
import io.github.lumine.melux.core.model.PageRequest
import io.github.lumine.melux.core.model.PlaybackQuality
import io.github.lumine.melux.core.model.PlaylistEditAction
import io.github.lumine.melux.core.model.PlaylistRef
import io.github.lumine.melux.core.model.ProviderAccountId
import io.github.lumine.melux.core.model.ProviderInstanceId
import io.github.lumine.melux.core.model.SourceAccount
import io.github.lumine.melux.core.model.SourceAccountRef
import io.github.lumine.melux.core.model.SourceAlbum
import io.github.lumine.melux.core.model.SourceAlbumInfo
import io.github.lumine.melux.core.model.SourceArtist
import io.github.lumine.melux.core.model.SourceArtistExpertise
import io.github.lumine.melux.core.model.SourceArtistInfo
import io.github.lumine.melux.core.model.SourceCategory
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.core.model.SourceFeedCard
import io.github.lumine.melux.core.model.SourceFeedLayout
import io.github.lumine.melux.core.model.SourceFeedPage
import io.github.lumine.melux.core.model.SourceFeedSection
import io.github.lumine.melux.core.model.SourceFeedTarget
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.model.SourceLyrics
import io.github.lumine.melux.core.model.SourcePage
import io.github.lumine.melux.core.model.SourcePlaylist
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.core.model.TrackRef
import io.github.lumine.melux.core.model.type
import java.security.MessageDigest

/** Validates untrusted catalog values before the UI, database or navigation can consume them. */
internal class ScriptContentParser(
    private val providerId: String,
    private val apiVersion: Int,
    private val playlistActions: Set<PlaylistEditAction>,
    private val features: Map<String, Set<String>> = emptyMap(),
    private val featureRoutes: Set<String> = emptySet(),
    private val artworkAllowed: (String) -> Boolean = { true },
    private val audioUrlResolver: (String) -> ResolvedAudioTarget = { url -> ResolvedAudioTarget(url) },
    private val headersValidator: (Map<String, String>) -> Unit = {},
    private val clockEpochMs: () -> Long = System::currentTimeMillis,
) {
    internal data class ResolvedAudioTarget(
        val url: String,
        val sizeBytes: Long? = null,
    )
    fun track(value: JsonObject): Track {
        if (apiVersion == 1) return legacyTrack(value)
        val artists = optionalArray(value, "artists", 50).map { element ->
            if (element.isJsonPrimitive) {
                SourceArtist(string(element, 1000))
            } else {
                val artist = element.asJsonObject
                SourceArtist(text(artist, "name", 1000), optionalId(artist, "artistId")?.let { ArtistRef(providerId, it) })
            }
        }
        val album = value.get("album")?.takeUnless { it.isJsonNull }?.let { element ->
            if (element.isJsonPrimitive) {
                SourceAlbum(string(element, 1000, allowEmpty = true))
            } else {
                val info = element.asJsonObject
                SourceAlbum(text(info, "title", 1000, allowEmpty = true), optionalId(info, "albumId")?.let { AlbumRef(providerId, it) })
            }
        } ?: SourceAlbum("")
        return Track(
            ref = TrackRef(providerId, text(value, "trackId", 2048)),
            title = text(value, "title", 1000),
            artists = artists,
            album = album,
            durationMs = optionalLong(value, "durationMs") ?: 0L,
            artworkUrl = artwork(value),
            isrc = optionalText(value, "isrc", 100),
            version = optionalText(value, "version", 1000),
            explicit = optionalBoolean(value, "explicit") ?: false,
        )
    }

    private fun legacyTrack(value: JsonObject): Track {
        val trackId = value.get("trackId")?.asString?.takeIf { it.isNotEmpty() && it.length <= 2048 } ?: invalid()
        val title = value.get("title")?.asString?.takeIf { it.isNotBlank() && it.length <= 1000 } ?: invalid()
        val artists = value.getAsJsonArray("artists")?.take(50)?.map { element ->
            if (element.isJsonPrimitive) element.asString else element.asJsonObject.get("name")?.asString ?: invalid()
        }.orEmpty()
        val album = value.get("album")?.let { if (it.isJsonPrimitive) it.asString else it.asJsonObject.get("title")?.asString }.orEmpty()
        val duration = value.get("durationMs")?.asLong ?: 0L
        if (duration < 0 || artists.any { it.length > 1000 }) invalid()
        return Track(
            ref = TrackRef(providerId, trackId),
            title = title,
            artists = artists.map { SourceArtist(it) },
            album = SourceAlbum(album),
            durationMs = duration,
            artworkUrl = artwork(value),
            isrc = value.get("isrc")?.asString,
            version = value.get("version")?.asString,
            explicit = value.get("explicit")?.asBoolean ?: false,
        )
    }

    fun album(value: JsonObject): SourceAlbumInfo = SourceAlbumInfo(
        ref = AlbumRef(providerId, text(value, "albumId", 2048)),
        title = text(value, "title", 1000),
        artworkUrl = artwork(value),
        artists = optionalArray(value, "artists", 50).map { element ->
            if (element.isJsonPrimitive) {
                SourceArtist(string(element, 1000))
            } else {
                val artist = element.asJsonObject
                SourceArtist(text(artist, "name", 1000), optionalId(artist, "artistId")?.let { ArtistRef(providerId, it) })
            }
        },
        trackCount = count(value, "trackCount"),
        description = optionalText(value, "description", 10_000),
        publishedAtMs = value.get("publishedAtMs")?.takeUnless { it.isJsonNull }?.asLong?.also { if (it < 0) invalid() },
    )

    fun artist(value: JsonObject): SourceArtistInfo = SourceArtistInfo(
        ref = ArtistRef(providerId, text(value, "artistId", 2048)),
        name = text(value, "name", 1000),
        artworkUrl = artwork(value),
        description = optionalText(value, "description", 10_000),
        alternateNames = optionalArray(value, "alternateNames", 20).map { string(it, 1000) },
        trackCount = optionalInt(value, "trackCount"),
        albumCount = optionalInt(value, "albumCount"),
        musicVideoCount = optionalInt(value, "musicVideoCount"),
        identities = optionalArray(value, "identities", 50).map { string(it, 1000) },
        expertise = optionalArray(value, "expertise", 50).map { element ->
            val item = element.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
            SourceArtistExpertise(text(item, "name", 1000), optionalInt(item, "count"))
        },
        translatedNames = optionalArray(value, "translatedNames", 20).map { string(it, 1000) },
        aliases = optionalArray(value, "aliases", 50).map { string(it, 1000) },
    )

    fun playlist(value: JsonObject): SourcePlaylist {
        val actions = optionalArray(value, "editableActions", PlaylistEditAction.entries.size).map { element ->
            PlaylistEditAction.entries.firstOrNull { it.wireName == string(element, 50) } ?: invalid()
        }.toSet()
        if (!playlistActions.containsAll(actions)) invalid()
        return SourcePlaylist(
            ref = PlaylistRef(providerId, text(value, "playlistId", 2048)),
            title = text(value, "title", 1000),
            artworkUrl = artwork(value),
            creatorName = optionalText(value, "creatorName", 1000).orEmpty(),
            trackCount = count(value, "trackCount"),
            description = optionalText(value, "description", 10_000),
            editableActions = actions,
            playCount = optionalLong(value, "playCount"),
            subtitle = optionalText(value, "subtitle", 1000),
        )
    }

    fun item(value: JsonObject, expected: ContentType? = null): SourceItem {
        val type = ContentType.entries.firstOrNull { it.wireName == text(value, "type", 30) } ?: invalid()
        if (expected != null && type != expected) invalid()
        val payload = value.get(type.wireName)?.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
        return when (type) {
            ContentType.TRACK -> SourceItem.TrackItem(track(payload))
            ContentType.PLAYLIST -> SourceItem.PlaylistItem(playlist(payload))
            ContentType.ALBUM -> SourceItem.AlbumItem(album(payload))
            ContentType.ARTIST -> SourceItem.ArtistItem(artist(payload))
        }
    }

    fun feed(value: JsonObject, request: PageRequest = PageRequest()): SourceFeedPage {
        val sections = array(value, "sections", 30).map { element ->
            val section = element.asJsonObject
            val layout = SourceFeedLayout.entries.firstOrNull { it.name.equals(text(section, "layout", 30), true) } ?: invalid()
            val expected = when (layout) {
                SourceFeedLayout.PLAYLISTS -> ContentType.PLAYLIST
                SourceFeedLayout.TRACKS -> ContentType.TRACK
                SourceFeedLayout.ALBUMS -> ContentType.ALBUM
                SourceFeedLayout.ARTISTS -> ContentType.ARTIST
                else -> null
            }
            val cards = optionalArray(section, "cards", if (layout == SourceFeedLayout.HERO) 30 else 100)
                .map { card(it.asJsonObject, layout, expected) }
            if (cards.isNotEmpty() && layout == SourceFeedLayout.TRACKS) invalid()
            if (cards.map { it.id }.distinct().size != cards.size) invalid()
            SourceFeedSection(
                id = text(section, "id", 2048),
                title = text(section, "title", 1000, allowEmpty = true),
                layout = layout,
                items = array(section, "items", 100).map { item(it.asJsonObject, expected) },
                cards = cards,
            )
        }
        if (sections.map { it.id }.distinct().size != sections.size) invalid()
        val categories = optionalArray(value, "categories", 100).map { element ->
            val category = element.asJsonObject
            SourceCategory(text(category, "id", 2048), text(category, "title", 1000))
        }
        if (categories.map { it.id }.distinct().size != categories.size) invalid()
        val hasMore = optionalBoolean(value, "hasMore") ?: false
        val cursor = cursor(value)
        if (hasMore && (cursor == request.cursor || cursor == null && sections.isEmpty())) invalid()
        return SourceFeedPage(sections, categories, hasMore, cursor)
    }

    private fun card(value: JsonObject, layout: SourceFeedLayout, expected: ContentType?): SourceFeedCard {
        val raw = value.get("target")?.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
        val target = when (text(raw, "kind", 30)) {
            "content" -> {
                val ref = raw.get("contentRef")?.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
                if (ref.has("providerId") && text(ref, "providerId", 2048) != providerId) invalid()
                val type = ContentType.entries.firstOrNull { it.wireName == text(ref, "type", 30) } ?: invalid()
                val key = text(ref, "contentId", 2048)
                SourceFeedTarget.Content(
                    when (type) {
                        ContentType.TRACK -> TrackRef(providerId, key)
                        ContentType.ALBUM -> AlbumRef(providerId, key)
                        ContentType.ARTIST -> ArtistRef(providerId, key)
                        ContentType.PLAYLIST -> PlaylistRef(providerId, key)
                    },
                )
            }
            "route" -> {
                val route = text(raw, "route", 200).also { if (it !in featureRoutes) invalid() }
                val fields = parameters(raw)
                if (fields.size() > 10) invalid()
                SourceFeedTarget.Route(route, fields.entrySet().associate { (key, entry) ->
                    key to string(entry, 2048, allowEmpty = true)
                })
            }
            "radio" -> {
                if ("personalRadio" !in features["discovery"].orEmpty()) invalid()
                val seeds = optionalArray(raw, "seedIds", 100).map { string(it, 2048) }
                if (seeds.distinct().size != seeds.size) invalid()
                val similar = optionalBoolean(raw, "similar") ?: false
                if (similar && seeds.isEmpty()) invalid()
                SourceFeedTarget.Radio(seeds, similar)
            }
            "queue" -> {
                val feature = text(raw, "feature", 80)
                val action = text(raw, "action", 80)
                if (action !in features[feature].orEmpty()) invalid()
                // The desktop queue model currently carries string parameters. Structured
                // playback plans can still appear on otherwise browsable feed cards.
                val fields = parameters(raw).entrySet().filter { (_, entry) ->
                    entry.isJsonPrimitive && entry.asJsonPrimitive.isString
                }.associate { (key, entry) -> key to string(entry, 2048, allowEmpty = true) }
                SourceFeedTarget.Queue(feature, action, fields)
            }
            else -> invalid()
        }
        if (layout != SourceFeedLayout.HERO) {
            val ref = (target as? SourceFeedTarget.Content)?.ref ?: invalid()
            if (expected != null && ref.type != expected) invalid()
        }
        val titleMaxLines = (optionalLong(value, "titleMaxLines") ?: 2L).also { if (it !in 1L..2L) invalid() }.toInt()
        return SourceFeedCard(
            id = text(value, "id", 2048),
            title = text(value, "title", 1000, allowEmpty = layout != SourceFeedLayout.HERO),
            artworkUrl = artwork(value),
            subtitle = optionalText(value, "subtitle", 1000).orEmpty(),
            iconUrl = artwork(value, "iconUrl"),
            target = target,
            coverCaptions = optionalArray(value, "coverCaptions", 10).map { string(it, 1000, allowEmpty = true) },
            detail = optionalText(value, "detail", 1000),
            titleMaxLines = titleMaxLines,
        )
    }

    private fun parameters(value: JsonObject): JsonObject {
        val raw = value.get("parameters")?.takeUnless { it.isJsonNull } ?: return JsonObject()
        if (!raw.isJsonObject || raw.toString().length > 32_768 || raw.asJsonObject.has("\$continuation")) invalid()
        return raw.asJsonObject.also { fields ->
            if (fields.keySet().any { !PARAMETER_KEY.matches(it) || it == "providerId" }) invalid()
        }
    }

    fun account(value: JsonObject, instanceId: ProviderInstanceId, version: String): SourceAccount {
        val accountId = text(value, "accountId", 2048)
        val revision = optionalText(value, "sessionRevision", 4096).orEmpty()
        val digest = MessageDigest.getInstance("SHA-256").digest("$version|$accountId|$revision".toByteArray())
            .joinToString("") { "%02x".format(it) }
        return SourceAccount(
            ref = SourceAccountRef(instanceId, ProviderAccountId(accountId)),
            displayName = text(value, "displayName", 1000),
            avatarUrl = artwork(value, "avatarUrl"),
            sessionRevision = digest,
        )
    }

    fun <T> page(value: JsonObject, request: PageRequest, parse: (JsonObject) -> T): SourcePage<T> {
        val values = array(value, "items", request.limit)
        val hasMore = optionalBoolean(value, "hasMore") ?: false
        val cursor = cursor(value)
        if (hasMore && (values.size() == 0 || cursor != null && cursor == request.cursor)) invalid()
        return SourcePage(values.map { parse(it.asJsonObject) }, hasMore, cursor)
    }

    fun boolean(value: JsonElement): Boolean =
        value.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: invalid()

    fun quality(element: JsonElement): PlaybackQuality {
        if (element.isJsonPrimitive) {
            return PlaybackQuality.fromId(string(element, 64))
        }
        val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
        val id = text(obj, "id", 64)
        val base = PlaybackQuality.fromId(id)
        val label = optionalText(obj, "label", 128)?.takeIf(String::isNotBlank) ?: base.label
        val bitrateKbps = optionalPositiveInt(obj, "bitrateKbps") ?: base.bitrateKbps
        val codec = (optionalText(obj, "codec", 32) ?: optionalText(obj, "format", 32))
            ?.takeIf(String::isNotBlank) ?: base.codec
        val lossless = optionalBoolean(obj, "lossless") ?: base.lossless
        val hiRes = optionalBoolean(obj, "hiRes") ?: base.hiRes
        return PlaybackQuality(
            id = id,
            label = label,
            bitrateKbps = bitrateKbps,
            codec = codec,
            lossless = lossless,
            hiRes = hiRes,
        )
    }

    fun qualitiesPage(value: JsonElement): Pair<List<PlaybackQuality>, String?> {
        val (array, nextCursor) = when {
            value.isJsonArray -> value.asJsonArray to null
            value.isJsonObject -> {
                val obj = value.asJsonObject
                val items = array(obj, "items", MAX_QUALITIES)
                val next = optionalText(obj, "nextCursor", 128)?.also { if (it.isEmpty()) invalid() }
                items to next
            }
            else -> invalid()
        }
        if (array.size() > MAX_QUALITIES) invalid()
        val parsed = array.map(::quality)
        return parsed to nextCursor
    }

    fun audioResource(value: JsonObject): AudioResource {
        val rawUrl = optionalNonBlankText(value, "uri", 8192)
            ?: optionalNonBlankText(value, "url", 8192)
            ?: invalid()
        val resolvedTarget = try {
            audioUrlResolver(rawUrl)
        } catch (error: SourceException) {
            if (error.code == SourceErrorCode.PLUGIN) {
                throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Source returned an invalid audio resource")
            }
            throw error
        }
        val qualityElement = value.get("quality") ?: invalid()
        val quality = quality(qualityElement)
        val headers = parseHeaders(value)
        try {
            headersValidator(headers)
        } catch (error: SourceException) {
            if (error.code == SourceErrorCode.PLUGIN) {
                throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Source returned invalid audio headers")
            }
            throw error
        }
        val mimeType = optionalText(value, "mimeType", 100)?.also { if (it.isBlank()) invalid() }
        val bitrateKbps = optionalPositiveInt(value, "bitrateKbps") ?: quality.bitrateKbps
        val durationMs = optionalLong(value, "durationMs")
        val expiresAtEpochMs = (optionalLong(value, "expiresAtMs") ?: optionalLong(value, "expiresAtEpochMs"))
            ?.also { if (it <= clockEpochMs()) invalid() }
        val reportedSize = (optionalLong(value, "contentLength") ?: optionalLong(value, "sizeBytes"))
            ?.also { if (it <= 0L) invalid() }
        val sizeBytes = resolvedTarget.sizeBytes ?: reportedSize
        val contentId = optionalText(value, "contentId", 256)?.also { if (it.isBlank()) invalid() }
        val cachePolicy = parseCachePolicy(value)
        return AudioResource(
            url = resolvedTarget.url,
            quality = quality,
            headers = headers,
            mimeType = mimeType,
            bitrateKbps = bitrateKbps,
            durationMs = durationMs,
            expiresAtEpochMs = expiresAtEpochMs,
            cachePolicy = cachePolicy,
            sizeBytes = sizeBytes,
            contentId = contentId,
        )
    }

    fun optionalAvailableQualities(value: JsonObject): List<PlaybackQuality> {
        val raw = value.get("availableQualities")?.takeUnless { it.isJsonNull } ?: return emptyList()
        val arr = raw.takeIf { it.isJsonArray }?.asJsonArray ?: invalid()
        if (arr.size() > MAX_QUALITIES) invalid()
        val seen = LinkedHashMap<String, PlaybackQuality>()
        arr.forEach { element ->
            val q = quality(element)
            seen.putIfAbsent(q.id, q)
        }
        return seen.values.toList()
    }

    fun lyrics(value: JsonObject): SourceLyrics {
        val rawText = optionalText(value, "text", MAX_LYRIC_LENGTH)
        val explicitLrc = optionalText(value, "lrc", MAX_LYRIC_LENGTH)
        val translatedLrc = optionalText(value, "translatedLrc", MAX_LYRIC_LENGTH)
            ?: optionalText(value, "translation", MAX_LYRIC_LENGTH)
        val romanizedLrc = optionalText(value, "romanizedLrc", MAX_LYRIC_LENGTH)
            ?: optionalText(value, "romanization", MAX_LYRIC_LENGTH)
            ?: optionalText(value, "romalrc", MAX_LYRIC_LENGTH)
        val explicitVerbatim = optionalText(value, "verbatimText", MAX_LYRIC_LENGTH)
            ?: optionalText(value, "verbatim", MAX_LYRIC_LENGTH)
            ?: optionalText(value, "yrc", MAX_LYRIC_LENGTH)
            ?: optionalText(value, "ttml", MAX_LYRIC_LENGTH)
            ?: optionalText(value, "qrc", MAX_LYRIC_LENGTH)
        val isPureMusic = optionalBoolean(value, "isPureMusic") ?: optionalBoolean(value, "pureMusic") ?: false
        val offsetMs = optionalSignedLong(value, "offsetMs", -MAX_LYRIC_OFFSET_MS..MAX_LYRIC_OFFSET_MS) ?: 0L
        val sourceName = optionalText(value, "sourceName", 100)?.takeIf(String::isNotBlank)
        val explicitFormat = optionalText(value, "format", 32)?.let { raw ->
            LyricFormat.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: invalid()
        }

        if (rawText == null && explicitLrc == null && explicitVerbatim == null && !isPureMusic) {
            invalid()
        }

        val (lrc, verbatimText, format) = if (explicitLrc == null && explicitVerbatim == null && rawText != null) {
            val resolvedFormat = explicitFormat ?: SourceLyrics.inferFormat(rawText, null)
            if (resolvedFormat == LyricFormat.YRC || resolvedFormat == LyricFormat.TTML || resolvedFormat == LyricFormat.QRC) {
                Triple(null, rawText, resolvedFormat)
            } else {
                Triple(rawText, null, resolvedFormat)
            }
        } else {
            val lrcText = explicitLrc ?: rawText
            val resolvedFormat = explicitFormat ?: SourceLyrics.inferFormat(lrcText, explicitVerbatim)
            Triple(lrcText, explicitVerbatim, resolvedFormat)
        }

        return SourceLyrics(
            lrc = lrc,
            translatedLrc = translatedLrc,
            romanizedLrc = romanizedLrc,
            verbatimText = verbatimText,
            format = format,
            offsetMs = offsetMs,
            isPureMusic = isPureMusic,
            sourceName = sourceName,
        )
    }

    private fun parseHeaders(value: JsonObject): Map<String, String> {
        val raw = value.get("headers")?.takeUnless { it.isJsonNull } ?: return emptyMap()
        if (!raw.isJsonObject) invalid()
        val obj = raw.asJsonObject
        if (obj.size() > 32) invalid()
        val result = LinkedHashMap<String, String>(obj.size())
        obj.entrySet().forEach { (key, entry) ->
            if (!entry.isJsonPrimitive || !entry.asJsonPrimitive.isString) invalid()
            result[key] = entry.asString
        }
        return result
    }

    private fun parseCachePolicy(value: JsonObject): CachePolicy {
        val raw = value.get("cachePolicy")?.takeUnless { it.isJsonNull } ?: return CachePolicy.ALLOW_CACHE
        return when (string(raw, 32)) {
            "ALLOW", "ALLOW_CACHE" -> CachePolicy.ALLOW_CACHE
            "NO_STORE" -> CachePolicy.NO_STORE
            else -> invalid()
        }
    }

    private fun optionalPositiveInt(value: JsonObject, key: String): Int? = optionalLong(value, key)?.let {
        if (it <= 0L || it > Int.MAX_VALUE) invalid()
        it.toInt()
    }

    private fun optionalSignedLong(value: JsonObject, key: String, range: LongRange): Long? =
        value.get(key)?.takeUnless { it.isJsonNull }?.let {
            if (!it.isJsonPrimitive || !it.asJsonPrimitive.isNumber) invalid()
            try {
                it.asBigDecimal.toBigIntegerExact().longValueExact().also { number ->
                    if (number !in range) invalid()
                }
            } catch (_: ArithmeticException) {
                invalid()
            }
        }

    private fun optionalNonBlankText(value: JsonObject, key: String, max: Int): String? =
        value.get(key)?.takeUnless { it.isJsonNull }?.let { string(it, max, allowEmpty = false) }

    /** Artwork outside the source's network grants is dropped without opening a connection. */
    private fun artwork(value: JsonObject, key: String = "artworkUrl"): String {
        val url = optionalText(value, key, 8192).orEmpty()
        if (url.isEmpty()) return ""
        return if (artworkAllowed(url)) url else ""
    }

    private fun optionalInt(value: JsonObject, key: String): Int? = optionalLong(value, key)?.let {
        if (it > Int.MAX_VALUE) invalid()
        it.toInt()
    }

    private fun cursor(value: JsonObject): String? = optionalText(value, "nextCursor", 4096)?.also { if (it.isEmpty()) invalid() }

    private fun count(value: JsonObject, key: String): Int =
        (optionalLong(value, key) ?: 0L).also { if (it > Int.MAX_VALUE) invalid() }.toInt()

    private fun optionalLong(value: JsonObject, key: String): Long? = value.get(key)?.takeUnless { it.isJsonNull }?.let {
        if (!it.isJsonPrimitive || !it.asJsonPrimitive.isNumber) invalid()
        try {
            it.asBigDecimal.toBigIntegerExact().longValueExact().also { number -> if (number < 0) invalid() }
        } catch (_: ArithmeticException) {
            invalid()
        }
    }

    private fun optionalBoolean(value: JsonObject, key: String): Boolean? = value.get(key)?.takeUnless { it.isJsonNull }?.let(::boolean)

    private fun text(value: JsonObject, key: String, max: Int, allowEmpty: Boolean = false): String =
        string(value.get(key) ?: invalid(), max, allowEmpty)

    private fun optionalText(value: JsonObject, key: String, max: Int): String? =
        value.get(key)?.takeUnless { it.isJsonNull }?.let { string(it, max, allowEmpty = true) }

    private fun optionalId(value: JsonObject, key: String): String? = optionalText(value, key, 2048)?.also { if (it.isBlank()) invalid() }

    private fun string(value: JsonElement, max: Int, allowEmpty: Boolean = false): String {
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString) invalid()
        return value.asString.also { if (it.length > max || !allowEmpty && it.isBlank()) invalid() }
    }

    private fun array(value: JsonObject, key: String, max: Int): JsonArray =
        value.get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.also { if (it.size() > max) invalid() } ?: invalid()

    private fun optionalArray(value: JsonObject, key: String, max: Int): JsonArray =
        if (value.get(key)?.isJsonNull != false) JsonArray() else array(value, key, max)

    private fun invalid(): Nothing = throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Source returned invalid data")

    private companion object {
        val PARAMETER_KEY = Regex("[A-Za-z][A-Za-z0-9_]{0,39}")
        const val MAX_QUALITIES = 32
        const val MAX_LYRIC_LENGTH = 512_000
        const val MAX_LYRIC_OFFSET_MS = 300_000L
    }
}
