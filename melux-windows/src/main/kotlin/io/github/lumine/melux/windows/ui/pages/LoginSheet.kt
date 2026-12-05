package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import io.github.lumine.melux.glasmio.components.LiquidGlassSegmentedControl
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.data.*
import io.github.lumine.melux.windows.ui.*
import io.github.lumine.melux.windows.ui.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun LoginSheet(source: ScriptMusicProvider, login: LoginService, onChanged: () -> Unit) {
    var session by remember { mutableStateOf<SessionState?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(retry) {
        error = null
        try { session = login.sessionState(source) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = describeFailure(e) }
    }
    val current = session
    if (current == null) {
        error?.let { ErrorBlock(it, onRetry = { retry++ }) } ?: LoadingBlock()
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (current.authenticated) {
            Text("当前账号已登录")
            ActionButton("退出登录", enabled = !busy, destructive = true, onClick = {
                busy = true
                scope.launch {
                    try { login.logout(source); onChanged(); session = null; retry++ }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = describeFailure(e) }
                    finally { busy = false }
                }
            })
            error?.let { NoticeLine(it) }
        } else {
            var tab by remember { mutableIntStateOf(0) }
            LiquidGlassSegmentedControl(LocalBackdrop.current, listOf("扫码登录", "Cookie 登录"), tab, { if (!busy) tab = it })
            val finish = { session = SessionState(true, null); onChanged() }
            if (tab == 0) QrLogin(source, login, finish) else {
                var cookie by remember { mutableStateOf("") }
                var failure by remember { mutableStateOf<String?>(null) }
                TextField(cookie, { cookie = it }, "本人账号的 Cookie 或 MUSIC_U", secret = true)
                NoticeLine("音源会在此电脑保存会话；请勿在共享账户下导入。")
                ActionButton(if (busy) "正在验证" else "导入并验证", enabled = !busy && cookie.isNotBlank(), icon = WindowsIcons.import, prominent = true, onClick = {
                    busy = true
                    failure = null
                    scope.launch {
                        try {
                            if (login.importCookie(source, cookie.trim())) { cookie = ""; finish() }
                            else failure = "Cookie 未通过验证，请重新粘贴。"
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failure = describeFailure(e) }
                        finally { busy = false }
                    }
                })
                failure?.let { NoticeLine(it) }
            }
        }
    }
}

@Composable
private fun QrLogin(source: ScriptMusicProvider, login: LoginService, onSuccess: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var code by remember { mutableStateOf<com.google.zxing.common.BitMatrix?>(null) }
    var message by remember { mutableStateOf("") }
    var terminal by remember { mutableStateOf(false) }
    LaunchedEffect(source, attempt) {
        code = null
        terminal = false
        message = "正在获取二维码"
        try {
            val ticket = login.requestQrTicket(source)
            code = QRCodeWriter().encode(ticket.url, BarcodeFormat.QR_CODE, 0, 0)
            message = "请使用网易云音乐 App 扫码"
            while (true) {
                delay(2_000)
                val status = login.pollQrStatus(source, ticket.key)
                message = login.describeQrCode(status)
                if (status.code == 803 && status.authenticated) { onSuccess(); break }
                if (login.isQrTerminal(status)) { terminal = true; break }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = describeFailure(e); terminal = true }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val matrix = code
        if (!terminal && matrix != null) Canvas(Modifier.size(176.dp).semantics { contentDescription = "登录二维码" }) {
            drawRect(Color.White)
            val cell = (size.minDimension / matrix.width).toInt().coerceAtLeast(1).toFloat()
            val start = ((size.minDimension - cell * matrix.width) / 2).toInt()
            for (y in 0 until matrix.height) for (x in 0 until matrix.width) if (matrix[x, y]) {
                drawRect(Color.Black, Offset(start + x * cell, start + y * cell), Size(cell, cell))
            }
        }
        Text(message)
        if (terminal) ActionButton("重新获取二维码", { attempt++ }, icon = WindowsIcons.retry)
    }
}
