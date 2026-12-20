package io.github.lumine.melux.source.script

import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import io.github.lumine.melux.core.model.AccountCapability
import io.github.lumine.melux.core.model.AlbumCapability
import io.github.lumine.melux.core.model.AlbumRef
import io.github.lumine.melux.core.model.ArtistCapability
import io.github.lumine.melux.core.model.ArtistRef
import io.github.lumine.melux.core.model.AudioHandle
import io.github.lumine.melux.core.model.CatalogCapability
import io.github.lumine.melux.core.model.CollectionCapability
import io.github.lumine.melux.core.model.ContentRef
import io.github.lumine.melux.core.model.ContentType
import io.github.lumine.melux.core.model.FeedCapability
import io.github.lumine.melux.core.model.FeedKind
import io.github.lumine.melux.core.model.LibraryCapability
import io.github.lumine.melux.core.model.LibraryCollection
import io.github.lumine.melux.core.model.LikeCapability
import io.github.lumine.melux.core.model.LyricsCapability
import io.github.lumine.melux.core.model.MusicProvider
import io.github.lumine.melux.core.model.PageRequest
import io.github.lumine.melux.core.model.PlaybackCapability
import io.github.lumine.melux.core.model.PlaybackQuality
import io.github.lumine.melux.core.model.PlaybackResolution
import io.github.lumine.melux.core.model.PlaylistCapability
import io.github.lumine.melux.core.model.PlaylistEditAction
import io.github.lumine.melux.core.model.PlaylistRef
import io.github.lumine.melux.core.model.ProviderInstanceId
import io.github.lumine.melux.core.model.SourceAccount
import io.github.lumine.melux.core.model.SourceAlbumInfo
import io.github.lumine.melux.core.model.SourceArtistInfo
import io.github.lumine.melux.core.model.SourceCapability
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.core.model.SourceFeedPage
import io.github.lumine.melux.core.model.SourceItem
import io.github.lumine.melux.core.model.SourceLyrics
import io.github.lumine.melux.core.model.SourcePage
import io.github.lumine.melux.core.model.SourcePlaylist
import io.github.lumine.melux.core.model.SourceStatus
import io.github.lumine.melux.core.model.Track
import io.github.lumine.melux.core.model.TrackRef
import io.github.lumine.melux.core.model.TypedSearchCapability
import io.github.lumine.melux.core.model.type
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Capability adapter over one installed `.meisource` package. */
class ScriptMusicProvider internal constructor(
    val manifest: PluginManifest,
    private val script: String,
    private val runtime: ScriptRuntime,
    private val network: ScriptNetworkPolicy,
    private val state: () -> PluginState,
    private val saveState: (PluginState) -> Unit,
    private val isCurrent: () -> Boolean,
    private val artworkDirectory: File,
    private val assetsDirectory: File? = null,
) : MusicProvider, CatalogCapability, PlaybackCapability, LyricsCapability, TypedSearchCapability,
    AlbumCapability, ArtistCapability, PlaylistCapability, FeedCapability, AccountCapability,
    LibraryCapability, LikeCapability, CollectionCapability, SourceFeatureCapability {

    override val id: String = manifest.providerId
    override val instanceId = ProviderInstanceId(manifest.instanceId)
    override val displayName: String = manifest.name
    override val version: String = manifest.version
    override val capabilities: Set<SourceCapability> = manifest.sourceCapabilities
    override val searchTypes: Set<ContentType> = ContentType.entries.filter { it.wireName in manifest.searchTypes }.toSet()
    override val collections: Set<LibraryCollection> = LibraryCollection.entries.filter { it.operation in manifest.capabilities }.toSet()
    override val collectionTypes: Set<ContentType> = ContentType.entries.filter { it.wireName in manifest.collectionTypes }.toSet()
    override val feedKinds: Set<FeedKind> = FeedKind.entries.filter { it.operation in manifest.capabilities }.toSet()
    override val canReadLikes: Boolean get() = "track.liked" in manifest.capabilities
    override val canWriteLikes: Boolean get() = "track.like" in manifest.capabilities
    override val canReadCollections: Boolean get() = "collection.saved" in manifest.capabilities
    override val canWriteCollections: Boolean get() = "collection.save" in manifest.capabilities
    override val features: Map<String, Set<String>> = manifest.features
    val configFields: List<PluginConfigField> get() = manifest.config

    /** Opaque per-session cache namespace; never exposes credentials or raw account identifiers. */
    val cacheScope: String get() = sessionFingerprint(state()) ?: "anonymous"

    private val sessionRevision = MutableStateFlow(sessionFingerprint(state()))
    override val accountRevision: Flow<String?> = sessionRevision.asStateFlow()

    private val operations = Mutex()
    private val parser = ScriptContentParser(
        providerId = id,
        apiVersion = manifest.apiVersion,
        playlistActions = PlaylistEditAction.entries.filter { it.operation in manifest.capabilities }.toSet(),
        features = manifest.features,
        featureRoutes = manifest.featureRoutes,
        artworkAllowed = { url -> runCatching { network.validateUrl(url) }.isSuccess },
        audioUrlResolver = ::resolveAudioTarget,
        headersValidator = network::validateHeaders,
    )

    @Volatile
    private var verifiedAccountId: String? = null

    override val status: SourceStatus
        get() = when {
            !state().enabled || !isCurrent() -> SourceStatus.DISABLED
            !manifest.supported -> SourceStatus.INCOMPATIBLE
            manifest.config.any { it.required && state().config[it.key].isNullOrBlank() } -> SourceStatus.NEEDS_CONFIGURATION
            else -> SourceStatus.READY
        }

    /** Downloads one artwork URL through this source's grants into the host cache. */
    suspend fun artwork(url: String): File? {
        if (url.isBlank()) return null
        return try {
            network.artwork(url, artworkDirectory, ::ensureCurrent)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun getTrack(ref: TrackRef): Track? {
        requireRef(ref)
        val result = try {
            invoke("catalog.track", refParams("trackId", ref))
        } catch (error: SourceException) {
            if (error.code == SourceErrorCode.NOT_FOUND) return null
            throw error
        }
        if (result.isJsonNull) return null
        return parser.track(result.asJsonObject).also { if (it.ref != ref) invalid() }
    }

    override suspend fun resolvePlayback(
        trackRef: TrackRef,
        preferredQuality: PlaybackQuality?,
    ): PlaybackResolution {
        requireRef(trackRef)
        val requested = (preferredQuality ?: PlaybackQuality.EXHIGH).id
        val result = resolvePlaybackJson(trackRef, requested)
        val parsed = parser.audioResource(result)
        val handle = AudioHandle("melux-audio://${instanceId.value}/${UUID.randomUUID()}")
        val resource = parsed.copy(handle = handle)
        val declaredQualities = parser.optionalAvailableQualities(result)
        val availableQualities = if (declaredQualities.isNotEmpty()) declaredQualities else listOf(resource.quality)
        return PlaybackResolution(
            trackRef = trackRef,
            resource = resource,
            availableQualities = availableQualities,
            selectedQuality = resource.quality,
            resolvedTrackRef = trackRef,
            providerId = id,
            instanceId = instanceId,
        )
    }

    override suspend fun listQualities(trackRef: TrackRef): List<PlaybackQuality> {
        requireRef(trackRef)
        if ("playback.qualities" !in manifest.capabilities) return emptyList()
        val collected = LinkedHashMap<String, PlaybackQuality>()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        repeat(MAX_QUALITY_SEGMENTS) {
            val raw = invoke(
                "playback.qualities",
                refParams("trackId", trackRef).apply {
                    cursor?.let { addProperty("cursor", it) }
                },
            )
            val (pageItems, nextCursor) = parser.qualitiesPage(raw)
            pageItems.forEach { quality ->
                collected.putIfAbsent(quality.id, quality)
                if (collected.size > MAX_QUALITIES) invalid()
            }
            if (nextCursor == null) return collected.values.toList()
            if (!seenCursors.add(nextCursor)) invalid()
            cursor = nextCursor
        }
        invalid()
    }

    override suspend fun getLyrics(trackRef: TrackRef): SourceLyrics? {
        requireRef(trackRef)
        val result = try {
            invoke("lyrics.get", refParams("trackId", trackRef))
        } catch (error: SourceException) {
            if (error.code == SourceErrorCode.NOT_FOUND) return null
            throw error
        }
        if (result.isJsonNull) return null
        val obj = result.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
        val parsed = parser.lyrics(obj)
        return if (parsed.sourceName == null) parsed.copy(sourceName = displayName) else parsed
    }

    private suspend fun resolvePlaybackJson(ref: TrackRef, quality: String): JsonObject {
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        repeat(MAX_QUALITY_SEGMENTS) {
            val raw = invoke(
                "playback.resolve",
                JsonObject().apply {
                    addProperty("trackId", ref.trackId)
                    addProperty("quality", quality)
                    cursor?.let { addProperty("cursor", it) }
                },
            )
            val obj = raw.takeIf { it.isJsonObject }?.asJsonObject ?: invalid()
            if (obj.has("uri") || obj.has("url")) return obj
            val next = obj.get("nextCursor")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString ?: invalid()
            if (next.length !in 1..128 || !seenCursors.add(next)) invalid()
            cursor = next
        }
        invalid()
    }

    private fun resolveAudioTarget(rawUrl: String): ScriptContentParser.ResolvedAudioTarget {
        if (rawUrl.startsWith("asset://")) {
            val name = rawUrl.removePrefix("asset://")
            if (!ASSET_NAME.matches(name) || assetsDirectory == null) invalidAudio()
            val base = assetsDirectory.canonicalFile
            val asset = File(base, name).canonicalFile
            if (!asset.isFile || !asset.path.startsWith(base.path + File.separator)) invalidAudio()
            return ScriptContentParser.ResolvedAudioTarget(
                url = asset.toURI().toString(),
                sizeBytes = asset.length().takeIf { it > 0L },
            )
        }
        network.validateUrl(rawUrl)
        return ScriptContentParser.ResolvedAudioTarget(url = rawUrl)
    }

    private fun invalidAudio(): Nothing =
        throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Source returned an invalid audio resource")

    override suspend fun search(query: String, type: ContentType, page: PageRequest): SourcePage<SourceItem> {
        if (type !in searchTypes) throw SourceException(SourceErrorCode.UNSUPPORTED)
        val params = pageParams(page).apply {
            addProperty("query", query)
            if (manifest.apiVersion >= 2) addProperty("type", type.wireName)
        }
        val result = invoke("catalog.search", params).asJsonObject
        return parser.page(result, page) {
            if (manifest.apiVersion == 1) SourceItem.TrackItem(parser.track(it)) else parser.item(it, type)
        }
    }

    override suspend fun album(ref: AlbumRef): SourceAlbumInfo {
        requireRef(ref)
        val value = invoke("album.get", refParams("albumId", ref)).asJsonObject
        return parser.album(value).also { if (it.ref != ref) invalid() }
    }

    override suspend fun albumTracks(ref: AlbumRef, page: PageRequest): SourcePage<Track> {
        requireRef(ref)
        return parser.page(invoke("album.tracks", refParams("albumId", ref, page)).asJsonObject, page, parser::track)
    }

    override suspend fun artist(ref: ArtistRef): SourceArtistInfo {
        requireRef(ref)
        val value = invoke("artist.get", refParams("artistId", ref)).asJsonObject
        return parser.artist(value).also { if (it.ref != ref) invalid() }
    }

    override suspend fun artistTracks(ref: ArtistRef, page: PageRequest): SourcePage<Track> {
        requireRef(ref)
        return parser.page(invoke("artist.tracks", refParams("artistId", ref, page)).asJsonObject, page, parser::track)
    }

    override suspend fun artistAlbums(ref: ArtistRef, page: PageRequest): SourcePage<SourceAlbumInfo> {
        requireRef(ref)
        return parser.page(invoke("artist.albums", refParams("artistId", ref, page)).asJsonObject, page, parser::album)
    }

    override suspend fun playlist(ref: PlaylistRef): SourcePlaylist {
        requireRef(ref)
        val value = invoke("playlist.get", refParams("playlistId", ref)).asJsonObject
        return parser.playlist(value).also { if (it.ref != ref) invalid() }
    }

    override suspend fun playlistTracks(ref: PlaylistRef, page: PageRequest): SourcePage<Track> {
        requireRef(ref)
        return parser.page(invoke("playlist.tracks", refParams("playlistId", ref, page)).asJsonObject, page, parser::track)
    }

    override suspend fun getFeed(kind: FeedKind, categoryId: String?, page: PageRequest): SourceFeedPage {
        val params = pageParams(page).apply { categoryId?.let { addProperty("categoryId", it) } }
        return parser.feed(invoke(kind.operation, params).asJsonObject, page)
    }

    override suspend fun account(): SourceAccount? {
        return try {
            withOperation("account.get", readOnlyStorage = false) {
                val result = invokeOnce("account.get", JsonObject(), false)
                val account = if (result.isJsonNull) null else parser.account(result.asJsonObject, instanceId, version)
                verifiedAccountId = account?.ref?.accountId?.value
                account
            }
        } catch (error: SourceException) {
            if (error.code in AUTH_ERRORS) null else throw error
        }
    }

    override suspend fun library(collection: LibraryCollection, page: PageRequest): SourcePage<SourceItem> {
        if (collection !in collections) throw SourceException(SourceErrorCode.UNSUPPORTED)
        return parser.page(invoke(collection.operation, pageParams(page)).asJsonObject, page) {
            parser.item(it, collection.type)
        }
    }

    override suspend fun liked(ref: TrackRef): Boolean {
        requireRef(ref)
        if (!canReadLikes) throw SourceException(SourceErrorCode.UNSUPPORTED)
        return parser.boolean(invoke("track.liked", refParams("trackId", ref)))
    }

    override suspend fun setLiked(ref: TrackRef, liked: Boolean) {
        requireRef(ref)
        if (!canWriteLikes) throw SourceException(SourceErrorCode.UNSUPPORTED)
        confirm(invoke("track.like", refParams("trackId", ref).apply { addProperty("liked", liked) }))
    }

    override suspend fun saved(ref: ContentRef): Boolean {
        requireCollectionRef(ref)
        return parser.boolean(invoke("collection.saved", collectionParams(ref)))
    }

    override suspend fun setSaved(ref: ContentRef, saved: Boolean) {
        requireCollectionRef(ref)
        confirm(invoke("collection.save", collectionParams(ref).apply { addProperty("saved", saved) }))
    }

    override suspend fun invokeFeature(feature: String, action: String, parameters: JsonObject): JsonElement {
        if (action !in features[feature].orEmpty()) throw SourceException(SourceErrorCode.UNSUPPORTED)
        val readOnly = action in manifest.concurrentReadFeatures[feature].orEmpty()
        val result = invoke(
            "feature.invoke",
            JsonObject().apply {
                addProperty("feature", feature)
                addProperty("action", action)
                add("parameters", parameters.deepCopy())
            },
            readOnlyStorage = readOnly,
        )
        return if (result.isJsonObject && result.asJsonObject.has("hostEffect")) result else sanitizeArtwork(result)
    }

    private suspend fun invoke(
        operation: String,
        params: JsonObject,
        readOnlyStorage: Boolean = isConcurrentRead(operation),
    ): JsonElement = withOperation(operation, readOnlyStorage) { invokeOnce(operation, params, readOnlyStorage) }

    private suspend fun <T> withOperation(operation: String, readOnlyStorage: Boolean, block: suspend () -> T): T {
        suspend fun run(): T = try {
            ensureCurrent()
            if (operation !in manifest.capabilities) throw SourceException(SourceErrorCode.UNSUPPORTED)
            when (status) {
                SourceStatus.READY -> block()
                SourceStatus.NEEDS_CONFIGURATION -> throw SourceException(SourceErrorCode.AUTH_REQUIRED)
                SourceStatus.INCOMPATIBLE -> throw SourceException(SourceErrorCode.UNSUPPORTED)
                else -> throw SourceException(SourceErrorCode.MISSING_PROVIDER)
            }
        } catch (error: SourceException) {
            if (error.code in AUTH_ERRORS) verifiedAccountId = null
            throw error
        }

        return try {
            withTimeout(ScriptRuntime.OPERATION_TIMEOUT_MS) {
                if (readOnlyStorage) run() else operations.withLock { run() }
            }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            ensureCurrent()
            throw SourceException(SourceErrorCode.TIMEOUT)
        }
    }

    private suspend fun invokeOnce(operation: String, params: JsonObject, readOnlyStorage: Boolean): JsonElement {
        var parameters = params
        repeat(MAX_SEGMENTS) { segment ->
            val before = state()
            val inputStorage = before.storage.filterKeys { it !in manifest.discardStorageKeys }
            if (!readOnlyStorage && inputStorage != before.storage) {
                currentCoroutineContext().ensureActive()
                ensureCurrent()
                saveState(before.copy(storage = inputStorage))
            }
            val call = runtime.invoke(
                script = script,
                manifest = manifest,
                operation = operation,
                params = parameters,
                configuration = before.config,
                storage = inputStorage,
                request = { frame -> network.request(frame) { ensureCurrent() } },
                verifiedUserId = verifiedAccountId,
                readOnlyStorage = readOnlyStorage,
                ensureCurrent = ::ensureCurrent,
            )
            currentCoroutineContext().ensureActive()
            ensureCurrent()
            call.storage?.let { values ->
                val next = before.copy(storage = values.filterKeys { it !in manifest.discardStorageKeys })
                ensureCurrent()
                saveState(next)
                sessionRevision.value = sessionFingerprint(next)
            }
            val value = call.result.takeIf { it.isJsonObject }?.asJsonObject
            val control = value?.get("hostEffect")?.takeIf { it.isJsonObject }?.asJsonObject
                ?: return call.result
            if (control.get("type")?.asString != "source.continue") {
                throw SourceException(SourceErrorCode.UNSUPPORTED, "Host effect is unavailable")
            }
            if (segment == MAX_SEGMENTS - 1 || control.getAsJsonObject("parameters")?.size()?.let { it > 0 } == true) invalid()
            val continuation = value.get("continuation") ?: invalid()
            if (continuation.toString().toByteArray(Charsets.UTF_8).size > 65_536) invalid()
            parameters = params.deepCopy().apply {
                add(
                    "\$continuation",
                    JsonObject().apply {
                        add("state", continuation.deepCopy())
                        add("effect", JsonObject().apply { addProperty("ok", true); add("result", JsonNull.INSTANCE) })
                        addProperty("token", Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(64).also(SecureRandom()::nextBytes)))
                    },
                )
            }
        }
        invalid()
    }

    private fun isConcurrentRead(operation: String): Boolean = operation in manifest.concurrentReadOperations ||
        !manifest.permissions.storage && operation in PluginManifest.CONCURRENT_READ_OPERATIONS

    private suspend fun sanitizeArtwork(value: JsonElement, depth: Int = 0): JsonElement {
        if (depth > 64) invalid()
        if (value.isJsonArray) {
            return com.google.gson.JsonArray().apply { value.asJsonArray.forEach { add(sanitizeArtwork(it, depth + 1)) } }
        }
        if (!value.isJsonObject) return value.deepCopy()
        return JsonObject().apply {
            value.asJsonObject.entrySet().forEach { (key, child) ->
                if (key in IMAGE_KEYS && !child.isJsonNull) {
                    if (!child.isJsonPrimitive || !child.asJsonPrimitive.isString) invalid()
                    val url = child.asString
                    addProperty(key, if (url.isBlank() || runCatching { network.validateUrl(url) }.isSuccess) url else "")
                } else {
                    add(key, sanitizeArtwork(child, depth + 1))
                }
            }
        }
    }

    private fun confirm(value: JsonElement) {
        if (!parser.boolean(value)) throw SourceException(SourceErrorCode.UNAVAILABLE)
    }

    private fun pageParams(page: PageRequest) = JsonObject().apply {
        addProperty("offset", page.offset)
        addProperty("limit", page.limit)
        addProperty("refresh", page.refresh)
        page.cursor?.let { addProperty("cursor", it) }
    }

    private fun refParams(key: String, ref: ContentRef, page: PageRequest? = null) =
        (page?.let(::pageParams) ?: JsonObject()).apply { addProperty(key, ref.contentId) }

    private fun collectionParams(ref: ContentRef) = JsonObject().apply {
        addProperty("type", ref.type.wireName)
        addProperty("id", ref.contentId)
    }

    private fun requireRef(ref: ContentRef) {
        if (ref.providerId != id || ref.contentId.isEmpty() || ref.contentId.length > 2048) {
            throw SourceException(SourceErrorCode.NOT_FOUND)
        }
    }

    private fun requireCollectionRef(ref: ContentRef) {
        requireRef(ref)
        if (ref.type !in collectionTypes) throw SourceException(SourceErrorCode.UNSUPPORTED)
    }

    private fun ensureCurrent() {
        if (!isCurrent()) throw CancellationException("Source revision changed")
    }

    private fun sessionFingerprint(current: PluginState): String? {
        if (manifest.sessionKeys.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(version.toByteArray(Charsets.UTF_8))
        manifest.sessionKeys.sorted().forEach { key ->
            val value = (current.storage[key] ?: current.config[key]).orEmpty()
            val identity = manifest.sessionCookieNames[key]?.let { names ->
                val cookies = linkedMapOf<String, String>()
                value.split(';').forEach { part ->
                    val split = part.indexOf('=')
                    if (split > 0) cookies.putIfAbsent(part.substring(0, split).trim(), part.substring(split + 1).trim())
                }
                if (names.size == 1 && ';' !in value && names.none { value.trim().startsWith("$it=") }) {
                    cookies[names.single()] = value.trim()
                }
                names.sorted().joinToString(";") { name -> "$name=${cookies[name].orEmpty()}" }
            } ?: value
            val bytes = identity.toByteArray(Charsets.UTF_8)
            digest.update(key.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest.digest())
    }

    private fun invalid(): Nothing = throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Source returned invalid data")

    private companion object {
        const val MAX_SEGMENTS = 9
        const val MAX_QUALITY_SEGMENTS = 3
        const val MAX_QUALITIES = 32
        val ASSET_NAME = Regex("[A-Za-z0-9._-]+\\.(wav|mp3|flac|m4a|ogg|opus|aac)")
        val AUTH_ERRORS = setOf(SourceErrorCode.AUTH_REQUIRED, SourceErrorCode.AUTH_EXPIRED)
        val IMAGE_KEYS = setOf("avatarUrl", "backgroundUrl", "coverUrl", "picUrl", "artworkUrl", "avatarBadgeUrl", "imageUrl", "iconUrl")
    }
}
