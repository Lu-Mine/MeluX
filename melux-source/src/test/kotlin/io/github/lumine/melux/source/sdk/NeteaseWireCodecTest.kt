package io.github.lumine.melux.source.sdk

import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.FormBody

class NeteaseWireCodecTest {
    private fun post(body: String) = Request.Builder()
        .url("https://interface.music.163.com/api/search")
        .post(body.toRequestBody())
        .build()

    private fun formField(request: Request, name: String): String? =
        (request.body as FormBody).let { form -> (0 until form.size).firstOrNull { form.name(it) == name } }?.let { index ->
            (request.body as FormBody).value(index)
        }

    @Test
    fun `api mode form-encodes the JSON payload`() {
        val encoded = NeteaseWireCodec.encodeRequest(post("""{"s":"melux","limit":30}"""), mapOf("mode" to "api"))

        assertEquals("POST", encoded.method)
        assertEquals("melux", formField(encoded, "s"))
        assertEquals("30", formField(encoded, "limit"))
    }

    @Test
    fun `api mode passes plain GET queries through`() {
        val request = Request.Builder().url("https://interface.music.163.com/api/search?s=melux").build()
        assertEquals(request, NeteaseWireCodec.encodeRequest(request, mapOf("mode" to "api")))
    }

    @Test
    fun `eapi mode round-trips through the response decoder`() {
        val plaintext = """{"song":"1"}"""
        val params = NeteaseWireCodec.encryptEApi("/api/song/detail", plaintext)
        val encoded = NeteaseWireCodec.encodeRequest(
            post(plaintext),
            mapOf("mode" to "eapi", "signingPath" to "/api/song/detail"),
        )

        assertTrue(params.matches(Regex("[0-9a-f]+")))
        assertEquals(params, formField(encoded, "params"))

        val decrypted = NeteaseWireCodec.decodeResponseBytes(hexToBytes(params), "eapi")
        assertTrue(decrypted.toString(Charsets.UTF_8).contains("/api/song/detail"))
        assertTrue(decrypted.toString(Charsets.UTF_8).contains(plaintext))
    }

    @Test
    fun `eapi responses are decrypted and gunzipped`() {
        val inner = """{"code":200,"result":{"songs":[]}}""".toByteArray(Charsets.UTF_8)
        val gzipped = ByteArrayOutputStream().also { output ->
            GZIPOutputStream(output).use { it.write(inner) }
        }.toByteArray()
        val encrypted = NeteaseCrypto.aesEcbEncrypt(gzipped, NeteaseProtocol.EAPI_KEY.toByteArray(Charsets.US_ASCII))

        assertContentEquals(inner, NeteaseWireCodec.decodeResponseBytes(encrypted, "eapi"))
        assertContentEquals(encrypted, NeteaseWireCodec.decodeResponseBytes(encrypted, "api"))
    }

    @Test
    fun `weapi mode emits params and a 256 digit encSecKey`() {
        val encoded = NeteaseWireCodec.encodeRequest(
            post("""{"s":"melux"}"""),
            mapOf("mode" to "weapi", "weapiKey" to "abcdefghijklmnop"),
        )

        val params = formField(encoded, "params")
        val encSecKey = formField(encoded, "encSecKey")
        assertTrue(params != null && params.isNotEmpty())
        assertEquals(256, encSecKey?.length)
    }

    @Test
    fun `invalid codec arguments and oversized bodies are rejected`() {
        listOf(
            mapOf("mode" to "unknown"),
            mapOf("mode" to "eapi"),
            mapOf("mode" to "eapi", "signingPath" to "relative"),
            mapOf("mode" to "weapi", "weapiKey" to "short"),
            mapOf("mode" to "api", "unexpected" to "1"),
        ).forEach { arguments ->
            val error = assertFailsWith<SourceException> { NeteaseWireCodec.encodeRequest(post("{}"), arguments) }
            assertEquals(SourceErrorCode.INVALID_RESPONSE, error.code, arguments.toString())
        }

        val oversized = assertFailsWith<SourceException> {
            NeteaseWireCodec.decodeResponseBytes(ByteArray(NeteaseWireCodec.MAX_RESPONSE_BYTES + 1), "eapi")
        }
        assertEquals(SourceErrorCode.INVALID_RESPONSE, oversized.code)
    }

    @Test
    fun `extra form fields must be string valued and bounded`() {
        val encoded = NeteaseWireCodec.encodeRequest(
            post("""{"s":"melux"}"""),
            mapOf("mode" to "api", "formFields" to """{"ydDeviceToken":"token"}"""),
        )
        assertEquals("token", formField(encoded, "ydDeviceToken"))

        assertFailsWith<SourceException> {
            NeteaseWireCodec.encodeRequest(
                post("{}"),
                mapOf("mode" to "api", "formFields" to """{"params":"reserved"}"""),
            )
        }
    }

    private fun hexToBytes(value: String): ByteArray =
        ByteArray(value.length / 2) { value.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
