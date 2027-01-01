package com.blockcolc.preview.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.CloudAction
import com.blockcolc.preview.CloudView
import com.blockcolc.preview.ConflictSessionSummary
import com.blockcolc.preview.NativeCloudController
import com.blockcolc.preview.OfflineFocusConflict
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val conflictTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val conflictHourFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun formatConflictInterval(startedAt: Long, endedAt: Long): String {
    val zone = ZoneId.systemDefault()
    val start = Instant.ofEpochMilli(startedAt).atZone(zone)
    val end = Instant.ofEpochMilli(endedAt).atZone(zone)
    return if (start.toLocalDate() == end.toLocalDate()) {
        "${start.format(conflictTimeFormatter)}–${end.format(conflictHourFormatter)}"
    } else {
        "${start.format(conflictTimeFormatter)}–${end.format(conflictTimeFormatter)}"
    }
}

private fun formatConflictMinutes(durationMs: Long, english: Boolean): String {
    val mins = (durationMs / 60_000L).coerceAtLeast(1L)
    return if (english) "$mins min" else "$mins 分钟"
}

/** Compact non-intrusive status strip on Timer for offline temporary focus,
 * queued offline stop, or unreachable shared-focus refresh. */
@Composable internal fun NativeSharedFocusStatusPill(
    view: CloudView,
    onRetry: () -> Unit,
    onOpenConflicts: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val english = LocalNativeUi.current.language == "en"
    fun tr(zh: String, en: String) = if (english) en else zh
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val (label, actionLabel, onAction, accent) = when {
        view.offlineRunning != null -> Quadruple(
            tr("本机待同步 · 离线临时专注", "Local pending sync · offline focus"),
            null,
            null,
            colors.primary,
        )
        view.sharedFocusOfflineStoppedPlanId != null -> Quadruple(
            tr("本机已停止提醒 · 待连网确认", "Local alerts paused · awaiting sync"),
            tr("重试", "Retry"),
            onRetry,
            colors.tertiary,
        )
        view.focusConflicts.isNotEmpty() -> Quadruple(
            tr("有 ${view.focusConflicts.size} 条离线专注重叠", "${view.focusConflicts.size} offline overlap(s)"),
            tr("处理", "Resolve"),
            onOpenConflicts,
            colors.error,
        )
        view.sharedFocusEnabled && view.sharedFocusError != null -> Quadruple(
            com.blockcolc.presentation.errors.AppErrorMapper.fromCloud(view.sharedFocusError).summary(LocalNativeUi.current.language),
            tr("重试", "Retry"),
            onRetry,
            colors.error,
        )
        else -> return
    }
    val bg = if (dark) colors.surfaceContainer.copy(alpha = 0.92f) else colors.surface.copy(alpha = 0.94f)
    Row(
        modifier
            .background(bg)
            .border(1.dp, accent.copy(alpha = 0.55f))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(6.dp).background(accent))
        Text(
            label,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (actionLabel != null && onAction != null) {
            val interaction = remember { MutableInteractionSource() }
            Text(
                actionLabel,
                modifier = Modifier
                    .clickable(role = Role.Button, interactionSource = interaction, indication = null, onClick = onAction)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelMedium,
                color = accent,
            )
        }
    }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

/** Light non-intrusive top banner shown when another device starts focusing
 * while this device is editing tasks or viewing another page. Preserves edits. */
@Composable internal fun NativeRemoteFocusBanner(
    taskTitle: String?,
    onJumpToTimer: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val english = LocalNativeUi.current.language == "en"
    val colors = MaterialTheme.colorScheme
    val title = if (!taskTitle.isNullOrBlank()) {
        (if (english) "Focusing on another device · " else "另一端正在专注 · ") + taskTitle
    } else {
        if (english) "Focusing on another device" else "另一端正在专注"
    }
    Row(
        modifier
            .fillMaxWidth()
            .widthIn(max = 420.dp)
            .background(colors.surface)
            .border(1.dp, colors.primary.copy(alpha = 0.65f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PixelGlyph("play", Modifier.size(16.dp), colors.primary)
        Text(
            title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FormalTextAction(if (english) "Open timer" else "进入计时", "compass", onJumpToTimer)
        NativeIconAction(if (english) "Dismiss" else "关闭", "close", onDismiss)
    }
}

/** Side-by-side offline overlap conflict resolution sheet. Keeps both raw
 * records untouched until confirmed, warns before recomputing goals/rewards,
 * and allows deferring for later. */
@Composable internal fun NativeFocusConflictSheet(
    open: Boolean,
    controller: NativeCloudController,
    view: CloudView,
    onDismiss: () -> Unit,
) {
    val english = LocalNativeUi.current.language == "en"
    fun tr(zh: String, en: String) = if (english) en else zh
    val conflict = view.focusConflicts.firstOrNull().takeIf { open }
    NativeSheet(
        conflict,
        { tr("离线专注重叠冲突", "Overlapping offline focus") },
        onDismiss,
        initiallyExpanded = true,
        contentSpacing = 12.dp,
    ) { item: OfflineFocusConflict ->
        Text(
            tr(
                "本机离线记录与云端已有记录存在时间重叠。选择仅作用于这组重叠记录，不会替换整个存档。",
                "This offline focus overlaps an accepted cloud session. Your choice applies only to these overlapping sessions without replacing the workspace."
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ConflictColumnCard(
                header = tr("本机离线记录", "This device (offline)"),
                summary = item.local,
                english = english,
                accent = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            ConflictColumnCard(
                header = tr("云端已确认记录", "Cloud record"),
                summary = item.remote.first(),
                extraCount = (item.remote.size - 1).coerceAtLeast(0),
                english = english,
                accent = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f),
            )
        }
        val impactText = when {
            !item.safeToReplace -> tr(
                "云端记录关联已封存纪念建筑、第三方记录或跨轮汇报，暂不支持自动覆盖；你可以保留云端或稍后再处理。",
                "The cloud record is tied to a sealed monument, external focus, or multi-session report and cannot be safely replaced automatically. Keep cloud or defer."
            )
            item.affectsReport || item.affectsGoalOrReward -> tr(
                "若保留本机记录，服务端会先建立云端回滚点，再按所选记录重算受影响日期的目标与奖励。",
                "Keeping this device's record captures a cloud rollback point first, then recomputes affected reports, daily goals, and rewards."
            )
            else -> tr(
                "确认前双方原始记录均不会双计。",
                "Neither record is double-counted before you confirm."
            )
        }
        Text(impactText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val working = view.working(CloudAction.RECONCILE_OFFLINE)
        NativeAction(
            tr("保留云端记录", "Keep cloud record"),
            { controller.resolveOfflineConflict(item.localId, "keep_remote") },
            Modifier.fillMaxWidth(),
            enabled = !view.busy,
            pending = working,
        )
        if (item.safeToReplace) {
            NativeAction(
                tr("保留本机记录（自动建回滚点）", "Keep local record (save rollback)"),
                { controller.resolveOfflineConflict(item.localId, "keep_local") },
                Modifier.fillMaxWidth(),
                primary = false,
                enabled = !view.busy,
                pending = working,
            )
        }
        NativeAction(
            tr("稍后处理", "Decide later"),
            onDismiss,
            Modifier.fillMaxWidth(),
            primary = false,
            enabled = !working,
        )
    }
}

@Composable private fun ConflictColumnCard(
    header: String,
    summary: ConflictSessionSummary,
    english: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    extraCount: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .background(colors.surfaceVariant.copy(alpha = 0.45f))
            .border(1.dp, accent.copy(alpha = 0.45f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(header, style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1)
        summary.deviceName?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            summary.taskTitle ?: summary.projectTitle ?: if (english) "Focus session" else "专注记录",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            formatConflictInterval(summary.startedAt, summary.endedAt),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            formatConflictMinutes(summary.actualDurationMs, english),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurface,
            maxLines = 1,
        )
        if (extraCount > 0) {
            Text(
                if (english) "+$extraCount more overlapped" else "另含 $extraCount 条重叠记录",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
