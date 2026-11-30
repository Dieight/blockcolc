package com.blockcolc.preview.ui

import android.app.DownloadManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.blockcolc.preview.iris.*
import kotlinx.coroutines.*
import java.io.File
import kotlin.coroutines.coroutineContext

@Composable
internal fun IrisPackControls() {
    val ui = LocalNativeUi.current
    if (Build.VERSION.SDK_INT < 26) {
        Text(ui.text("可选包需要 Android 8 或更高版本。"))
        return
    }
    val context = LocalContext.current.applicationContext
    val pack = remember(context) { IrisPack(context) }
    val vk = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION) }
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(false) }
    var authorized by remember { mutableStateOf(false) }
    var image by remember { mutableStateOf<IrisImage?>(null) }
    var installedImage by remember { mutableStateOf<IrisImage?>(null) }
    var asset by remember { mutableStateOf<IrisAsset?>(null) }
    var transfer by remember { mutableStateOf<IrisTransfer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var task by remember { mutableStateOf<Job?>(null) }
    var remove by remember { mutableStateOf(false) }
    var gameReady by remember { mutableStateOf(false) }
    val imports = LocalIrisImports.current
    val ready = task == null && imports.job == null && !pending
    val failure = ui.text("操作失败，请检查包版本、设备架构、签名、网络及可用空间。")
    fun runTask(action: suspend () -> Unit) {
        if (task != null) return
        error = null
        task = scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = failure + " " + (e.localizedMessage ?: "") }
            finally { task = null }
        }
    }
    suspend fun stageDownload() {
        val result = withContext(Dispatchers.IO) {
            val job = coroutineContext.job
            pack.importDownload { job.ensureActive() }
        }
        image = result
        transfer = null
    }
    LaunchedEffect(pack,imports.revision) {
        withContext(Dispatchers.IO) {
            pack.reconcile()
            if (pack.staged.isFile) runCatching { pack.inspect(pack.staged) }.getOrNull() else null
        }?.let { image = it }
        while (isActive) {
            try {
                if (task == null) withContext(Dispatchers.IO) { pack.reconcile() }
                installed = pack.installed
                enabled = pack.enabled
                authorized = pack.authorized
                pending = pack.session >= 0
                if (!pack.staged.exists()) image = null
                transfer = withContext(Dispatchers.IO) { pack.transfer() }
                if (error == null && task == null && transfer?.status == DownloadManager.STATUS_SUCCESSFUL)
                    runTask { stageDownload() }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = failure }
            delay(1000)
        }
    }
    LaunchedEffect(installed) {
        installedImage=if(installed) withContext(Dispatchers.IO) { runCatching { pack.installedImage() }.getOrNull() } else null
    }
    LaunchedEffect(installed, task, imports.revision) {
        if (task == null) gameReady = installed && withContext(Dispatchers.IO) {
            runCatching { IrisGameImport.current(File(pack.root,"imports")) != null }.getOrDefault(false)
        }
    }
    Text(when {
        pending -> ui.text("等待系统安装器确认")
        enabled -> ui.text("已安装 · 已启用")
        installed -> ui.text("已安装 · 当前使用原渲染")
        image != null -> ui.text("已校验 · 待安装")
        else -> ui.text("尚未安装")
    })
    Text((pack.abi ?: ui.text("不支持的 CPU")) + " · " + if (vk)
        ui.text("检测到 Vulkan，GL 4.3 在启动 Iris 时实测。")
        else ui.text("设备未声明 Vulkan，Zink 可能无法启动。"))
    val shownImage=if(installed) installedImage else image
    val bytes = shownImage?.bytes ?: asset?.bytes
    if(installed) pack.prefs.getString("graphics",null)?.let { Text(it) }
    Text(if (bytes == null) ui.text("下载前检查本版本大小。首次初始化还需要本机合法导入的 MC 26.2 文件。")
        else ui.text("下载包 {0} 字节。", bytes))
    val disk = shownImage?.disk
    if (disk != null) Text(ui.text("安装及展开运行时至少需要 {0} 字节，游戏文件另计。", disk))
    else Text(ui.text("预计需约 350 MB 安装及展开运行时，下载暂存和游戏文件另计。"))
    Text(ui.text("启用光影会增加 GPU 负载、耗电和发热。"))

    if (!installed && !pending) {
        if (transfer == null && pack.abi != null) {
            if (asset == null) TextButton(enabled = ready, onClick = { runTask {
                asset = withContext(Dispatchers.IO) { pack.catalog() }
            } }) { Text(ui.text("查看可下载版本及大小")) }
            else TextButton(enabled = ready, onClick = { val selected = asset!!; runTask {
                withContext(Dispatchers.IO) { pack.download(selected) }
            } }) { Text(ui.text("下载可选包")) }
            TextButton(enabled = ready, onClick = { imports.choose(IrisFileKind.PACK) }) {
                Text(ui.text("离线导入可选包 APK"))
            }
        }
        if (image != null) TextButton(enabled = ready, onClick = {
            if (!authorized) pack.authorize() else runTask { withContext(Dispatchers.IO) { pack.requestChange(false) } }
        }) { Text(if (authorized) ui.text("安装已校验的可选包") else ui.text("允许系统安装可选包")) }
        if (image!=null) TextButton(enabled=ready,onClick={ runTask {
            withContext(Dispatchers.IO) { pack.discardStaged() }
            image=null
        } }) { Text(ui.text("清理待安装文件")) }
    }
    if (pending) TextButton(enabled=task==null,onClick={
        runTask { withContext(Dispatchers.IO) { pack.cancelChange() } }
    }) { Text(ui.text("取消系统安装请求")) }
    val progress = transfer
    if (progress != null) {
        when (progress.status) {
            DownloadManager.STATUS_PENDING -> Text(ui.text("等待 Android 调度下载。请确认网络已联网且未漫游。"))
            DownloadManager.STATUS_PAUSED -> Text(ui.text("系统已暂停下载，网络恢复后会重试。"))
        }
        Text("${progress.bytes} / ${progress.total} B")
        if (progress.total > 0) LinearProgressIndicator(progress = { (progress.bytes.toFloat()/progress.total).coerceIn(0f,1f) })
        if (progress.status == DownloadManager.STATUS_FAILED || error != null) {
            Text(ui.text("下载或校验失败，可清理后重新下载。"))
        }
        TextButton(enabled = ready, onClick = { runTask {
            withContext(Dispatchers.IO) { pack.cancelDownload() }; transfer = null
        } }) { Text(ui.text("取消并清理下载")) }
    }
    if (task != null || imports.job != null) {
        LinearProgressIndicator()
        TextButton(onClick = { task?.cancel(); imports.job?.cancel() }) { Text(ui.text("取消当前操作")) }
    }
    if (installed) {
        Text(ui.text("启动优化（下次启动 Iris 时生效）"), style = MaterialTheme.typography.titleMedium)
        for (option in IrisStartupOption.values()) {
            var selected by remember(pack, option) { mutableStateOf(pack.prefs.getBoolean(option.wireKey, false)) }
            NativeToggle(ui.text(option.title), ui.text(option.description), selected, enabled = ready) { value ->
                pack.prefs.edit().putBoolean(option.wireKey, value).apply()
                selected = value
            }
        }
        Text(if (gameReady) ui.text("MC 26.2 本机游戏文件已就绪。")
            else ui.text("导入由 prepare_android_game.py 从你的 MC 26.2 实例生成的个人 ZIP。"))
        TextButton(enabled = ready && !enabled, onClick = { imports.choose(IrisFileKind.GAME) }) {
            Text(ui.text("导入本机 MC 26.2 游戏文件"))
        }
        imports.progress?.let { (done,total) -> Text("${done} / ${total} B") }
        TextButton(enabled = ready && (gameReady || enabled), onClick = { runTask {
            withContext(Dispatchers.IO) { pack.setEnabled(!enabled) }; enabled = pack.enabled
        } }) { Text(if (enabled) ui.text("切回原渲染") else ui.text("启用 Iris 渲染")) }
        TextButton(enabled = ready, onClick = { if (authorized) remove = true else pack.authorize() }) {
            Text(ui.text("卸载可选包并释放空间"))
        }
    }
    imports.error?.let { Text("$failure $it", color = MaterialTheme.colorScheme.error) }
    val runtimeError = pack.prefs.getString("error", null)
    if (error != null || runtimeError != null) Text(error ?: when (runtimeError) {
        "invalidShader" -> ui.text("光影包无法读取。")
        "installer" -> ui.text("系统取消或拒绝了可选包变更。")
        else -> ui.text("光影渲染已回退：") + runtimeError
    }, color = MaterialTheme.colorScheme.error)
    if (remove) AlertDialog(onDismissRequest = { remove = false },
        title = { Text(ui.text("卸载 Iris 可选包？")) },
        text = { Text(ui.text("移除运行时、导入的光影和渲染缓存。任务、专注记录、蓝图和备份保留。")) },
        confirmButton = { TextButton(onClick = {
            remove = false
            runTask { withContext(Dispatchers.IO) { pack.requestChange(true) } }
        }) { Text(ui.text("卸载")) } },
        dismissButton = { TextButton(onClick = { remove = false }) { Text(ui.text("取消")) } })
}
