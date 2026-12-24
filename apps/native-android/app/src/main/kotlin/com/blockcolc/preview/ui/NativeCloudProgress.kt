package com.blockcolc.preview.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.blockcolc.preview.CloudSyncProgress
import com.blockcolc.preview.SyncStage
import java.util.Locale

private fun byteLabel(value: Long) = when {
    value < 1024 -> "$value B"
    value < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KiB", value / 1024.0)
    else -> String.format(Locale.ROOT, "%.2f MiB", value / (1024.0 * 1024.0))
}

@Composable internal fun NativeCloudProgress(progress: CloudSyncProgress, onError: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val textColor = if (onError) colors.onError else colors.onSurfaceVariant
    val fill = if (onError) colors.onError else colors.primary
    val title = when (progress.stage) {
        SyncStage.CHECKING -> cloudText("检查云端状态", "Checking cloud status")
        SyncStage.PREPARING -> cloudText("整理本机存档", "Preparing local data")
        SyncStage.CHECKING_ASSETS -> cloudText("核对云端蓝图", "Checking cloud blueprints")
        SyncStage.UPLOADING_ASSETS -> cloudText("上传蓝图", "Uploading blueprints")
        SyncStage.UPLOADING -> cloudText("上传存档", "Uploading workspace")
        SyncStage.WAITING -> cloudText("等待云端响应", "Waiting for cloud response")
        SyncStage.DOWNLOADING -> cloudText("下载存档", "Downloading workspace")
        SyncStage.DECODING -> cloudText("解析云端存档", "Reading cloud data")
        SyncStage.VERIFYING -> cloudText("校验记录", "Verifying records")
        SyncStage.ASSEMBLING -> cloudText("还原任务与建筑", "Restoring tasks and buildings")
        SyncStage.READING_ASSETS -> cloudText("读取蓝图", "Loading blueprints")
        SyncStage.APPLYING -> cloudText("保存到本机", "Saving on this device")
        SyncStage.FINISHING -> cloudText("更新账户状态", "Updating account status")
    }
    val count = when {
        progress.total <= 0 -> null
        progress.stage == SyncStage.VERIFYING -> "${progress.completed} / ${progress.total}"
        else -> cloudText("第 ${progress.completed + 1} / ${progress.total} 份", "${progress.completed + 1} of ${progress.total}")
    }
    val bytes = progress.bytes?.let { n ->
        if (progress.size == null) cloudText("已接收 ${byteLabel(n)}", "Received ${byteLabel(n)}")
        else "${byteLabel(n)} / ${byteLabel(progress.size)}"
    }
    val track = if (onError) fill.copy(alpha = .28f) else colors.outlineVariant
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Keep stage title and numeric byte/count readout on a single stable header row to prevent vertical jitter.
        val label = listOfNotNull(count, bytes).joinToString(" · ")
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            if (label.isNotEmpty()) {
                NativeText(label, NativeTextRole.CAPTION, color = textColor, accent = true, maxLines = 1)
            }
        }
        val fraction = progress.fraction
        val bar = Modifier.testTag("cloud-sync-progress").semantics { contentDescription = title }
        if (fraction == null) UnknownCloudProgress(bar, fill, track)
        else FormalProgress((fraction * 10000).toInt(), max = 10000, modifier = bar, height = 8.dp, fill = fill, spacing = 3.dp, track = track)
    }
}

/** No synthetic percentage during a wait, a chunked read or a local transaction. */
@Composable private fun UnknownCloudProgress(modifier: Modifier, ink: Color, track: Color) {
    val reduced = LocalNativeUi.current.reduceMotion
    val motion = if (reduced) null else rememberInfiniteTransition(label = "sync").animateFloat(
        0f, 16f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "cloud scan")
    Canvas(modifier.fillMaxWidth().height(8.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        val spacing = 3.dp.toPx()
        val width = (size.width - 15 * spacing) / 16
        if (width <= 0f) return@Canvas
        val step = motion?.value?.toInt() ?: 0
        repeat(16) { i ->
            val lit = if (reduced) i % 4 == 1 else (i + 16 - step) % 16 < 3
            drawRect(if (lit) ink else track, Offset((width + spacing) * i, 0f), Size(width, size.height))
        }
    }
}
