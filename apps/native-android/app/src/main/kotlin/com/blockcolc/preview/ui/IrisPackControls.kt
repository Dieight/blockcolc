package com.blockcolc.preview.ui

import android.app.DownloadManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.blockcolc.preview.iris.*
import kotlinx.coroutines.*
import java.io.IOException
import java.io.File
import kotlin.coroutines.coroutineContext

@Composable
internal fun IrisPackControls() {
    val en = LocalNativeUi.current.language == "en"
    fun label(zh: String, english: String) = if (en) english else zh
    if (Build.VERSION.SDK_INT < 26) {
        Text(label("可选包需要 Android 8 或更高版本。", "The optional pack requires Android 8 or later."))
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
    var asset by remember { mutableStateOf<IrisAsset?>(null) }
    var transfer by remember { mutableStateOf<IrisTransfer?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var task by remember { mutableStateOf<Job?>(null) }
    var remove by remember { mutableStateOf(false) }
    var gameReady by remember { mutableStateOf(false) }
    var gameProgress by remember { mutableStateOf<Pair<Long,Long>?>(null) }
    val ready = task == null && !pending
    val failure = label("操作失败，请检查包版本、设备架构、签名、网络及可用空间。", "Check the pack version, ABI, signature, network and free space.")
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
    LaunchedEffect(pack) {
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
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTask {
            val result = withContext(Dispatchers.IO) {
                val job = coroutineContext.job
                val resolver = context.contentResolver
                val length = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }?.takeIf { it > 0 }
                resolver.openInputStream(uri)?.use { pack.stage(it, length, null) { job.ensureActive() } }
                    ?: throw IOException("Could not open selected file")
            }
            image = result
        }
    }
    LaunchedEffect(installed, task) {
        if (task == null) gameReady = installed && withContext(Dispatchers.IO) {
            runCatching { IrisGameImport.current(File(pack.root,"imports")) != null }.getOrDefault(false)
        }
    }
    val gamePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTask {
            try {
                withContext(Dispatchers.IO) {
                    val job = coroutineContext.job
                    val recipe = context.assets.open("blockcolc-iris/game-lock.json").bufferedReader().use { it.readText() }
                    val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open game archive")
                    stream.use { input -> IrisGameImport.install(File(pack.root,"imports"),recipe,input) { done,total ->
                        job.ensureActive()
                        gameProgress = done to total
                    } }
                }
                gameReady = true
            } finally { gameProgress = null }
        }
    }

    Text(when {
        pending -> label("等待系统安装器确认", "Waiting for the system installer")
        enabled -> label("已安装 · 已启用", "Installed · enabled")
        installed -> label("已安装 · 当前使用原渲染", "Installed · using the original renderer")
        image != null -> label("已校验 · 待安装", "Verified · ready to install")
        else -> label("尚未安装", "Not installed")
    })
    Text((pack.abi ?: label("不支持的 CPU", "Unsupported CPU")) + " · " + if (vk)
        label("检测到 Vulkan，GL 4.3 在启动 Iris 时实测。", "Vulkan detected. GL 4.3 is tested when Iris starts.")
        else label("设备未声明 Vulkan，Zink 可能无法启动。", "Vulkan is unavailable or unreported. Zink may be unsupported."))
    val bytes = image?.bytes ?: asset?.bytes
    if(installed) pack.prefs.getString("graphics",null)?.let { Text(it) }
    Text(if (bytes == null) label("下载前检查本版本大小。首次初始化还需要本机合法导入的 MC 26.2 文件。",
        "Check this version's download size below. First setup also requires locally imported Minecraft 26.2 files.")
        else label("下载包 ${bytes} 字节。", "Download: ${bytes} bytes."))
    val disk = image?.disk
    if (disk != null) Text(label("安装及展开运行时至少需要 ${disk} 字节，游戏文件另计。",
        "At least ${disk} bytes for installation and runtime files, plus game data."))
    else Text(label("预计需约 350 MB 安装及展开运行时，下载暂存和游戏文件另计。",
        "Allow about 350 MB for the installed runtime, plus download staging and game files."))
    Text(label("启用光影会增加 GPU 负载、耗电和发热。", "Shaders increase GPU load, battery use and heat."))

    if (!installed && !pending) {
        if (transfer == null && pack.abi != null) {
            if (asset == null) TextButton(enabled = ready, onClick = { runTask {
                asset = withContext(Dispatchers.IO) { pack.catalog() }
            } }) { Text(label("查看可下载版本及大小", "Check available download and size")) }
            else TextButton(enabled = ready, onClick = { val selected = asset!!; runTask {
                withContext(Dispatchers.IO) { pack.download(selected) }
            } }) { Text(label("下载可选包", "Download optional pack")) }
            TextButton(enabled = ready, onClick = { picker.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "application/zip")) }) {
                Text(label("离线导入可选包 APK", "Import optional pack APK"))
            }
        }
        if (image != null) TextButton(enabled = ready, onClick = {
            if (!authorized) pack.authorize() else runTask { withContext(Dispatchers.IO) { pack.requestChange(false) } }
        }) { Text(if (authorized) label("安装已校验的可选包", "Install verified pack") else label("允许系统安装可选包", "Authorize package installation")) }
    }
    val progress = transfer
    if (progress != null) {
        Text("${progress.bytes} / ${progress.total} B")
        if (progress.total > 0) LinearProgressIndicator(progress = { (progress.bytes.toFloat()/progress.total).coerceIn(0f,1f) })
        if (progress.status == DownloadManager.STATUS_FAILED || error != null) {
            Text(label("下载或校验失败，可清理后重新下载。", "Download or verification failed. Clear it and retry."))
        }
        TextButton(enabled = ready, onClick = { runTask {
            withContext(Dispatchers.IO) { pack.cancelDownload() }; transfer = null
        } }) { Text(label("取消并清理下载", "Cancel and clear download")) }
    }
    if (task != null) {
        LinearProgressIndicator()
        TextButton(onClick = { task?.cancel() }) { Text(label("取消当前操作", "Cancel operation")) }
    }
    if (installed) {
        Text(if (gameReady) label("MC 26.2 本机游戏文件已就绪。", "Local Minecraft 26.2 files are ready.")
            else label("导入由 prepare_android_game.py 从你的 MC 26.2 实例生成的个人 ZIP。", "Import the personal ZIP prepared from your MC 26.2 installation with prepare_android_game.py."))
        TextButton(enabled = ready && !enabled, onClick = { gamePicker.launch(arrayOf("application/zip","application/octet-stream")) }) {
            Text(label("导入本机 MC 26.2 游戏文件", "Import local Minecraft 26.2 files"))
        }
        gameProgress?.let { (done,total) -> Text("${done} / ${total} B") }
        TextButton(enabled = ready && (gameReady || enabled), onClick = { runTask {
            withContext(Dispatchers.IO) { pack.setEnabled(!enabled) }; enabled = pack.enabled
        } }) { Text(if (enabled) label("切回原渲染", "Use original renderer") else label("启用 Iris 渲染", "Enable Iris rendering")) }
        TextButton(enabled = ready, onClick = { if (authorized) remove = true else pack.authorize() }) {
            Text(label("卸载可选包并释放空间", "Uninstall pack and free storage"))
        }
    }
    val runtimeError = pack.prefs.getString("error", null)
    if (error != null || runtimeError != null) Text(error ?: when (runtimeError) {
        "installer" -> label("系统取消或拒绝了可选包变更。", "The system cancelled or rejected the package change.")
        else -> label("光影渲染已回退：", "Shader renderer fallback: ") + runtimeError
    }, color = MaterialTheme.colorScheme.error)
    if (remove) AlertDialog(onDismissRequest = { remove = false },
        title = { Text(label("卸载 Iris 可选包？", "Uninstall Iris pack?")) },
        text = { Text(label("移除运行时、导入的光影和渲染缓存。任务、专注记录、蓝图和备份保留。",
            "Remove the runtime, imported shaders and renderer cache. Tasks, focus history, blueprints and backups are kept.")) },
        confirmButton = { TextButton(onClick = {
            remove = false
            runTask { withContext(Dispatchers.IO) { pack.requestChange(true) } }
        }) { Text(label("卸载", "Uninstall")) } },
        dismissButton = { TextButton(onClick = { remove = false }) { Text(label("取消", "Cancel")) } })
}
