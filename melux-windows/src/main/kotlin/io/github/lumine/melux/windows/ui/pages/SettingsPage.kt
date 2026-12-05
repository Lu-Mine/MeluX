package io.github.lumine.melux.windows.ui.pages

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lumine.melux.core.model.SourceStatus
import io.github.lumine.melux.glasmio.overlay.LocalGlasmioOverlayController
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.windows.di.AppDependencies
import io.github.lumine.melux.windows.ui.*
import io.github.lumine.melux.windows.ui.components.*
import java.awt.FileDialog
import java.awt.Window
import java.io.File
import kotlinx.coroutines.*

@Composable
internal fun SettingsPage(app: AppDependencies, owner: Window) {
    val insets = LocalContentInsets.current
    val sources by app.session.installed.collectAsState()
    val active by app.session.current.collectAsState()
    val overlay = LocalGlasmioOverlayController.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { withContext(Dispatchers.IO) { block() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = describeFailure(e) }
            finally { busy = false }
        }
    }
    val scroll = rememberScrollState()
    TrackBackdropScroll(scroll)
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = insets.start, end = insets.end, top = 12.dp, bottom = 36.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle("音源设置")
        ActionButton("安装音源", enabled = !busy, icon = WindowsIcons.plus, onClick = {
            val picker = FileDialog(owner as java.awt.Frame, "选择 .meisource 音源包", FileDialog.LOAD)
            val file = try { picker.file = "*.meisource"; picker.isVisible = true; picker.files.firstOrNull() } finally { picker.dispose() }
            if (file != null) overlay.showAlert("安装 ${file.name}？", "请只安装你信任的音源。相同标识的已安装版本会被替换。", "安装", "取消") {
                perform { app.manager.install(file) }
            }
        })
        error?.let { NoticeLine(it) }
        for (source in sources) key(source) {
            val status = remember(source) { source.status }
            val enabled = status != SourceStatus.DISABLED
            Text("${source.displayName}  ${source.version}")
            NoticeLine(listOfNotNull(status.describe(), "当前音源".takeIf { active === source }).joinToString(" · "))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active !== source && enabled) ActionButton("设为默认", { app.session.select(source.id) }, enabled = !busy)
                ActionButton(if (enabled) "停用" else "启用", { perform { app.manager.setEnabled(source.manifest.id, !enabled) } }, enabled = !busy)
                if (source.configFields.isNotEmpty()) ActionButton("配置", { overlay.showSheet("${source.displayName}配置") { dismiss -> ConfigFields(app, source, dismiss) } }, enabled = !busy)
                ActionButton("卸载", enabled = !busy, destructive = true, icon = WindowsIcons.trash, onClick = {
                    overlay.showAlert("卸载${source.displayName}？", "这会删除此音源的本地配置与登录会话。要恢复音源，需要重新安装。", "卸载", "取消", true) {
                        perform { app.manager.uninstall(source.manifest.id) }
                    }
                })
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun ConfigFields(app: AppDependencies, source: ScriptMusicProvider, dismiss: () -> Unit) {
    var values by remember { mutableStateOf<Map<String, String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(source) { values = withContext(Dispatchers.IO) { app.store.state(source.manifest.id).config } }
    val fields = values ?: return
    Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (field in source.configFields) {
            Text(field.label)
            TextField(fields[field.key].orEmpty(), { values = fields + (field.key to it) }, if (field.required) "必填" else "选填", secret = field.secret)
        }
    }
    Spacer(Modifier.height(8.dp))
    error?.let { NoticeLine(it) }
    ActionButton("保存配置", enabled = !saving && source.configFields.none { it.required && fields[it.key].isNullOrBlank() }, onClick = {
        saving = true
        scope.launch {
            try { withContext(Dispatchers.IO) { app.manager.updateConfig(source.manifest.id, fields.filterValues { it.isNotBlank() }) }; dismiss() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = describeFailure(e) }
            finally { saving = false }
        }
    })
}
