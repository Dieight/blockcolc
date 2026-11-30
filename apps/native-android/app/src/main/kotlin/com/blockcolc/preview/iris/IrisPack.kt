package com.blockcolc.preview.iris

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.blockcolc.world.iris.IrisSplitManifest
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection

internal data class IrisAsset(val url: String, val bytes: Long, val digest: String)
internal data class IrisImage(val abi: String, val disk: Long, val bytes: Long)
internal typealias IrisTransfer = IrisDownloads.Transfer

internal enum class IrisStartupOption(val wireKey: String, val title: String, val description: String) {
    EARLY_GRAPHICS("irisEarlyGraphics", "优先检测图形驱动", "先验证桌面 GL 4.3。首次安装时，驱动不兼容即可跳过 Java 运行时的展开。"),
    QUICK_JIT("irisQuickJit", "优先 JVM 启动速度", "仅使用第一级即时编译，长时间运行时帧率可能降低。"),
    CLASS_CACHE("irisClassCache", "缓存 JVM 基础类", "成功渲染后尝试生成本机类归档，供以后启动复用，占用额外存储空间。"),
    EARLY_SCENE("irisEarlySceneDecode", "提前解码可视区块", "客户端启动时预读当前视野，额外使用 CPU 和内存。")
}

/** All file operations here are confined to the optional renderer. PackageInstaller
 * enforces the base APK's signing identity before adding or removing the split. */
@android.annotation.TargetApi(26)
internal class IrisPack(val context: Context) {
    val prefs = context.getSharedPreferences("iris-renderer", Context.MODE_PRIVATE)
    private val installer = context.packageManager.packageInstaller
    private val downloads by lazy { IrisDownloads(context) }
    val root = File(context.noBackupFilesDir, "iris")
    private val staging = File(context.cacheDir, "iris-install")
    val staged = File(staging, "verified.apk")
    val abi = Build.SUPPORTED_ABIS.firstOrNull { it == "arm64-v8a" || it == "x86_64" }
    @Suppress("DEPRECATION")
    private val baseInfo get() = context.packageManager.getPackageInfo(context.packageName, 0)
    val installed get() = baseInfo.splitNames?.contains(SPLIT) == true
    fun installedImage():IrisImage? {
        val info=context.packageManager.getApplicationInfo(context.packageName,0)
        val index=info.splitNames?.indexOf(SPLIT) ?: -1
        return info.splitSourceDirs?.getOrNull(index)?.let { inspect(File(it)) }
    }
    val enabled get() = installed && prefs.getBoolean("enabled", false)
    val authorized get() = Build.VERSION.SDK_INT >= 26 && context.packageManager.canRequestPackageInstalls()
    val session get() = prefs.getInt("installSession", -1)

    fun authorize() = context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    fun setEnabled(value: Boolean) {
        require(!value || installed)
        check(prefs.edit().putBoolean("enabled", value).remove("error").commit())
    }

    /** The catalog is fetched only on request. Each APK is pinned to this version and ABI. */
    fun catalog(): IrisAsset {
        val version = baseInfo.versionName ?: throw IOException("Missing application version")
        require(Regex("[0-9A-Za-z.-]+").matches(version))
        val name = "Blockcolc-Iris-" + version + "-" + (abi ?: throw IOException("Unsupported ABI")) + ".apk"
        for (tag in catalogTags(version)) {
            val conn = URL("https://api.github.com/repos/Dieight/blockcolc/releases/tags/" + tag)
                .openConnection() as HttpsURLConnection
            try {
                conn.connectTimeout = 10000
                conn.readTimeout = 12000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                if(conn.responseCode==404) continue
                if(conn.responseCode!=200) throw IOException("Release HTTP " + conn.responseCode)
                val release = JSONObject(String(conn.inputStream.use { limited(it,1024*1024) },Charsets.UTF_8))
                catalogAsset(tag,name,release)?.let { return it }
            } finally { conn.disconnect() }
        }
        throw IOException("此版本与设备架构尚无可下载的 Iris 包 / No matching Iris package has been published")
    }

    fun download(asset: IrisAsset) = downloads.start(Uri.parse(asset.url),asset.bytes,asset.digest)
    fun transfer():IrisTransfer? = downloads.state()
    fun cancelDownload() = downloads.cancel()

    fun importDownload(checkpoint: () -> Unit): IrisImage {
        val expected = prefs.getLong("assetBytes", 0)
        val digest = prefs.getString("assetHash", null) ?: throw IOException("Missing download digest")
        val result = downloads.completed().use { stage(it,expected,digest,checkpoint) }
        cancelDownload()
        return result
    }

    fun stage(input: InputStream, size: Long?, digest: String?, checkpoint: () -> Unit): IrisImage = synchronized(stageLock) {
        require(size == null || size in 1..MAX_BYTES)
        check(staging.isDirectory || staging.mkdirs())
        clearIncoming()
        val temp = File.createTempFile("incoming-", ".part", staging)
        try {
            IrisDownloads.copyVerified(input,temp,size ?: -1L,digest,MAX_BYTES) { checkpoint() }
            val image = inspect(temp)
            checkpoint()
            android.system.Os.rename(temp.path, staged.path)
            image
        } finally { temp.delete() }
    }

    private fun clearIncoming() {
        staging.listFiles { f -> f.name.startsWith("incoming-") && f.name.endsWith(".part") }
            ?.forEach { Files.deleteIfExists(it.toPath()) }
    }

    fun discardStaged() = synchronized(stageLock) {
        check(session<0)
        Files.deleteIfExists(staged.toPath())
        clearIncoming()
    }

    @Suppress("DEPRECATION")
    fun inspect(file: File): IrisImage = ZipFile(file).use { apk ->
        fun entry(name: String, limit: Int): ByteArray {
            val item = apk.getEntry(name) ?: throw IOException("Missing " + name)
            require(item.size in 1..limit.toLong())
            return apk.getInputStream(item).use { limited(it, limit) }
        }
        val manifest = entry("AndroidManifest.xml", 256*1024)
        val code = baseInfo.versionCode
        IrisSplitManifest.verify(manifest, context.packageName, code)
        val info = JSONObject(String(entry("assets/blockcolc-iris/pack.json", 16*1024), Charsets.UTF_8))
        val cpu = info.getString("abi")
        val image = info.getLong("imageBytes")
        val native = info.getLong("nativeBytes")
        require(info.getInt("schema") == 1 && info.getString("split") == SPLIT && info.getInt("code") == code
            && info.getString("package") == context.packageName && cpu == abi && info.getString("minecraft") == "26.2"
            && info.getString("manifestSha256") == hex(MessageDigest.getInstance("SHA-256").digest(manifest))
            && image in 1..MAX_EXPANDED && native in 1..MAX_BYTES && file.length() in 1..MAX_BYTES)
        IrisImage(cpu, image + native + file.length(), file.length())
    }

    fun requestChange(remove: Boolean) {
        check(authorized && session < 0)
        val bytes = if (remove) 0L else inspect(staged).also { require(root.parentFile!!.usableSpace >= it.disk) }.bytes
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_INHERIT_EXISTING)
        params.setAppPackageName(context.packageName)
        if (!remove) params.setSize(bytes)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { s ->
                if (remove) s.removeSplit(SPLIT)
                else staged.inputStream().use { input ->
                    s.openWrite("blockcolc_iris.apk", 0, bytes).use { out -> input.copyTo(out, 128*1024); s.fsync(out) }
                }
                check(prefs.edit().putInt("installSession", id).putBoolean("removing", remove).remove("error").commit())
                val intent = Intent(context, IrisInstallResult::class.java).setAction("com.blockcolc.IRIS_RESULT." + id)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val options = if (Build.VERSION.SDK_INT >= 35) ActivityOptions.makeBasic().apply {
                    // The foreground Settings action owns this explicit, session-specific callback.
                    pendingIntentCreatorBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                }.toBundle() else null
                val callback = PendingIntent.getActivity(context, id, intent, flags, options)
                s.commit(callback.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            prefs.edit().remove("installSession").remove("removing").commit()
            throw e
        }
    }

    fun cancelChange() {
        val id=session
        if (id<0) return
        val info=installer.getSessionInfo(id)
        if (info!=null) {
            check(info.installerPackageName==context.packageName)
            installer.abandonSession(id)
        }
        reconcile()
    }

    fun reconcile() {
        if (session >= 0 && installer.getSessionInfo(session) == null) {
            val expected = !prefs.getBoolean("removing", false)
            finishChange(installed == expected)
        }
        if (session < 0 && prefs.getBoolean("purge", false) && !installed) purge()
    }

    fun finishChange(success: Boolean) {
        val removing = prefs.getBoolean("removing", false)
        val edit = prefs.edit().remove("installSession").remove("removing")
        if (success && removing) edit.putBoolean("purge", true).putBoolean("enabled", false)
        if (success && !removing) edit.putBoolean("installedOnce",true)
        if (!success) edit.putString("error", "installer")
        check(edit.commit())
        if (success) {
            if (removing && !installed) purge() else staged.delete()
        }
    }

    private fun purge() {
        cancelDownload()
        for (dir in listOf(root, staging)) {
            if (dir.exists()) Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(path: Path, error: IOException?): FileVisitResult {
                    if (error != null) throw error
                    Files.delete(path)
                    return FileVisitResult.CONTINUE
                }
            })
        }
        check(prefs.edit().clear().commit())
    }

    companion object {
        internal fun catalogTags(version:String):List<String> =
            if ("-beta." in version) listOf("test-iris-rendering-v$version","v$version") else listOf("v$version")

        internal fun catalogAsset(tag:String,name:String,release:JSONObject):IrisAsset? {
            require(release.getString("tag_name")==tag && !release.getBoolean("draft"))
            val assets=release.getJSONArray("assets")
            val matches=(0 until assets.length()).map { assets.getJSONObject(it) }.filter { it.getString("name")==name }
            if(matches.isEmpty()) return null
            val entry=matches.single()
            val url="https://github.com/Dieight/blockcolc/releases/download/$tag/$name"
            val digest=entry.getString("digest")
            val length=entry.getLong("size")
            require(entry.getString("browser_download_url")==url && entry.getString("state")=="uploaded" &&
                length in 1..MAX_BYTES && digest.matches(Regex("sha256:[a-fA-F0-9]{64}")))
            return IrisAsset(url,length,digest.substringAfter(':').lowercase())
        }
        private val stageLock=Any()
        const val SPLIT = "blockcolc_iris"
        const val MAX_BYTES = 250_000_000L
        private const val MAX_EXPANDED = 1024L*1024*1024
        private fun hex(bytes: ByteArray) = com.blockcolc.updates.UpdatePolicy.hex(bytes)
        private fun limited(input: InputStream, max: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return out.toByteArray()
                if (out.size() + n > max) throw IOException("Invalid size")
                out.write(buffer, 0, n)
            }
        }
    }
}

class IrisPackageReplaced : android.content.BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if (intent.action!=Intent.ACTION_MY_PACKAGE_REPLACED || Build.VERSION.SDK_INT<26) return
        val pack=IrisPack(context.applicationContext)
        if (pack.session<0 && !pack.prefs.getBoolean("installedOnce",false) && !pack.prefs.getBoolean("purge",false)) return
        val result=goAsync()
        Thread({
            try {
                if (!pack.installed && pack.prefs.getBoolean("installedOnce",false))
                    pack.prefs.edit().putBoolean("enabled",false).putBoolean("purge",true).commit()
                pack.reconcile()
            } catch(e:Exception) { android.util.Log.w("BlockcolcIris","Deferred package cleanup",e) }
            finally { result.finish() }
        },"Iris-package-reconcile").start()
    }
}

class IrisInstallResult : Activity() {
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT<26) { finish(); return }
        val pack = IrisPack(applicationContext)
        val requested = intent.action?.removePrefix("com.blockcolc.IRIS_RESULT.")?.toIntOrNull() ?: -1
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, requested)
        if (id < 0 || id != requested || id != pack.session) { finish(); return }
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) startActivity(confirm) else pack.finishChange(false)
            }
            PackageInstaller.STATUS_SUCCESS -> pack.finishChange(true)
            else -> pack.finishChange(false)
        }
        finish()
    }
}
