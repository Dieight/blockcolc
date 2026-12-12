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
    BriefBuild("3.3.0-beta.4", 151),
    listOf(
        BriefItem(
            BriefKind.IMPROVED,
            BriefCopy("聚落开场与旋转", "大聚落开场和旋转时减少了重复绘制，切换地形也更省内存。"),
            BriefCopy("Moving around large settlements", "Nearby buildings now render together as you turn the view, and switching terrain uses less memory."),
        ),
        BriefItem(
            BriefKind.IMPROVED,
            BriefCopy("好友灯牌", "在普通或极简计时面板点开灯牌，就能查看好友分享的状态和今日专注时长。"),
            BriefCopy("Friend lanterns", "Tap a lantern on either timer panel to see the status and daily focus time your friends share."),
        ),
        BriefItem(
            BriefKind.IMPROVED,
            BriefCopy("夜景与建筑接缝", "夜色更暗，旋转视角时建筑和地标接缝处的白点更少。"),
            BriefCopy("Night scenes and seams", "Nights are darker, and fewer bright specks show between blocks as you rotate the view."),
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
    private var claimed = false
    private var shownReceipt: String? = null
    var issue by mutableStateOf<UpdateBrief?>(null)
        private set

    /** Called on the main thread once an actual workspace or first-use page exists. */
    fun start(existingWorkspace: Boolean) {
        if (started || BuildConfig.APPLICATION_ID != "com.blockcolc.app") return
        started = true
        worker.execute {
            // Optional editorial UI must never prevent opening the timer.
            val result = runCatching { prepare(existingWorkspace) }.getOrNull()
            if (result != null) main.post {
                shownReceipt = result.second
                issue = result.first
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

    /** Serialize two activities competing to present the same issue. */
    fun claim(): Boolean {
        if (claimed || issue == null) return false
        claimed = true
        return true
    }

    fun visible() {
        if (!claimed) return
        val receipt = shownReceipt ?: return
        shownReceipt = null
        // apply() updates memory now and schedules the write independently of
        // any update check or download queued on the update worker.
        preferences.edit().putString(KEY, receipt).apply()
    }

    fun closed() {
        visible()
        issue = null
    }

    private companion object {
        const val KEY = "installed-brief-v1"
    }
}
