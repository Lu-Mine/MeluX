package io.github.lumine.melux.playback.cache

import io.github.lumine.melux.core.model.AudioResource
import io.github.lumine.melux.core.model.CachePolicy
import io.github.lumine.melux.core.model.PlaybackQuality
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpRangeAudioCacheTest {

    /** Minimal local HTTP Range server for deterministic offline tests. */
    private class LocalRangeServer(private val payloads: Map<String, ByteArray>) : AutoCloseable {
        val requestCount = AtomicInteger(0)
        val receivedHeaders = CopyOnWriteArrayList<Map<String, String>>()
        private val server = ServerSocket(0, 32, InetAddress.getLoopbackAddress())
        @Volatile private var running = true
        private val thread = Thread({
            while (running && !server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                Thread { handle(client) }.apply { isDaemon = true }.start()
            }
        }, "test-range-server").apply {
            isDaemon = true
            start()
        }

        val baseUrl: String get() = "http://127.0.0.1:${server.localPort}"

        private fun handle(socket: Socket) {
            socket.use { s ->
                val input = BufferedInputStream(s.getInputStream())
                val output = BufferedOutputStream(s.getOutputStream())
                val requestLine = readLine(input) ?: return
                val path = requestLine.split(' ').getOrNull(1)?.substringBefore('?') ?: return

                val headers = LinkedHashMap<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                    }
                }
                requestCount.incrementAndGet()
                receivedHeaders.add(headers)

                val body = payloads[path]
                if (body == null) {
                    output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    output.flush()
                    return
                }

                val range = headers["range"]
                if (range != null && range.startsWith("bytes=")) {
                    val spec = range.removePrefix("bytes=").split('-')
                    val start = spec[0].toLong()
                    val end = spec.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toLong()
                        ?.coerceAtMost(body.size - 1L) ?: (body.size - 1L)
                    val slice = body.copyOfRange(start.toInt(), end.toInt() + 1)
                    val hdr = "HTTP/1.1 206 Partial Content\r\n" +
                        "Content-Type: audio/flac\r\n" +
                        "Accept-Ranges: bytes\r\n" +
                        "Content-Range: bytes $start-$end/${body.size}\r\n" +
                        "Content-Length: ${slice.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    output.write(hdr.toByteArray(StandardCharsets.US_ASCII))
                    output.write(slice)
                    output.flush()
                } else {
                    val hdr = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: audio/flac\r\n" +
                        "Accept-Ranges: bytes\r\n" +
                        "Content-Length: ${body.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    output.write(hdr.toByteArray(StandardCharsets.US_ASCII))
                    output.write(body)
                    output.flush()
                }
            }
        }

        private fun readLine(input: BufferedInputStream): String? {
            val sb = StringBuilder()
            var any = false
            while (true) {
                val b = input.read()
                if (b == -1) return if (any) sb.toString() else null
                any = true
                if (b == '\n'.code) break
                if (b != '\r'.code) sb.append(b.toChar())
            }
            return sb.toString()
        }

        override fun close() {
            running = false
            runCatching { server.close() }
            thread.interrupt()
        }
    }

    private fun deleteTree(path: Path) {
        if (!Files.exists(path)) return
        Files.walk(path).use { walk ->
            walk.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } }
        }
    }

    @Test
    fun `NO_STORE policy never creates cache directory or writes bytes to disk`() {
        val tempRoot = createTempDirectory("melux-nostore-")
        val cacheDir = tempRoot.resolve("audio-cache")
        try {
            HttpRangeAudioCache(cacheDir = cacheDir).use { cache ->
                val headers = mapOf("Referer" to "https://music.example.test/", "Cookie" to "sid=secret")
                val resource = AudioResource(
                    url = "https://cdn.example.test/private.flac",
                    quality = PlaybackQuality.LOSSLESS,
                    headers = headers,
                    cachePolicy = CachePolicy.NO_STORE,
                )

                val target = cache.preparePlaybackTarget(resource)
                assertFalse(target.proxiedThroughCache)
                assertEquals(resource.url, target.uri)
                assertEquals(headers, target.headers)
                assertFalse(Files.exists(cacheDir), "NO_STORE must never create cache directory")
                assertFalse(cache.hasCachedData(resource))
                assertEquals(0L, cache.currentCacheBytes())
            }
        } finally {
            deleteTree(tempRoot)
        }
    }

    @Test
    fun `ALLOW_CACHE proxies range requests forwards upstream headers and serves second read from disk`() {
        val payload = ByteArray(20_000) { i -> (i * 31 and 0xFF).toByte() }
        val tempDir = createTempDirectory("melux-range-cache-")
        val client = OkHttpClient()

        try {
            LocalRangeServer(mapOf("/track1.flac" to payload)).use { server ->
                HttpRangeAudioCache(
                    cacheDir = tempDir,
                    httpClient = client,
                    maxCacheBytes = 1024 * 1024,
                    chunkSizeBytes = 8_192,
                ).use { cache ->
                    val resource = AudioResource(
                        url = "${server.baseUrl}/track1.flac",
                        quality = PlaybackQuality.LOSSLESS,
                        headers = mapOf(
                            "Referer" to "https://music.163.com/",
                            "User-Agent" to "MeluX-Test/1.0",
                        ),
                        cachePolicy = CachePolicy.ALLOW_CACHE,
                        contentId = "song-1",
                    )

                    val target = cache.preparePlaybackTarget(resource)
                    assertTrue(target.proxiedThroughCache)
                    assertTrue(target.headers.containsKey(HttpRangeAudioCache.TOKEN_HEADER))

                    // Request without token must be rejected with 403
                    client.newCall(Request.Builder().url(target.uri).build()).execute().use { resp ->
                        assertEquals(403, resp.code)
                    }

                    // First full GET populates chunks on disk and forwards headers upstream
                    val authReq = Request.Builder()
                        .url(target.uri)
                        .header(HttpRangeAudioCache.TOKEN_HEADER, target.headers.getValue(HttpRangeAudioCache.TOKEN_HEADER))
                        .build()
                    val firstBody = client.newCall(authReq).execute().use { resp ->
                        assertEquals(200, resp.code)
                        resp.body!!.bytes()
                    }
                    assertContentEquals(payload, firstBody)
                    assertTrue(cache.hasCachedData(resource))
                    assertEquals(payload.size.toLong(), cache.currentCacheBytes())

                    // Verify upstream received custom headers
                    assertTrue(server.receivedHeaders.isNotEmpty())
                    assertEquals("https://music.163.com/", server.receivedHeaders.first()["referer"])
                    assertEquals("MeluX-Test/1.0", server.receivedHeaders.first()["user-agent"])

                    val upstreamCallsAfterWarmup = server.requestCount.get()

                    // Second Range request (middle slice spanning chunk boundary) served 100% from disk
                    val rangeReq = Request.Builder()
                        .url(target.uri)
                        .header(HttpRangeAudioCache.TOKEN_HEADER, target.headers.getValue(HttpRangeAudioCache.TOKEN_HEADER))
                        .header("Range", "bytes=7000-10000")
                        .build()
                    val sliceBody = client.newCall(rangeReq).execute().use { resp ->
                        assertEquals(206, resp.code)
                        assertEquals("bytes 7000-10000/${payload.size}", resp.header("Content-Range"))
                        resp.body!!.bytes()
                    }
                    assertContentEquals(payload.copyOfRange(7000, 10001), sliceBody)
                    assertEquals(
                        upstreamCallsAfterWarmup,
                        server.requestCount.get(),
                        "Warm range request must hit disk cache with zero upstream calls",
                    )
                }
            }
        } finally {
            deleteTree(tempDir)
        }
    }

    @Test
    fun `LRU eviction deletes oldest entries when cache exceeds maxCacheBytes`() {
        val dataA = ByteArray(10_000) { 1 }
        val dataB = ByteArray(10_000) { 2 }
        val dataC = ByteArray(10_000) { 3 }
        val tempDir = createTempDirectory("melux-lru-cache-")
        val client = OkHttpClient()
        var now = 1_000L

        try {
            LocalRangeServer(mapOf("/a" to dataA, "/b" to dataB, "/c" to dataC)).use { server ->
                // Budget fits 2 tracks (22_000 bytes), adding 3rd evicts least recently used
                HttpRangeAudioCache(
                    cacheDir = tempDir,
                    httpClient = client,
                    maxCacheBytes = 22_000L,
                    chunkSizeBytes = 16_384,
                    clock = { now },
                ).use { cache ->
                    fun fetch(path: String, cid: String): AudioResource {
                        now += 1_000L
                        val res = AudioResource(
                            url = "${server.baseUrl}$path",
                            quality = PlaybackQuality.EXHIGH,
                            cachePolicy = CachePolicy.ALLOW_CACHE,
                            contentId = cid,
                        )
                        val t = cache.preparePlaybackTarget(res)
                        val req = Request.Builder()
                            .url(t.uri)
                            .header(HttpRangeAudioCache.TOKEN_HEADER, t.headers.getValue(HttpRangeAudioCache.TOKEN_HEADER))
                            .build()
                        client.newCall(req).execute().use { assertEquals(200, it.code); it.body!!.bytes() }
                        return res
                    }

                    val resA = fetch("/a", "a")
                    val resB = fetch("/b", "b")
                    assertTrue(cache.hasCachedData(resA))
                    assertTrue(cache.hasCachedData(resB))

                    // Touch A so B becomes least recently used
                    fetch("/a", "a")

                    // Adding C pushes total to 30_000 > 22_000 -> B should be evicted, A & C kept
                    val resC = fetch("/c", "c")
                    assertTrue(cache.hasCachedData(resC))
                    assertTrue(cache.hasCachedData(resA), "Recently touched A should survive LRU eviction")
                    assertFalse(cache.hasCachedData(resB), "Least recently used B should be evicted")
                    assertTrue(cache.currentCacheBytes() <= 22_000L)
                }
            }
        } finally {
            deleteTree(tempDir)
        }
    }
}
