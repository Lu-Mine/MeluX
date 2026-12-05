package io.github.lumine.melux.source.sdk

import java.math.BigInteger
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Wire constants of the NetEase web/mobile protocols. They are protocol parameters of the
 * upstream `.meisource` sources, not host credentials.
 */
internal object NeteaseProtocol {
    const val WEAPI_PRESET_KEY = "0CoJUm6Qyw8W8jud"
    const val WEAPI_IV = "0102030405060708"
    const val EAPI_KEY = "e82ckenh8dichen8"
    const val RSA_PUBLIC_EXPONENT = "010001"
    const val RSA_MODULUS = "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2e417629ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee255932575cce10b424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
    const val NCBL_RSA_MODULUS = "fd90bd466ff9bc8a3fec2fbcf263b90d5c564879fa5d7aab89b31c1d5cb4139d"
}

/** Pure JVM primitives behind the NetEase transport codec; no Android or native dependencies. */
internal object NeteaseCrypto {
    fun md5Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    fun aesEcbEncrypt(data: ByteArray, key: ByteArray): ByteArray =
        cipher("AES/ECB/PKCS5Padding", Cipher.ENCRYPT_MODE, key, null).doFinal(data)

    fun aesEcbDecrypt(data: ByteArray, key: ByteArray): ByteArray =
        cipher("AES/ECB/PKCS5Padding", Cipher.DECRYPT_MODE, key, null).doFinal(data)

    fun aesCbcEncrypt(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray =
        cipher("AES/CBC/PKCS5Padding", Cipher.ENCRYPT_MODE, key, iv).doFinal(data)

    /** Text-book RSA over the reversed key, as the weapi `encSecKey` field requires. */
    fun rsaEncryptReversed(text: String, exponentHex: String, modulusHex: String, width: Int): String {
        val value = BigInteger(toHex(text.reversed().toByteArray(Charsets.UTF_8)), 16)
        val result = value.modPow(BigInteger(exponentHex, 16), BigInteger(modulusHex, 16))
        return result.toString(16).padStart(width, '0')
    }

    /** Fixed-width RSA wrap used by the NCBL envelope. */
    fun rsaWrap(value: ByteArray, exponent: BigInteger, modulus: BigInteger, width: Int): ByteArray {
        val input = BigInteger(1, value)
        require(input < modulus) { "NCBL RSA input must be less than the public modulus" }
        val encoded = input.modPow(exponent, modulus).toByteArray()
        val offset = if (encoded.size > 1 && encoded[0] == 0.toByte()) 1 else 0
        val length = encoded.size - offset
        require(length <= width) { "NCBL RSA result exceeds its fixed-width field" }
        return ByteArray(width).also { encoded.copyInto(it, width - length, offset) }
    }

    fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun cipher(transformation: String, mode: Int, key: ByteArray, iv: ByteArray?): Cipher =
        Cipher.getInstance(transformation).apply {
            val spec = SecretKeySpec(key, "AES")
            if (iv == null) init(mode, spec) else init(mode, spec, IvParameterSpec(iv))
        }
}
