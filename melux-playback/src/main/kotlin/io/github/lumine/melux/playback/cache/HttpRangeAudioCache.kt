package io.github.lumine.melux.playback.cache

import io.github.lumine.melux.core.model.AudioResource
import io.github.lumine.melux.core.model.CachePolicy
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/** Resolved target ready to pass to [io.github.lumine.melux.playback.DeckAudioEngine.loadDeck]. */
data class ResolvedAudioTarget(
    val uri: String,
    val headers: Map<String, String> = emptyMap(),
    val proxiedThroughCache: Boolean = false,
    val cacheKey: String? = null,
)

/**
 * Pure JVM HTTP Range chunked LRU disk cache with a loopback streaming proxy (`127.0.0.1:0`).
 *
 * Guarantees:
 * 1. Strictly honors [CachePolicy.NO_STORE]: never creates directories or writes any bytes to disk.
 * 2. Forwards all [AudioResource.headers] on every upstream HTTP request.
 * 3. Protects the loopback HTTP endpoint with a per-session random 256-bit token header.
 * 4. Enforces [maxCacheBytes] with LRU eviction across cached entries.
 */
class HttpRangeAudioCache(
    private val cacheDir: Path,
    private val httpClient: OkHttpClient = OkHttpClient(),
    private val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {

    init {
        require(maxCacheBytes > 0L) { "maxCacheBytes must be positive" }
        require(chunkSizeBytes >= 4_096) { "chunkSizeBytes must be at least 4096" }
    }

    private data class EntryMeta(
        val key: String,
        val totalLength: Long,
        val contentType: String,
        val lastAccessedMs: Long,
    )

    private val sessionToken: String = generateSessionToken()
    private val activeResources = ConcurrentHashMap<String, AudioResource>()
    private val keyLocks = ConcurrentHashMap<String, Any>()
    private val ioLock = Any()
    private val closed = AtomicBoolean(false)

    private val serverLock = Any()
    @Volatile private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null

    /**
     * Resolves [resource] for playback.
     * - [CachePolicy.NO_STORE] or non-HTTP URIs bypass disk cache completely.
     * - [CachePolicy.ALLOW_CACHE] HTTP(S) resources are served via the authenticated loopback
     *   Range proxy and cached in fixed-size chunks on disk.
     */
    fun preparePlaybackTarget(resource: AudioResource): ResolvedAudioTarget {
        if (resource.cachePolicy == CachePolicy.NO_STORE || !isHttpUrl(resource.url)) {
            return ResolvedAudioTarget(
                uri = resource.url,
                headers = resource.headers,
                proxiedThroughCache = false,
                cacheKey = null,
            )
        }
        val key = cacheKeyFor(resource)
        activeResources[key] = resource
        val port = ensureProxyStarted()
        return ResolvedAudioTarget(
            uri = "http://127.0.0.1:$port/stream/$key",
            headers = mapOf(TOKEN_HEADER to sessionToken),
            proxiedThroughCache = true,
            cacheKey = key,
        )
    }

    /** Computes deterministic storage key for an [AudioResource]. */
    fun cacheKeyFor(resource: AudioResource): String {
        val seed = resource.contentId?.takeIf { it.isNotBlank() }
            ?.let { "cid:$it|q:${resource.quality.id}" }
            ?: "url:${resource.url}|q:${resource.quality.id}"
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    /** Returns true if metadata + at least one chunk exists on disk for [resource]. */
    fun hasCachedData(resource: AudioResource): Boolean {
        if (resource.cachePolicy == CachePolicy.NO_STORE) return false
        val key = cacheKeyFor(resource)
        return Files.isRegularFile(metaPath(key))
    }

    /** Current total bytes stored across cached chunk files. */
    fun currentCacheBytes(): Long {
        if (!Files.isDirectory(cacheDir)) return 0L
        synchronized(ioLock) {
            return listEntryDirs().sumOf(::entryDiskBytes)
        }
    }

    /** Removes all cached entries from disk. */
    fun clear() {
        synchronized(ioLock) {
            if (!Files.isDirectory(cacheDir)) return
            for (dir in listEntryDirs()) {
                deleteRecursively(dir)
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(serverLock) {
            runCatching { serverSocket?.close() }
            serverSocket = null
            acceptThread?.interrupt()
            acceptThread = null
            workerPool?.shutdownNow()
            workerPool = null
        }
        activeResources.clear()
    }

    private fun ensureProxyStarted(): Int {
        serverSocket?.takeIf { !it.isClosed }?.let { return it.localPort }
        synchronized(serverLock) {
            serverSocket?.takeIf { !it.isClosed }?.let { return it.localPort }
            check(!closed.get()) { "HttpRangeAudioCache is closed" }
            val socket = ServerSocket(0, 64, InetAddress.getLoopbackAddress())
            val pool = Executors.newCachedThreadPool { r ->
                Thread(r, "melux-cache-proxy-worker").apply { isDaemon = true }
            }
            val acceptor = Thread({
                while (!closed.get() && !socket.isClosed) {
                    val client = try {
                        socket.accept()
                    } catch (_: IOException) {
                        break
                    }
                    pool.execute { handleClient(client) }
                }
            }, "melux-cache-proxy-accept").apply { isDaemon = true }

            serverSocket = socket
            workerPool = pool
            acceptThread = acceptor
            acceptor.start()
            return socket.localPort
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 15_000
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())

            val requestLine = readHttpLine(input) ?: return
            val tokens = requestLine.split(' ')
            if (tokens.size < 2) {
                writeStatusOnly(output, 400, "Bad Request")
                return
            }
            val method = tokens[0].uppercase()
            val path = tokens[1].substringBefore('?')

            val reqHeaders = HashMap<String, String>()
            while (true) {
                val line = readHttpLine(input) ?: break
                if (line.isEmpty()) break
                val sep = line.indexOf(':')
                if (sep > 0) {
                    reqHeaders[line.substring(0, sep).trim().lowercase()] = line.substring(sep + 1).trim()
                }
            }

            if (reqHeaders[TOKEN_HEADER.lowercase()] != sessionToken) {
                writeStatusOnly(output, 403, "Forbidden")
                return
            }
            if (method != "GET" && method != "HEAD") {
                writeStatusOnly(output, 405, "Method Not Allowed")
                return
            }
            if (!path.startsWith("/stream/")) {
                writeStatusOnly(output, 404, "Not Found")
                return
            }

            val key = path.removePrefix("/stream/")
            val resource = activeResources[key]
            if (resource == null || resource.cachePolicy == CachePolicy.NO_STORE) {
                writeStatusOnly(output, 404, "Not Found")
                return
            }

            try {
                serveResource(method, key, resource, reqHeaders["range"], output)
            } catch (_: IOException) {
                // Client disconnected or upstream failed mid-stream
            }
        }
    }

    private fun serveResource(
        method: String,
        key: String,
        resource: AudioResource,
        rangeHeader: String?,
        output: OutputStream,
    ) {
        val meta = getOrProbeMeta(key, resource)
        if (meta == null || meta.totalLength <= 0L) {
            writeStatusOnly(output, 502, "Bad Gateway")
            return
        }

        val total = meta.totalLength
        val (start, end, isPartial) = parseRange(rangeHeader, total)
            ?: run {
                val hdr = "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                    "Content-Range: bytes */$total\r\n" +
                    "Connection: close\r\n\r\n"
                output.write(hdr.toByteArray(StandardCharsets.US_ASCII))
                output.flush()
                return
            }

        val contentLength = end - start + 1L
        val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
        val headersBuilder = StringBuilder()
            .append(statusLine).append("\r\n")
            .append("Content-Type: ").append(meta.contentType).append("\r\n")
            .append("Accept-Ranges: bytes\r\n")
            .append("Content-Length: ").append(contentLength).append("\r\n")
        if (isPartial) {
            headersBuilder.append("Content-Range: bytes ").append(start).append('-')
                .append(end).append('/').append(total).append("\r\n")
        }
        headersBuilder.append("Connection: close\r\n\r\n")
        output.write(headersBuilder.toString().toByteArray(StandardCharsets.US_ASCII))
        output.flush()

        if (method == "HEAD") return

        touchAccessTime(meta)

        var offset = start
        while (offset <= end) {
            val chunkIndex = (offset / chunkSizeBytes).toInt()
            val chunkStart = chunkIndex.toLong() * chunkSizeBytes
            val chunkBytes = readOrFetchChunk(key, resource, meta, chunkIndex)
                ?: throw IOException("Failed to fetch chunk $chunkIndex for $key")

            val inChunkStart = (offset - chunkStart).toInt()
            val inChunkAvailable = chunkBytes.size - inChunkStart
            if (inChunkAvailable <= 0) break
            val toWrite = min(inChunkAvailable.toLong(), end - offset + 1L).toInt()
            output.write(chunkBytes, inChunkStart, toWrite)
            offset += toWrite
        }
        output.flush()
    }

    private fun getOrProbeMeta(key: String, resource: AudioResource): EntryMeta? {
        readMeta(key)?.let { return it }
        val lock = keyLocks.computeIfAbsent(key) { Any() }
        synchronized(lock) {
            readMeta(key)?.let { return it }

            val rangeEnd = chunkSizeBytes - 1
            val request = buildUpstreamRequest(resource, "bytes=0-$rangeEnd")
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 206) {
                    return null
                }
                val contentType = response.header("Content-Type")
                    ?: resource.mimeType
                    ?: "application/octet-stream"
                val bytes = response.body?.bytes() ?: return null
                val totalLength = parseTotalLengthFromContentRange(response.header("Content-Range"))
                    ?: response.header("Content-Length")?.toLongOrNull()
                    ?: bytes.size.toLong()
                if (totalLength <= 0L) return null

                val meta = EntryMeta(
                    key = key,
                    totalLength = totalLength,
                    contentType = contentType,
                    lastAccessedMs = clock(),
                )
                ensureEntryDir(key)
                if (response.code == 206 || bytes.size <= chunkSizeBytes) {
                    writeChunkAtomic(key, 0, bytes)
                } else {
                    // Upstream ignored Range and returned the full body: split into chunks
                    var pos = 0
                    var idx = 0
                    while (pos < bytes.size) {
                        val len = min(chunkSizeBytes, bytes.size - pos)
                        writeChunkAtomic(key, idx, bytes.copyOfRange(pos, pos + len))
                        pos += len
                        idx++
                    }
                }
                writeMetaAtomic(meta)
                evictIfNeeded(protectedKey = key)
                return meta
            }
        }
    }

    private fun readOrFetchChunk(
        key: String,
        resource: AudioResource,
        meta: EntryMeta,
        chunkIndex: Int,
    ): ByteArray? {
        val file = chunkPath(key, chunkIndex)
        if (Files.isRegularFile(file)) {
            return runCatching { Files.readAllBytes(file) }.getOrNull()
        }

        val lock = keyLocks.computeIfAbsent(key) { Any() }
        synchronized(lock) {
            if (Files.isRegularFile(file)) {
                return runCatching { Files.readAllBytes(file) }.getOrNull()
            }

            val chunkStart = chunkIndex.toLong() * chunkSizeBytes
            if (chunkStart >= meta.totalLength) return ByteArray(0)
            val chunkEnd = min(chunkStart + chunkSizeBytes - 1L, meta.totalLength - 1L)
            val request = buildUpstreamRequest(resource, "bytes=$chunkStart-$chunkEnd")

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 206) return null
                val bodyBytes = response.body?.bytes() ?: return null
                val chunkData = if (response.code == 206) {
                    bodyBytes
                } else {
                    // Full-body fallback if upstream doesn't honor Range
                    val s = chunkStart.toInt().coerceAtMost(bodyBytes.size)
                    val e = (chunkEnd + 1L).toInt().coerceAtMost(bodyBytes.size)
                    bodyBytes.copyOfRange(s, e)
                }
                ensureEntryDir(key)
                writeChunkAtomic(key, chunkIndex, chunkData)
                touchAccessTime(meta)
                evictIfNeeded(protectedKey = key)
                return chunkData
            }
        }
    }

    private fun buildUpstreamRequest(resource: AudioResource, rangeHeader: String): Request {
        val builder = Request.Builder().url(resource.url)
        for ((k, v) in resource.headers) {
            if (k.isNotBlank() && !k.equals("Range", ignoreCase = true)) {
                builder.header(k, v)
            }
        }
        builder.header("Range", rangeHeader)
        return builder.build()
    }

    private fun evictIfNeeded(protectedKey: String) {
        synchronized(ioLock) {
            val dirs = listEntryDirs()
            var totalBytes = dirs.sumOf(::entryDiskBytes)
            if (totalBytes <= maxCacheBytes) return

            val entries = dirs
                .filter { it.fileName.toString() != protectedKey }
                .map { dir ->
                    val key = dir.fileName.toString()
                    val access = readMeta(key)?.lastAccessedMs
                        ?: runCatching { Files.getLastModifiedTime(dir).toMillis() }.getOrDefault(0L)
                    Triple(dir, access, entryDiskBytes(dir))
                }
                .sortedBy { it.second }

            for ((dir, _, size) in entries) {
                if (totalBytes <= maxCacheBytes) break
                deleteRecursively(dir)
                totalBytes -= size
            }
        }
    }

    private fun entryDir(key: String): Path = cacheDir.resolve(key)
    private fun metaPath(key: String): Path = entryDir(key).resolve("entry.meta")
    private fun chunkPath(key: String, chunkIndex: Int): Path = entryDir(key).resolve("chunk_$chunkIndex.bin")

    private fun ensureEntryDir(key: String) {
        Files.createDirectories(entryDir(key))
    }

    private fun writeChunkAtomic(key: String, chunkIndex: Int, data: ByteArray) {
        val target = chunkPath(key, chunkIndex)
        val tmp = entryDir(key).resolve("chunk_$chunkIndex.tmp")
        Files.write(tmp, data)
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: IOException) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun writeMetaAtomic(meta: EntryMeta) {
        val props = Properties().apply {
            setProperty("totalLength", meta.totalLength.toString())
            setProperty("contentType", meta.contentType)
            setProperty("lastAccessedMs", meta.lastAccessedMs.toString())
        }
        val target = metaPath(meta.key)
        val tmp = entryDir(meta.key).resolve("entry.meta.tmp")
        Files.newOutputStream(tmp).use { out -> props.store(out, null) }
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: IOException) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun touchAccessTime(meta: EntryMeta) {
        if (!Files.isRegularFile(metaPath(meta.key))) return
        runCatching {
            writeMetaAtomic(meta.copy(lastAccessedMs = clock()))
        }
    }

    private fun readMeta(key: String): EntryMeta? {
        val path = metaPath(key)
        if (!Files.isRegularFile(path)) return null
        return runCatching {
            val props = Properties()
            Files.newInputStream(path).use(props::load)
            val totalLength = props.getProperty("totalLength")?.toLongOrNull() ?: return null
            val contentType = props.getProperty("contentType") ?: "application/octet-stream"
            val lastAccessed = props.getProperty("lastAccessedMs")?.toLongOrNull() ?: 0L
            EntryMeta(key, totalLength, contentType, lastAccessed)
        }.getOrNull()
    }

    private fun listEntryDirs(): List<Path> {
        if (!Files.isDirectory(cacheDir)) return emptyList()
        return Files.list(cacheDir).use { stream ->
            stream.filter { Files.isDirectory(it) }.toList()
        }
    }

    private fun entryDiskBytes(dir: Path): Long {
        if (!Files.isDirectory(dir)) return 0L
        return Files.list(dir).use { stream ->
            stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".bin") }
                .mapToLong { runCatching { Files.size(it) }.getOrDefault(0L) }
                .sum()
        }
    }

    private fun deleteRecursively(dir: Path) {
        if (!Files.exists(dir)) return
        Files.walk(dir).use { walk ->
            walk.sorted(Comparator.reverseOrder()).forEach { path ->
                runCatching { Files.deleteIfExists(path) }
            }
        }
    }

    private data class ByteRange(val start: Long, val end: Long, val isPartial: Boolean)

    companion object {
        const val DEFAULT_MAX_CACHE_BYTES: Long = 512L * 1024L * 1024L // 512 MiB
        const val DEFAULT_CHUNK_SIZE_BYTES: Int = 256 * 1024 // 256 KiB
        const val TOKEN_HEADER: String = "X-Melux-Cache-Token"

        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE)

        private fun isHttpUrl(url: String): Boolean =
            url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

        private fun generateSessionToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        internal fun parseTotalLengthFromContentRange(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            return CONTENT_RANGE_REGEX.find(header)?.groupValues?.getOrNull(1)?.toLongOrNull()
        }

        private fun parseRange(rangeHeader: String?, totalLength: Long): ByteRange? {
            if (rangeHeader.isNullOrBlank()) {
                return ByteRange(0L, totalLength - 1L, isPartial = false)
            }
            val cleaned = rangeHeader.trim()
            if (!cleaned.startsWith("bytes=", ignoreCase = true)) {
                return ByteRange(0L, totalLength - 1L, isPartial = false)
            }
            val spec = cleaned.substring(6).substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash < 0) return null
            val startStr = spec.substring(0, dash).trim()
            val endStr = spec.substring(dash + 1).trim()

            return if (startStr.isEmpty()) {
                val suffix = endStr.toLongOrNull() ?: return null
                if (suffix <= 0L) return null
                val start = (totalLength - suffix).coerceAtLeast(0L)
                ByteRange(start, totalLength - 1L, isPartial = true)
            } else {
                val start = startStr.toLongOrNull() ?: return null
                val end = if (endStr.isEmpty()) {
                    totalLength - 1L
                } else {
                    (endStr.toLongOrNull() ?: return null).coerceAtMost(totalLength - 1L)
                }
                if (start < 0L || start >= totalLength || end < start) return null
                ByteRange(start, end, isPartial = true)
            }
        }

        private fun readHttpLine(input: BufferedInputStream): String? {
            val sb = StringBuilder()
            var readAny = false
            while (true) {
                val b = input.read()
                if (b == -1) return if (readAny) sb.toString() else null
                readAny = true
                if (b == '\n'.code) break
                if (b != '\r'.code) sb.append(b.toChar())
            }
            return sb.toString()
        }

        private fun writeStatusOnly(output: OutputStream, code: Int, reason: String) {
            val msg = "HTTP/1.1 $code $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
            output.write(msg.toByteArray(StandardCharsets.US_ASCII))
            output.flush()
        }
    }
}
