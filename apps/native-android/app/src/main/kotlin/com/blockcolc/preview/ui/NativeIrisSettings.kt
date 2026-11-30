package com.blockcolc.preview.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.blockcolc.world.iris.IrisShaderLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Only opening this section reads the optional runtime's local files. */
@Composable
internal fun NativeIrisSettings() {
    val context = LocalContext.current.applicationContext
    val ui = LocalNativeUi.current
    NativeSettingGroup("Iris 光影渲染可选包", "") {
        IrisPackControls()
        val library = remember(context) { IrisShaderLibrary(File(context.noBackupFilesDir, "iris/game")) }
        val scope = rememberCoroutineScope()
        var packs by remember { mutableStateOf(emptyList<String>()) }
        var selected by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var deleting by remember { mutableStateOf<String?>(null) }

        suspend fun refresh() {
            val state = withContext(Dispatchers.IO) { library.installed() to library.selected() }
            packs = state.first
            selected = state.second
        }

        fun change(operation: () -> Unit) {
            if (busy) return
            busy = true
            failed = false
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { operation() }
                    refresh()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    failed = true
                } finally {
                    busy = false
                }
            }
        }

        LaunchedEffect(library) {
            try { refresh() } catch (e: java.io.IOException) { failed = true }
        }
        val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) change {
                val resolver = context.contentResolver
                val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: "Shader.zip"
                try {
                    requireNotNull(resolver.openInputStream(uri)).use { library.install(it, name) }
                } catch (e: java.io.IOException) {
                    val prefs = context.getSharedPreferences("iris-renderer", android.content.Context.MODE_PRIVATE)
                    if (prefs.getBoolean("enabled", false)) prefs.edit().putBoolean("enabled",false)
                        .putString("error", "光影包无法读取 / Invalid shader pack").commit()
                    throw e
                }
            }
        }

        TextButton(enabled = !busy, onClick = { importer.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }) {
            Text(if (ui.language == "en") "Import Iris shader pack" else "导入 Iris 光影包")
        }
        if (busy) LinearProgressIndicator()
        if (failed) Text(
            if (ui.language == "en") "Could not read or save the shader pack. Check the ZIP and available storage."
            else "读取或保存光影包失败，请检查 ZIP 文件及剩余空间。",
            color = MaterialTheme.colorScheme.error
        )
        for (pack in packs) {
            val label = IrisShaderLibrary.displayName(pack)
            NativeInlineAction(label, { change { library.select(pack) } }, if (pack == selected) "check" else "map",
                ui.text(if (pack == selected) "使用中" else "使用"), enabled = !busy, checked = pack == selected)
            TextButton(enabled = !busy, onClick = { deleting = pack }) {
                Text(if (ui.language == "en") "Remove $label" else "移除 $label")
            }
        }
        val target = deleting
        if (target != null) AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(IrisShaderLibrary.displayName(target)) },
            text = { Text(if (ui.language == "en") "Remove this imported shader pack?" else "移除这个已导入的光影包？") },
            confirmButton = { TextButton(onClick = { deleting = null; change { library.remove(target) } }) { Text(ui.text("删除")) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(ui.text("取消")) } }
        )
    }
}
