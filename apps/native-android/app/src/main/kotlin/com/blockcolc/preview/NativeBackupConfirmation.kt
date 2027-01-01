package com.blockcolc.preview

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.blockcolc.presentation.errors.AppError
import com.blockcolc.presentation.errors.AppErrorCode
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
            val errorCode = when (state.issue) {
                BackupImportIssue.MEMORY -> AppErrorCode.STORAGE_OOM
                BackupImportIssue.DISK_FULL -> AppErrorCode.STORAGE_DISK_FULL
                BackupImportIssue.READ -> AppErrorCode.BACKUP_READ_FAILED
                BackupImportIssue.CHECKSUM -> AppErrorCode.BACKUP_CHECKSUM_MISMATCH
                BackupImportIssue.FORMAT -> AppErrorCode.BACKUP_NOT_BLOCKCOLC
                BackupImportIssue.VERSION -> AppErrorCode.BACKUP_VERSION_UNSUPPORTED
                BackupImportIssue.LIMIT -> AppErrorCode.BACKUP_SIZE_LIMIT
                BackupImportIssue.BUSY -> AppErrorCode.STORAGE_BUSY
                BackupImportIssue.INVALID -> AppErrorCode.BACKUP_INVALID_DATA
            }
            Text(AppError(errorCode).message(ui.language), color = MaterialTheme.colorScheme.error)
            Text(tr("本次导入未替换当前记录。", "This import has not replaced your records."))
            if (state.summary != null) {
                NativeAction(tr("重试恢复", "Retry restore"), { onConfirmImport(true) }, Modifier.fillMaxWidth(), pending = s.busy, primary = false)
            }
            NativeAction(tr("重新选择文件", "Choose another file"), { onConfirmImport(false); onImport() }, Modifier.fillMaxWidth(), enabled = !s.busy, icon = "plus")
        }
    }
}
