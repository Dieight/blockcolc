package com.blockcolc.preview

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.blockcolc.preview.ui.LocalNativeUi
import com.blockcolc.preview.ui.NativeAction
import com.blockcolc.preview.ui.NativeSheet

private data class BackupSheetContent(val summary: String?, val issue: BackupImportIssue?)

@Composable internal fun NativeBackupConfirmation(
    s: WorkspaceUiState,
    onConfirmImport: (Boolean) -> Unit,
    onImport: () -> Unit,
) {
    val ui = LocalNativeUi.current
    fun tr(zh: String, en: String) = if (ui.language == "en") en else zh
    val model = if (s.importSummary == null && s.backupImportIssue == null) null else BackupSheetContent(s.importSummary, s.backupImportIssue)
    NativeSheet(model, { if (it.issue == null) ui.text("恢复备份") else tr("导入未完成", "Import not completed") }, { onConfirmImport(false) }, !s.busy) { state ->
        if (state.issue == null) {
            Text(checkNotNull(state.summary))
            NativeAction(ui.text("确认恢复"), { onConfirmImport(true) }, Modifier.fillMaxWidth(), pending = s.busy, danger = true)
        } else {
            val reason = when (state.issue) {
                BackupImportIssue.MEMORY -> tr("可用内存不足，请稍后重试。", "Not enough memory. Please try again.")
                BackupImportIssue.READ -> tr("无法读取文件，请重新选择。", "The file could not be read. Select it again.")
                BackupImportIssue.CHECKSUM -> tr("备份校验不一致，文件可能不完整。", "The backup checksum does not match; the file may be incomplete.")
                BackupImportIssue.VERSION -> tr("暂不支持这个备份版本。", "This backup version is not supported yet.")
                BackupImportIssue.LIMIT -> tr("备份超过 100 MiB 上限。", "The backup exceeds the 100 MiB limit.")
                BackupImportIssue.BUSY -> tr("上一项操作仍在完成，请稍后重试。", "Another operation is finishing. Please try again.")
                else -> tr("备份内容未通过校验。", "The backup contents did not pass validation.")
            }
            Text(reason, color = MaterialTheme.colorScheme.error)
            Text(tr("本次导入未替换当前记录。", "This import has not replaced your records."))
            if (state.summary != null) {
                NativeAction(tr("重试恢复", "Retry restore"), { onConfirmImport(true) }, Modifier.fillMaxWidth(), pending = s.busy, primary = false)
            }
            NativeAction(tr("重新选择文件", "Choose another file"), { onConfirmImport(false); onImport() }, Modifier.fillMaxWidth(), enabled = !s.busy, icon = "plus")
        }
    }
}
