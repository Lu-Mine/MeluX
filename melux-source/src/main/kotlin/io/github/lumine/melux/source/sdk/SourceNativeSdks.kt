package io.github.lumine.melux.source.sdk

import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import okhttp3.Interceptor

/**
 * The only host codecs a plugin may select. Names outside [DECLARABLE] are rejected at manifest
 * time; declared but unimplemented primitives fail the operation instead of the whole source.
 */
object SourceNativeSdks {
    val DECLARABLE: Set<String> = setOf(
        "netease.transport",
        "netease.urs",
        "netease.securityHeaders",
        "netease.ursPuzzle",
        "netease.ursCaptcha",
        "netease.history",
    )

    val IMPLEMENTED: Set<String> = setOf("netease.transport")

    fun interceptor(name: String, arguments: Map<String, String>): Interceptor = when (name) {
        "netease.transport" -> NeteaseWireCodec.interceptor(arguments)
        else -> throw SourceException(SourceErrorCode.UNSUPPORTED, "Unsupported native SDK")
    }
}
