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
    BriefBuild("3.3.0-beta.3", 150),
    listOf(
        BriefItem(
            BriefKind.IMPROVED,
            BriefCopy("聚落开场", "进入聚落时，镜头从全景向目标推近，减少远近视角之间的跳动。"),
            BriefCopy("Opening view", "The camera moves in from a wide view of your settlement with fewer jumps in perspective."),
        ),
        BriefItem(
            BriefKind.IMPROVED,
            BriefCopy("读屏浏览建筑", "用读屏时，可在操作菜单中翻页选择大型聚落的建筑。"),
            BriefCopy("Browse buildings by page", "Use the screen reader’s actions menu to page through buildings in a large settlement and select one."),
        ),
        BriefItem(
            BriefKind.IMPROVED,
            BriefCopy("好友页与聚落小屋", "计时页的灯牌显示谁在专注，点好友小屋打开卡片，查看对方分享的聚落缩略图。"),
            BriefCopy("Friends and their houses", "The sign shows who’s focusing, and tapping a house opens a friend’s card with any settlement thumbnail they’ve shared."),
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
