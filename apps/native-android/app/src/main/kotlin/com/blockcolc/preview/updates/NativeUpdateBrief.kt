package com.blockcolc.preview.updates

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Handler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.blockcolc.preview.BuildConfig
import com.blockcolc.updates.*
import java.util.concurrent.Executor

/** One local editorial selection for one binary; no remote text or historical queue. */
internal val releaseBrief: UpdateBrief? = UpdateBrief(
    BriefBuild("3.3.0-beta.13", 160),
    listOf(
        BriefItem(
            BriefKind.NEW,
            BriefCopy("交互新手教程与天气画纸", "新手教程新增可旋转互动建造演示，普通模式计时页加入素雅画纸雨雪，并支持两档拆除已落成纪念建筑。"),
            BriefCopy("Interactive tour and gallery weather", "Try building a landmark in the quick tour, enjoy subtle weather on the timer sheet, and remove completed monuments."),
        ),
        BriefItem(
            BriefKind.EXPERIENCE_FIX,
            BriefCopy("镜头旋转与飞跃流畅度", "修复室内转角、大建筑飞跃起手以及近距环绕小建筑时的卡顿，世界拖动与缩放更跟手。"),
            BriefCopy("Smoother world camera motion", "Eliminated stutters during indoor turns, large building flights, and close orbits around small landmarks."),
        ),
        BriefItem(
            BriefKind.IMPROVED,
            BriefCopy("世界好友浮卡与像素图标", "好友卡片改为悬浮跟随世界建筑，新增多枚专属像素图标，并统一说明气泡与页面防跳动布局。"),
            BriefCopy("Floating friend cards and icons", "Anchored friend cards above world cottages, added dedicated pixel icons, and stabilized layout shifts across pages."),
        ),
    ),
)

/**
 * Owned by NativeUpdateController, not by an account, workspace or Activity.
 * The receipt lives beside the updater's local preferences, outside all
 * user-exported state. App backup and device transfer are disabled.
 */
internal class NativeUpdateBrief(
    private val app: Context,
    private val preferences: SharedPreferences,
    private val worker: Executor,
    private val main: Handler,
) {
    private var started = false
    val presentation = BriefPresentation { receipt ->
        preferences.edit().putString(KEY, receipt).apply()
    }

    /** Called on the main thread once an actual workspace or first-use page exists. */
    fun start(existingWorkspace: Boolean) {
        if (started || BuildConfig.APPLICATION_ID != "com.blockcolc.app") return
        started = true
        worker.execute {
            // Optional editorial UI must never prevent opening the timer.
            val result = runCatching { prepare(existingWorkspace) }.getOrNull()
            if (result != null) main.post {
                presentation.offer(result.first, result.second)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun prepare(existingWorkspace: Boolean): Pair<UpdateBrief, String>? {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_META_DATA)
        if (info.applicationInfo?.metaData?.getBoolean(AndroidApkIdentity.PRIVATE_FLAG) == true) return null
        if (info.versionName != BuildConfig.VERSION_NAME || info.versionCode != BuildConfig.VERSION_CODE) return null
        val installed = BriefBuild(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        val brief = releaseBrief?.forInstall(installed)
        val raw = preferences.all[KEY]?.let { it as? String ?: "" }
        val receipt = BriefReceipt.observe(
            raw, installed, brief != null, existingWorkspace, info.firstInstallTime, info.lastUpdateTime,
        )
        val next = receipt.encode(info.firstInstallTime)
        if (raw != next && !preferences.edit().putString(KEY, next).commit()) return null
        if (brief == null || !receipt.pending) return null
        return brief to receipt.copy(pending = false).encode(info.firstInstallTime)
    }

    private companion object {
        const val KEY = "installed-brief-v1"
    }
}

/** Ownership is a live host identity, never a saved Activity boolean. A
 * replaced host may give back an unseen issue but cannot dismiss its successor. */
internal class BriefPresentation(private val acknowledge: (String) -> Unit) {
    var issue by mutableStateOf<UpdateBrief?>(null)
        private set
    private var owner by mutableStateOf<Any?>(null)
    private var receipt: String? = null
    val available get() = owner == null

    fun offer(edition: UpdateBrief, pendingReceipt: String) {
        receipt = pendingReceipt
        issue = edition
    }

    fun claim(host: Any): Boolean {
        if (!available || issue == null) return false
        owner = host
        return true
    }

    fun visible(host: Any) {
        if (owner !== host) return
        val pending = receipt ?: return
        receipt = null
        acknowledge(pending)
    }

    fun release(host: Any) {
        if (owner !== host) return
        if (receipt == null) issue = null
        owner = null
    }
}
