package io.github.lumine.melux.windows.data

import com.google.gson.JsonObject
import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.source.script.ScriptMusicProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Result of `login.qrKey`: the opaque key plus the URL the QR code must encode. */
data class QrTicket(val key: String, val url: String)

/** Result of `login.qrStatus`: the NetEase status code and whether the session is now authorized. */
data class QrStatus(val code: Int, val authenticated: Boolean)

/** Result of `login.sessionState`. `kind` stays null while the session is anonymous. */
data class SessionState(val authenticated: Boolean, val kind: String?)

/** Thin wrapper over the `login` feature family of one source. */
class LoginService {
    private companion object {
        const val FEATURE = "login"
        const val QR_EXPIRED = 800
        const val QR_WAITING = 801
        const val QR_SCANNED = 802
        const val QR_AUTHORIZED = 803
    }

    fun supportsLogin(provider: ScriptMusicProvider): Boolean =
        provider.manifest.features[FEATURE]?.containsAll(listOf("sessionState", "qrKey", "qrStatus", "importCookie", "logout")) == true

    suspend fun sessionState(provider: ScriptMusicProvider): SessionState = withContext(Dispatchers.IO) {
        val raw = provider.invokeFeature(FEATURE, "sessionState", JsonObject()).asJsonObject
        SessionState(
            authenticated = raw.get("authenticated")?.takeUnless { it.isJsonNull }?.asBoolean ?: false,
            kind = raw.get("kind")?.takeUnless { it.isJsonNull }?.asString,
        )
    }

    suspend fun requestQrTicket(provider: ScriptMusicProvider): QrTicket = withContext(Dispatchers.IO) {
        val raw = provider.invokeFeature(FEATURE, "qrKey", JsonObject()).asJsonObject
        val key = raw.get("key")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
        val url = raw.get("url")?.takeUnless { it.isJsonNull }?.asString.orEmpty()
        if (key.isBlank() || url.isBlank()) throw SourceException(SourceErrorCode.INVALID_RESPONSE)
        QrTicket(key, url)
    }

    suspend fun pollQrStatus(provider: ScriptMusicProvider, key: String): QrStatus = withContext(Dispatchers.IO) {
        val raw = provider.invokeFeature(
            FEATURE,
            "qrStatus",
            JsonObject().apply { addProperty("key", key) },
        ).asJsonObject
        QrStatus(
            code = raw.get("code")?.takeUnless { it.isJsonNull }?.asInt ?: throw SourceException(SourceErrorCode.INVALID_RESPONSE),
            authenticated = raw.get("authenticated")?.takeUnless { it.isJsonNull }?.asBoolean ?: false,
        )
    }

    /** The cookie is passed straight to the source and never stored or logged by the host. */
    suspend fun importCookie(provider: ScriptMusicProvider, cookie: String): Boolean = withContext(Dispatchers.IO) {
        val result = provider.invokeFeature(FEATURE, "importCookie", JsonObject().apply { addProperty("cookie", cookie) })
        result.asJsonObject.get("authenticated")?.asBoolean == true
    }

    suspend fun logout(provider: ScriptMusicProvider) = withContext(Dispatchers.IO) {
        provider.invokeFeature(FEATURE, "logout", JsonObject())
        Unit
    }

    fun describeQrCode(status: QrStatus): String = when (status.code) {
        QR_EXPIRED -> "二维码已过期"
        QR_WAITING -> "请使用网易云音乐 App 扫码"
        QR_SCANNED -> "已扫码，请在手机上确认登录"
        QR_AUTHORIZED -> if (status.authenticated) "登录成功" else "授权未完成"
        else -> "登录状态异常（${status.code}）"
    }

    fun isQrTerminal(status: QrStatus): Boolean = status.code != QR_WAITING && status.code != QR_SCANNED
}
