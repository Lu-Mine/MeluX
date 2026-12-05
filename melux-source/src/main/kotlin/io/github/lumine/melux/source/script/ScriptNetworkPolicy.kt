package io.github.lumine.melux.source.script

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.source.sdk.SourceNativeSdks
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.IDN
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** The only network path available to plugin scripts, their audio resources and their artwork. */
class ScriptNetworkPolicy(
    private val domains: List<String>,
    private val nativeSdks: Set<String> = emptySet(),
) {
    init {
        domains.forEach(::validateGrant)
    }

    private val apiConcurrency = Semaphore(API_CONCURRENCY)
    private val artworkConcurrency = Semaphore(ARTWORK_CONCURRENCY)

    private val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequests = API_CONCURRENCY; maxRequestsPerHost = API_CONCURRENCY })
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(false)
        .proxy(java.net.Proxy.NO_PROXY)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                Dns.SYSTEM.lookup(hostname).also(::validateResolvedAddresses)
        })
        .addInterceptor(object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                // AsyncCall only delivers IOExceptions to the callback. Preserve policy and
                // codec failures here before OkHttp treats them as uncaught interceptor errors.
                return try {
                    validateUrl(chain.request().url.toString())
                    chain.proceed(chain.request())
                } catch (error: SourceException) {
                    throw SourceCallIOException(error)
                } catch (cancelled: CancellationException) {
                    throw SourceCallIOException(cancelled)
                }
            }
        })
        .build()

    fun validateUrl(value: String): HttpUrl {
        if (value.length > 8192) denied()
        val url = value.toHttpUrlOrNull() ?: denied()
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) denied()
        if (url.scheme != "https" || url.port != 443) denied()
        if (!isHostAllowed(url.host, domains)) denied()
        return url
    }

    suspend fun request(frame: JsonObject, ensureCurrent: () -> Unit = {}): JsonObject = networkDeadline(ensureCurrent) {
        apiConcurrency.withPermit { performRequest(frame, ensureCurrent) }
    }

    /** Artwork streams straight to the host cache; it never enters a script response buffer. */
    suspend fun artwork(url: String, directory: File, ensureCurrent: () -> Unit = {}): File =
        networkDeadline(ensureCurrent) {
            val target = artworkFile(url, directory)
            withContext(Dispatchers.IO) {
                cached(target, ensureCurrent)?.let { return@withContext it }
                artworkConcurrency.withPermit {
                    cached(target, ensureCurrent)?.let { return@withPermit it }
                    val call = client.newCall(Request.Builder().url(validateUrl(url)).build())
                    exchange(call, ensureCurrent) { response, guard -> storeArtwork(response, target, guard) }
                }
            }
        }

    private fun cached(target: File, ensureCurrent: () -> Unit): File? {
        ensureCurrent()
        if (!target.isFile) return null
        target.setLastModified(System.currentTimeMillis())
        ensureCurrent()
        return target
    }

    private fun storeArtwork(response: Response, target: File, ensureCurrent: () -> Unit): File {
        if (!response.isSuccessful) {
            throw SourceException(
                if (response.code in setOf(404, 410)) SourceErrorCode.NOT_FOUND else SourceErrorCode.NETWORK,
            )
        }
        val body = response.body ?: throw SourceException(SourceErrorCode.INVALID_RESPONSE)
        Files.createDirectories(target.parentFile.toPath())
        val temporary = File.createTempFile(".artwork-", ".tmp", target.parentFile)
        try {
            body.byteStream().use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(65_536)
                    while (true) {
                        ensureCurrent()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            ensureCurrent()
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            temporary.delete()
        }
        trimArtworkCache(target.parentFile, keep = target)
        return target
    }

    private suspend fun performRequest(frame: JsonObject, ensureCurrent: () -> Unit): JsonObject {
        ensureCurrent()
        val responseEncoding = responseEncoding(frame)
        val url = validateUrl(frame.get("url")?.asString ?: denied())
        val method = frame.get("method")?.asString?.uppercase() ?: "GET"
        if (method !in setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")) denied()
        val headers = frame.getAsJsonObject("headers")?.entrySet()?.associate { it.key to it.value.asString }.orEmpty()
        validateHeaders(headers)
        val encoding = frame.get("bodyEncoding")?.takeUnless { it.isJsonNull }?.asString ?: "utf8"
        if (encoding !in setOf("utf8", "base64")) denied()
        val body = frame.get("body")?.takeUnless { it.isJsonNull }?.asString?.let { value ->
            if (value.length > MAX_REQUEST_BYTES * 2) denied()
            if (encoding == "base64") runCatching { Base64.getDecoder().decode(value) }.getOrElse { denied() } else value.toByteArray(Charsets.UTF_8)
        }
        if ((body?.size ?: 0) > MAX_REQUEST_BYTES || method in setOf("GET", "HEAD") && body != null) denied()
        val builder = Request.Builder().url(url)
        headers.forEach(builder::header)
        val requestBody = when {
            method in setOf("POST", "PUT", "PATCH") -> (body ?: byteArrayOf()).toRequestBody()
            body != null -> body.toRequestBody()
            else -> null
        }
        builder.method(method, requestBody)
        val sdkName = frame.get("sdk")?.takeUnless { it.isJsonNull }?.asString
        val requestClient = if (sdkName == null) {
            client
        } else {
            if (sdkName !in nativeSdks) denied()
            val arguments = frame.getAsJsonObject("sdkConfig")?.entrySet()?.associate {
                if (!it.value.isJsonPrimitive || !it.value.asJsonPrimitive.isString) denied()
                it.key to it.value.asString
            }.orEmpty()
            if (arguments.size > 16 || arguments.values.sumOf { it.length } > 65_536 || arguments.values.any { '\u0000' in it }) denied()
            val codec = SourceNativeSdks.interceptor(sdkName, arguments)
            client.newBuilder().addInterceptor(codec).build()
        }
        return exchange(requestClient.newCall(builder.build()), ensureCurrent) { response, _ ->
            responsePayload(response, responseEncoding)
        }
    }

    private suspend fun <T> networkDeadline(ensureCurrent: () -> Unit, block: suspend () -> T): T = try {
        withTimeout(REQUEST_TIMEOUT_MS) { block() }
    } catch (_: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        ensureCurrent()
        throw SourceException(SourceErrorCode.TIMEOUT)
    }

    /** Cancellation owns the socket until the response body has been consumed. */
    private suspend fun <T> exchange(call: Call, ensureCurrent: () -> Unit, consume: (Response, () -> Unit) -> T): T =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(networkFailure(error))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val guard = {
                            if (!continuation.isActive) throw CancellationException("Source network request ended")
                            ensureCurrent()
                        }
                        val value = response.use { guard(); consume(it, guard).also { guard() } }
                        continuation.resume(value) { _, _, _ -> }
                    } catch (error: Throwable) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(if (error is IOException) networkFailure(error) else error)
                        }
                    }
                }
            })
        }

    private fun responseEncoding(frame: JsonObject): String {
        val value = frame.get("responseEncoding") ?: return "utf8"
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isString || value.asString !in setOf("utf8", "base64")) denied()
        return value.asString
    }

    private fun responsePayload(response: Response, encoding: String): JsonObject {
        if (encoding !in setOf("utf8", "base64")) denied()
        val responseBody = response.body
        if (responseBody != null && responseBody.contentLength() > MAX_RESPONSE_BYTES) throw SourceResponseSizeException()
        val source = responseBody?.source()
        if (source != null && source.request(MAX_RESPONSE_BYTES + 1L)) throw SourceResponseSizeException()
        val bytes = source?.readByteArray() ?: byteArrayOf()
        return JsonObject().apply {
            addProperty("status", response.code)
            add("headers", JsonObject().apply { response.headers.names().forEach { name -> addProperty(name, response.header(name)) } })
            // Cookies from one response are never installed in a shared jar.
            add("setCookies", JsonArray().apply { response.headers.values("Set-Cookie").forEach(::add) })
            addProperty("body", if (encoding == "utf8") bytes.toString(Charsets.UTF_8) else "")
            if (encoding == "base64") addProperty("bodyBase64", Base64.getEncoder().encodeToString(bytes))
        }
    }

    private fun validateHeaders(headers: Map<String, String>) {
        if (headers.size > 32 || headers.entries.sumOf { it.key.length + it.value.length } > 16_384) denied()
        headers.forEach { (key, value) ->
            if (!HEADER_NAME.matches(key) || value.any { it == '\r' || it == '\n' || it == '\u0000' } ||
                key.lowercase() in FORBIDDEN_HEADERS
            ) denied()
        }
    }

    private class SourceCallIOException(val original: Exception) : IOException(original)

    private fun networkFailure(error: IOException): Throwable {
        val sourceFailure = generateSequence<Throwable>(error) { it.cause }
            .filterIsInstance<SourceCallIOException>().firstOrNull()
        return sourceFailure?.original ?: if (error is InterruptedIOException) {
            SourceException(SourceErrorCode.TIMEOUT)
        } else {
            SourceException(SourceErrorCode.NETWORK)
        }
    }

    companion object {
        const val MAX_REQUEST_BYTES = 256 * 1024
        const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
        const val API_CONCURRENCY = 4
        const val ARTWORK_CONCURRENCY = 2
        const val REQUEST_TIMEOUT_MS = 15_000L
        private const val MAX_ARTWORK_CACHE_BYTES = 128L * 1024 * 1024
        private const val MAX_ARTWORK_CACHE_FILES = 256
        private val HEADER_NAME = Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]+")
        private val FORBIDDEN_HEADERS = setOf(
            "host", "connection", "content-length", "transfer-encoding", "proxy-authorization", "proxy-connection",
        )

        internal fun artworkFile(url: String, directory: File): File {
            val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return File(directory, key)
        }

        private fun trimArtworkCache(directory: File, keep: File) {
            val cached = directory.listFiles().orEmpty().filter { it.isFile && it.name.matches(Regex("[a-f0-9]{64}")) }
                .sortedBy { it.lastModified() }
            var bytes = cached.sumOf { it.length() }
            var count = cached.size
            cached.filter { it != keep }.forEach { old ->
                if (bytes > MAX_ARTWORK_CACHE_BYTES || count > MAX_ARTWORK_CACHE_FILES) {
                    val size = old.length()
                    if (old.delete()) {
                        bytes -= size
                        count--
                    }
                }
            }
        }

        /** System DNS may return a local proxy's synthetic address; TLS still authenticates the hostname. */
        internal fun validateResolvedAddresses(addresses: List<InetAddress>) {
            if (addresses.isEmpty() || addresses.any { address ->
                    val bytes = address.address
                    val fakeIp = bytes.size == 4 && (bytes[0].toInt() and 255) == 198 &&
                        (bytes[1].toInt() and 255) in 18..19
                    !isPublicAddress(address) && !fakeIp
                }
            ) throw SourceException(SourceErrorCode.NETWORK)
        }

        /** A wildcard grants subdomains only and cannot target a public suffix. */
        fun validateGrant(grant: String) {
            if (grant.startsWith("*.")) {
                if (grant.length > 253) denied()
                val suffix = grant.removePrefix("*.")
                validateDomain(suffix)
                if ("https://$suffix".toHttpUrlOrNull()?.topPrivateDomain() == null) denied()
            } else {
                validateDomain(grant)
            }
        }

        /** Callers validate grants once when accepting the manifest or a web recipe. */
        fun isHostAllowed(host: String, grants: Collection<String>): Boolean {
            if (runCatching { validateDomain(host) }.isFailure) return false
            return grants.any { grant ->
                host == grant || grant.startsWith("*.") && host.endsWith(grant.removePrefix("*"))
            }
        }

        fun validateDomain(domain: String) {
            if (domain.length !in 4..253 || domain != domain.lowercase() || domain.endsWith('.') ||
                !domain.contains('.') || domain.contains('*') || domain.contains(':') ||
                runCatching { IDN.toASCII(domain) }.getOrNull() != domain ||
                !DOMAIN.matches(domain) ||
                domain.split('.').any { it.isBlank() || it.length > 63 || it.startsWith('-') || it.endsWith('-') } ||
                domain.endsWith(".local") || domain.endsWith(".localhost") || domain.endsWith(".internal") ||
                domain.all { it.isDigit() || it == '.' }
            ) denied()
        }

        fun isPublicAddress(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
                address.isSiteLocalAddress || address.isMulticastAddress
            ) return false
            val bytes = address.address.map { it.toInt() and 255 }
            if (bytes.size == 4) {
                return bytes[0] !in setOf(0, 10, 127) && bytes[0] < 224 &&
                    !(bytes[0] == 169 && bytes[1] == 254) && !(bytes[0] == 172 && bytes[1] in 16..31) &&
                    !(bytes[0] == 192 && bytes[1] in setOf(0, 168)) && !(bytes[0] == 100 && bytes[1] in 64..127) &&
                    !(bytes[0] == 198 && bytes[1] in 18..19)
            }
            // Permit global unicast only; reject ULA, mapped IPv4, transition and scoped addresses.
            return bytes.size == 16 && bytes[0] in 0x20..0x3f && address.hostAddress?.contains('%') != true &&
                !(bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0 && bytes[3] == 0) &&
                !(bytes[0] == 0x20 && bytes[1] == 0x02)
        }

        private val DOMAIN = Regex("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?")

        private fun denied(): Nothing = throw SourceException(SourceErrorCode.PLUGIN, "Source network permission denied")
    }
}
