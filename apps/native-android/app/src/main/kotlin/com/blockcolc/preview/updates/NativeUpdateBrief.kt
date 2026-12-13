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
    BriefBuild("3.3.0-beta.5", 152),
    listOf(
        BriefItem(
            BriefKind.EXPERIENCE_FIX,
            BriefCopy("聚落地面接缝", "转动视角时，地面、台阶和水边接缝处闪现的白点更少了。"),
            BriefCopy("Ground seams", "Fewer bright specks flash along the ground, steps and shoreline as you turn the view."),
        ),
        BriefItem(
            BriefKind.IMPROVED,
            BriefCopy("极简好友", "在极简好友页点按整行，可切换实时状态和今日专注时长。"),
            BriefCopy("Friends in Minimal mode", "Tap a friend’s row to switch between live status and today’s focus time."),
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
