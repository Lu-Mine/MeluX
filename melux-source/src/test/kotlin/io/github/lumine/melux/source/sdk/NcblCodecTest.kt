package io.github.lumine.melux.source.sdk

import com.github.luben.zstd.Zstd
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Golden vectors pinned against the reference JavaScript encoder of the NCBL v3 envelope. */
class NcblCodecTest {
    @Test
    fun `chacha20 matches the RFC 8439 section 2-4-2 vector`() {
        val key = hex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f")
        val nonce = hex("000000000000004a00000000")
        val plaintext = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."
            .toByteArray(Charsets.US_ASCII)

        assertContentEquals(
            hex(
                "6e2e359a2568f98041ba0728dd0d6981" +
                    "e97e7aec1d4360c20a27afccfd9fae0b" +
                    "f91b65c5524733ab8f593dabcd62b357" +
                    "1639d624e65152ab8f530c359f0861d8" +
                    "07ca0dbf500d6a6156a38e088a22b65e" +
                    "52bc514d16ccf806818ce91ab7793736" +
                    "5af90bbf74a35be6b40b8eedf2785e42" +
                    "874d",
            ),
            NcblCodec.chacha20(key, 1, nonce, plaintext),
        )
    }

    @Test
    fun `pinned golden fixture decodes and re-encodes`() {
        val fixture = hex(
            "4e43424c03000000af0000112233445546778899aabbccddeeffdda20437ce173c34273cb03bffb85db8f3ce53bc2f1334a752303d26890094af4523000045230000470000004343650018ff1b6cb9941b28f88972cffab25592f3d6ba6ee5541e8968255d3d216f8b3fb2db4de708211c1ee2c3b37f30cbc73822701ded69fe999a6d40212206f0ded0de721f4668d6cf829045c944eb9d01ee10587498dc47c267dd06e81bf56420538170b557bb4100452300001ca9cd494d3919a68db18d5a90a09b642237878a22bb51c9d346227ae3b7c7bbd1c9c24fc38e1c4d0f0a1aad9bb657ff328e0493bc3bdd1dd4a5ffdf128d73d9b6",
        )
        val decoded = decode(fixture, FIXTURE_KEY)

        assertContentEquals(FIXTURE_META, decoded.meta)
        assertContentEquals(FIXTURE_BODY, Zstd.decompress(decoded.compressedBody, FIXTURE_BODY.size))
        assertEquals(0x2345L, readUInt32LittleEndian(fixture, 58))
        assertEquals(0x2345L, readUInt32LittleEndian(fixture, 62))

        val reencoded = NcblCodec.encode(FIXTURE_META, FIXTURE_BODY, fixedRandom()) {
            assertContentEquals(FIXTURE_BODY, it)
            decoded.compressedBody
        }
        assertContentEquals(fixture, reencoded)
    }

    @Test
    fun `random keys at or above 0xa3 are clamped before the RSA wrap`() {
        val rawKey = ByteArray(32) { it.toByte() }.also { it[0] = 0xa3.toByte() }
        val encoded = NcblCodec.encode(FIXTURE_META, FIXTURE_BODY, fixedRandom(rawKey)) { byteArrayOf(1, 2, 3) }

        assertContentEquals(
            hex("c21630a828082641cd04e82bb86d1af821637cb9901731be17a2384c157894da"),
            encoded.copyOfRange(26, 58),
        )
    }

    @Test
    fun `zstd compressed bodies survive the frame layout`() {
        val body = ByteArray(80_000) { index -> ((index * 73 + index / 19) and 0xff).toByte() }
        val encoded = NcblCodec.encode(FIXTURE_META, body, fixedRandom()) { Zstd.compress(it) }
        val compressed = decode(encoded, FIXTURE_KEY).compressedBody

        assertContentEquals(byteArrayOf(0x28, 0xb5.toByte(), 0x2f, 0xfd.toByte()), compressed.copyOfRange(0, 4))
        assertContentEquals(body, Zstd.decompress(compressed, body.size))
    }

    @Test
    fun `oversized metadata is rejected before any encryption`() {
        assertFailsWith<IllegalArgumentException> {
            NcblCodec.encode(ByteArray(0xffff), FIXTURE_BODY, fixedRandom()) { it }
        }
    }

    @Test
    fun `missing zstd becomes a recoverable encoding failure`() {
        val error = assertFailsWith<IllegalStateException> {
            NcblCodec.encode(FIXTURE_META, FIXTURE_BODY, fixedRandom()) { throw UnsatisfiedLinkError("unavailable") }
        }
        assertEquals("Zstd compression is unavailable", error.message)
    }

    private data class DecodedPayload(val meta: ByteArray, val compressedBody: ByteArray)

    private fun decode(payload: ByteArray, bodyKey: ByteArray): DecodedPayload {
        assertContentEquals(byteArrayOf(0x4e, 0x43, 0x42, 0x4c), payload.copyOfRange(0, 4))
        assertEquals(3L, readUInt32LittleEndian(payload, 4))
        val headerLength = readUInt16LittleEndian(payload, 8)
        val nonce = payload.copyOfRange(10, 22)
        val counter = readUInt32LittleEndian(payload, 22).ushr(2).toInt()
        val keyB = payload.copyOfRange(26, 58)
        assertEquals(0x4343, readUInt16LittleEndian(payload, 70))
        val metaLength = readUInt16LittleEndian(payload, 72)
        assertEquals(74 + metaLength, headerLength)
        val meta = NcblCodec.chacha20(keyB, counter, nonce, payload.copyOfRange(74, headerLength))

        val declaredBodyLength = readUInt32LittleEndian(payload, 66)
        assertEquals(declaredBodyLength, (payload.size - headerLength).toLong())
        val body = ByteArrayOutputStream()
        var offset = headerLength
        var nextSequence = readUInt32LittleEndian(payload, 58)
        while (offset < payload.size) {
            val frameLength = readUInt16LittleEndian(payload, offset)
            assertTrue(frameLength <= 0x8000)
            assertEquals(nextSequence, readUInt32LittleEndian(payload, offset + 2))
            body.write(NcblCodec.chacha20(bodyKey, counter, nonce, payload.copyOfRange(offset + 6, offset + 6 + frameLength)))
            offset += 6 + frameLength
            nextSequence = (nextSequence + 1) and 0xffff_ffffL
        }
        assertEquals(readUInt32LittleEndian(payload, 62) + 1, nextSequence)
        return DecodedPayload(meta, body.toByteArray())
    }

    private fun fixedRandom(key: ByteArray = FIXTURE_KEY): SecureRandom =
        FixedSecureRandom(key + FIXTURE_UUID + byteArrayOf(0x45, 0x23))

    private fun readUInt16LittleEndian(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun readUInt32LittleEndian(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xff) or
            ((bytes[offset + 1].toLong() and 0xff) shl 8) or
            ((bytes[offset + 2].toLong() and 0xff) shl 16) or
            ((bytes[offset + 3].toLong() and 0xff) shl 24)

    private class FixedSecureRandom(private val stream: ByteArray) : SecureRandom() {
        private var offset = 0

        override fun nextBytes(bytes: ByteArray) {
            check(offset + bytes.size <= stream.size) { "deterministic entropy stream exhausted" }
            stream.copyInto(bytes, destinationOffset = 0, startIndex = offset, endIndex = offset + bytes.size)
            offset += bytes.size
        }
    }

    private companion object {
        fun hex(value: String): ByteArray {
            require(value.length % 2 == 0)
            return ByteArray(value.length / 2) { index -> value.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
        }

        val FIXTURE_KEY = hex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f")
        val FIXTURE_UUID = hex("00112233445546778899aabbccddeeff")
        val FIXTURE_META =
            "{\"app\":\"MeiloX\",\"device\":{\"model\":\"Pixel 10 Pro\",\"locale\":\"zh-Hans-HK\",\"label\":\"听歌 🎧 東京\"}}"
                .toByteArray(Charsets.UTF_8)
        val FIXTURE_BODY = "1790300000\u0001play\u0001{\"id\":\"123456\",\"time\":7,\"source\":\"list\"}"
            .toByteArray(Charsets.UTF_8)
    }
}
