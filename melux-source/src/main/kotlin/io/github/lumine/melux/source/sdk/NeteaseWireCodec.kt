package io.github.lumine.melux.source.sdk

import com.google.gson.JsonParser
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.source.script.SourceResponseSizeException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/**
 * Wire encoding for the NetEase `api` / `weapi` / `eapi` transports. Source scripts supply the
 * complete URL, headers, cookies and plaintext body; the host only encodes and decodes bytes.
 */
internal object NeteaseWireCodec {
    const val MAX_REQUEST_BYTES = 256 * 1024
    const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    private val argumentNames = setOf("mode", "signingPath", "formFields", "weapiKey")
    private val weapiKeyPattern = Regex("[A-Za-z0-9]{16}")

    fun interceptor(arguments: Map<String, String>): Interceptor = Interceptor { chain ->
        val request = encodeRequest(chain.request(), arguments)
        val response = chain.proceed(request)
        val body = response.body ?: return@Interceptor response
        val contentType = body.contentType()
        val bytes = body.use {
            if (it.contentLength() > MAX_RESPONSE_BYTES || it.source().request(MAX_RESPONSE_BYTES + 1L)) {
                throw SourceResponseSizeException()
            }
            it.bytes()
        }
        val decoded = if (response.isSuccessful) decodeResponseBytes(bytes, mode(arguments)) else bytes
        response.newBuilder().body(decoded.toResponseBody(contentType)).build()
    }

    internal fun encodeRequest(request: Request, arguments: Map<String, String>): Request {
        val mode = mode(arguments)
        // Plain API queries already carry their complete payload in the URL.
        if (request.method == "GET" && mode == "api" && arguments.size == 1) return request
        if (request.method != "POST") invalid()
        val body = request.body ?: invalid()
        if (body.contentLength() !in 0..MAX_REQUEST_BYTES.toLong()) invalid()
        val buffer = Buffer()
        body.writeTo(buffer)
        if (buffer.size > MAX_REQUEST_BYTES) invalid()
        val serialized = buffer.readUtf8()
        val value = runCatching { JsonParser.parseString(serialized) }.getOrElse { invalid() }
        if (!value.isJsonObject) invalid()
        val form = FormBody.Builder()
        when (mode) {
            "eapi" -> {
                val path = arguments["signingPath"]?.takeIf {
                    it.startsWith('/') && it.length <= 8192 && it.none { char -> char in "\u0000\r\n?#" }
                } ?: invalid()
                form.add("params", encryptEApi(path, serialized))
            }
            "weapi" -> {
                val key = arguments["weapiKey"]?.takeIf { weapiKeyPattern.matches(it) } ?: invalid()
                val presetKey = NeteaseProtocol.WEAPI_PRESET_KEY.toByteArray(Charsets.US_ASCII)
                val iv = NeteaseProtocol.WEAPI_IV.toByteArray(Charsets.US_ASCII)
                val first = NeteaseCrypto.aesCbcEncrypt(serialized.toByteArray(Charsets.UTF_8), presetKey, iv)
                val second = NeteaseCrypto.aesCbcEncrypt(Base64.getEncoder().encode(first), key.toByteArray(Charsets.US_ASCII), iv)
                form.add("params", Base64.getEncoder().encodeToString(second))
                form.add(
                    "encSecKey",
                    NeteaseCrypto.rsaEncryptReversed(
                        key,
                        NeteaseProtocol.RSA_PUBLIC_EXPONENT,
                        NeteaseProtocol.RSA_MODULUS,
                        width = 256,
                    ),
                )
            }
            "api" -> value.asJsonObject.entrySet().forEach { (name, field) ->
                form.add(name, if (field.isJsonPrimitive) field.asString else field.toString())
            }
        }
        arguments["formFields"]?.let { serializedFields ->
            val fields = runCatching { JsonParser.parseString(serializedFields) }.getOrElse { invalid() }
            if (!fields.isJsonObject || fields.asJsonObject.size() > 32 || serializedFields.length > 32_768) invalid()
            fields.asJsonObject.entrySet().forEach { (name, field) ->
                if (name in setOf("params", "encSecKey") || name.length !in 1..128 ||
                    !field.isJsonPrimitive || !field.asJsonPrimitive.isString || field.asString.length > 16_384
                ) invalid()
                form.add(name, field.asString)
            }
        }
        val encoded = form.build()
        if (encoded.contentLength() > MAX_REQUEST_BYTES) invalid()
        return request.newBuilder().post(encoded).header("Content-Type", encoded.contentType().toString()).build()
    }

    internal fun decodeResponseBytes(bytes: ByteArray, mode: String, limit: Int = MAX_RESPONSE_BYTES): ByteArray {
        if (limit !in 1..MAX_RESPONSE_BYTES) invalid()
        if (bytes.size > limit) throw oversized()
        val looksLikeJson = bytes.firstOrNull { (it.toInt() and 0xff) > 32 } in listOf('{'.code.toByte(), '['.code.toByte())
        if (mode != "eapi" || bytes.isEmpty() || looksLikeJson) return bytes
        val decrypted = try {
            NeteaseCrypto.aesEcbDecrypt(bytes, NeteaseProtocol.EAPI_KEY.toByteArray(Charsets.US_ASCII))
        } catch (_: Exception) {
            return bytes
        }
        if (decrypted.size > limit) throw oversized()
        if (decrypted.size < 2 || decrypted[0] != 0x1f.toByte() || decrypted[1] != 0x8b.toByte()) return decrypted
        return try {
            GZIPInputStream(ByteArrayInputStream(decrypted)).use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > limit) throw oversized()
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } catch (error: SourceException) {
            throw error
        } catch (_: Exception) {
            bytes
        }
    }

    internal fun encryptEApi(path: String, data: String): String {
        val digest = NeteaseCrypto.md5Hex(("nobody$path" + "use$data" + "md5forencrypt").toByteArray(Charsets.UTF_8))
        val plaintext = "$path-36cd479b6b5-$data-36cd479b6b5-$digest"
        return NeteaseCrypto.toHex(
            NeteaseCrypto.aesEcbEncrypt(plaintext.toByteArray(Charsets.UTF_8), NeteaseProtocol.EAPI_KEY.toByteArray(Charsets.US_ASCII)),
        )
    }

    private fun mode(arguments: Map<String, String>): String {
        if (arguments.keys.any { it !in argumentNames } || arguments.values.sumOf { it.length } > 65_536) invalid()
        return arguments["mode"]?.takeIf { it in setOf("api", "weapi", "eapi") } ?: invalid()
    }

    private fun oversized(): SourceException = SourceResponseSizeException()

    private fun invalid(): Nothing = throw SourceException(SourceErrorCode.INVALID_RESPONSE, "Invalid wire codec input")
}
