package com.blockcolc.preview

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.AtomicFile
import com.blockcolc.domain.DomainTime
import com.blockcolc.domain.StateInputException
import com.blockcolc.focus.CommittedStateUnavailable
import com.blockcolc.focus.FocusCoordinator
import com.blockcolc.presentation.errors.AppError
import com.blockcolc.presentation.errors.AppErrorCode
import com.blockcolc.presentation.errors.AppErrorMapper
import com.blockcolc.storage.BackupRejected
import com.blockcolc.storage.NativeStateStore
import com.blockcolc.storage.ParsedBackup
import com.blockcolc.storage.StoredState
import com.blockcolc.storage.android.AndroidStateDatabase
import java.io.File
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/** Actor-confined manual export, backup staging/import confirmation, and root listing. */
internal class PreviewBackupCoordinator(
    private val context: Context,
    private val actor: Executor,
    private val prefs: SharedPreferences,
    private val uiPending: AtomicBoolean,
    private val nextId: () -> String,
    private val currentLatest: () -> PreviewSnapshot,
    private val openCoordinator: (prepareAssets: Boolean) -> FocusCoordinator,
    private val currentStore: () -> NativeStateStore?,
    private val swapDatabase: (AndroidStateDatabase, NativeStateStore, FocusCoordinator) -> AndroidStateDatabase?,
    private val markInitialized: () -> Unit,
    private val backupPreferenceWire: () -> String?,
    private val applyRestoredPreferences: (NativeStateStore) -> Unit,
    private val finishSetup: () -> Unit,
    private val addReceipt: (id: String?, saved: Boolean, reason: String?) -> List<UiReceipt>,
    private val publish: (PreviewSnapshot) -> Unit,
    private val adopt: (StoredState) -> Unit,
) {
    private data class PendingBackup(val backup: ParsedBackup, val original: NativeBackupImportFile, val summary: String)

    private var pendingImport: PendingBackup? = null
    private var importIssue: BackupImportIssue? = null
    private val stagingDirectory = File(context.filesDir, "import-pending")

    init {
        // Runs ahead of capture/confirmation on the same actor, once per
        // process. Never sweep retained originals or a current preview.
        actor.execute {
            try {
                NativeBackupImportFile.discardAbandoned(stagingDirectory)
            } catch (error: Exception) {
                android.util.Log.w("BlockcolcStorage", "Import staging cleanup deferred", error)
            }
        }
    }

    val hasPendingImport: Boolean get() = pendingImport != null
    val summary: String? get() = pendingImport?.summary
    val issue: BackupImportIssue? get() = importIssue

    fun discardPending() {
        val prior = pendingImport
        pendingImport = null
        importIssue = null
        discardImportFile(prior?.original)
    }

    private fun rejectedImport(error: Throwable) {
        val causes = generateSequence(error) { it.cause }.take(8).toList()
        importIssue = when {
            AppErrorMapper.isOutOfMemory(error) -> BackupImportIssue.MEMORY
            AppErrorMapper.isDiskFull(error) -> BackupImportIssue.DISK_FULL
            causes.any { it is SecurityException || it is IOException } -> BackupImportIssue.READ
            causes.any {
                (it is StateInputException && it.code == "LIMIT_EXCEEDED") ||
                    it.message?.contains("100 MiB", ignoreCase = true) == true ||
                    it.message?.contains("expanded", ignoreCase = true) == true
            } -> BackupImportIssue.LIMIT
            causes.any { it is BackupRejected && it.message?.contains("checksum", ignoreCase = true) == true } -> BackupImportIssue.CHECKSUM
            causes.any { it is BackupRejected && it.message?.contains("format", ignoreCase = true) == true } -> BackupImportIssue.FORMAT
            causes.any { it is BackupRejected && it.message?.contains("version", ignoreCase = true) == true } -> BackupImportIssue.VERSION
            else -> BackupImportIssue.INVALID
        }
        if (BuildConfig.NATIVE_DIAGNOSTICS) {
            android.util.Log.w("BlockcolcBackup", "Import rejected: ${importIssue?.name}, ${error.javaClass.simpleName}")
        }
    }

    private fun discardImportFile(file: NativeBackupImportFile?) {
        try {
            file?.discard()
        } catch (error: Exception) {
            android.util.Log.w("BlockcolcStorage", "Import staging cleanup deferred", error)
        }
    }

    fun refreshBackups(uiRequest: String) {
        val expected = currentLatest().roomContext
        actor.execute {
            if (expected == null || currentLatest().roomContext != expected) {
                publish(currentLatest().copy(receipts = addReceipt(uiRequest, false, "STALE_CONTEXT")))
                return@execute
            }
            try {
                openCoordinator(false)
                val roots = P2OperationCost.section("backup-roots") { checkNotNull(currentStore()).backupRoots() }
                publish(currentLatest().copy(roots = roots, backupListingReady = true, receipts = addReceipt(uiRequest, true, null)))
            } catch (error: Exception) {
                publish(currentLatest().copy(backupListingReady = false, receipts = addReceipt(uiRequest, false, "BACKUP_UNAVAILABLE")))
                android.util.Log.w("BlockcolcP3", "Backup listing unavailable; current facts remain available", error)
            } catch (_: OutOfMemoryError) {
                publish(currentLatest().copy(backupListingReady = false, receipts = addReceipt(uiRequest, false, "OUT_OF_MEMORY")))
            }
        }
    }

    fun export(uri: Uri) {
        if (!uiPending.compareAndSet(false, true)) return
        actor.execute {
            publish(currentLatest().copy(busy = true, message = null, backupOperation = BackupOperation.EXPORT))
            val language = currentLatest().preferences.language
            try {
                openCoordinator(true)
                val text = checkNotNull(currentStore()).exportBackup(DomainTime.format(System.currentTimeMillis()))
                context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter(Charsets.UTF_8).use {
                    it.write(text)
                    it.flush()
                }
                publish(
                    currentLatest().copy(
                        busy = false,
                        backupOperation = null,
                        message = if (language == "en") "Backup exported." else "备份已导出。",
                    ),
                )
            } catch (error: Exception) {
                android.util.Log.w("BlockcolcBackup", "Backup export failed", error)
                val appError = AppErrorMapper.fromThrowable(error, AppErrorCode.BACKUP_EXPORT_FAILED)
                publish(currentLatest().copy(busy = false, backupOperation = null, message = appError.message(language)))
            } catch (_: OutOfMemoryError) {
                publish(
                    currentLatest().copy(
                        busy = false,
                        backupOperation = null,
                        message = AppError(AppErrorCode.STORAGE_OOM).message(language),
                    ),
                )
            } finally {
                uiPending.set(false)
            }
        }
    }

    fun import(uri: Uri) {
        if (!uiPending.compareAndSet(false, true)) {
            actor.execute {
                if (pendingImport == null) {
                    importIssue = BackupImportIssue.BUSY
                    publish(currentLatest())
                }
            }
            return
        }
        actor.execute {
            publish(currentLatest().copy(busy = true, message = null, backupOperation = BackupOperation.READ_IMPORT))
            var capture: NativeBackupImportFile? = null
            try {
                discardPending()
                val staged = context.contentResolver.openInputStream(uri)!!.use {
                    NativeBackupImportFile.capture(stagingDirectory, it)
                }
                capture = staged
                val backup = staged.read()
                val data = backup.domain.projectionJson()
                val tasks = data.getJSONArray("projects").length()
                val history = data.getJSONArray("focusHistory").length()
                val summaryText = if (currentLatest().preferences.language == "en") {
                    "$tasks tasks · $history focus records. A rollback is kept before replacement. An old plan will not resume automatically."
                } else {
                    "$tasks 个任务 · $history 条专注记录。替换前保留回滚，旧计划不会自动续轮。"
                }
                pendingImport = PendingBackup(backup, staged, summaryText)
                capture = null
                publish(currentLatest().copy(busy = false, backupOperation = null))
            } catch (error: Exception) {
                discardPending()
                rejectedImport(error)
                publish(currentLatest().copy(busy = false, backupOperation = null, message = null))
            } catch (error: OutOfMemoryError) {
                discardPending()
                rejectedImport(error)
                publish(currentLatest().copy(busy = false, backupOperation = null, message = null))
            } finally {
                discardImportFile(capture)
                uiPending.set(false)
            }
        }
    }

    fun confirmImport(confirm: Boolean) {
        if (!confirm) {
            actor.execute {
                discardPending()
                publish(currentLatest().copy(importSummary = null, backupOperation = null))
            }
            return
        }
        if (!uiPending.compareAndSet(false, true)) return
        actor.execute {
            var ownsPending = true
            fun releaseUi() {
                if (ownsPending) {
                    uiPending.set(false)
                    ownsPending = false
                }
            }
            importIssue = null
            publish(currentLatest().copy(busy = true, message = null, backupOperation = BackupOperation.RESTORE_IMPORT))
            var committed = false
            fun handleImportFailure(error: Throwable, fallbackMessage: String) {
                if (error is CommittedStateUnavailable) committed = true
                if (committed) {
                    discardPending()
                    markInitialized()
                    finishSetup()
                } else rejectedImport(error)
                releaseUi()
                val cur = currentLatest()
                publish(
                    cur.copy(
                        ready = if (committed) true else cur.ready,
                        busy = uiPending.get(),
                        backupOperation = null,
                        importSummary = if (committed) null else cur.importSummary,
                        refreshRequired = committed,
                        message = if (committed) null else fallbackMessage,
                    ),
                )
            }
            try {
                val candidate = pendingImport ?: error("导入预览已失效")
                val backup = candidate.backup
                val captured = candidate.original
                val original = File(context.filesDir, "import-originals").apply { check(isDirectory || mkdirs()) }
                val file = File(original, "${captured.sha256}.json")
                if (!file.exists()) {
                    val atomic = AtomicFile(file)
                    val stream = atomic.startWrite()
                    try {
                        captured.copyTo(stream)
                        stream.fd.sync()
                        atomic.finishWrite(stream)
                    } catch (error: Throwable) {
                        atomic.failWrite(stream)
                        throw error
                    }
                }
                check(captured.matches(file)) { "导入原件留存失败，当前记录未替换" }
                val adopted: StoredState
                if (currentLatest().error != null) {
                    // A corrupt DB is never seeded over. Build and validate a new
                    // named database, then atomically switch the private pointer.
                    val name = "p2-recovered-${nextId()}.db"
                    val fresh = AndroidStateDatabase(context, name)
                    try {
                        val nextStore = NativeStateStore(P2MeasuredDatabase(fresh))
                        nextStore.bindBackupPreferences(backupPreferenceWire)
                        nextStore.initialize(backup.domain, restoredPreferences = backup.preferences)
                        val verified = nextStore.load()!!
                        check(verified.domain == backup.domain)
                        check(prefs.edit().putString("database", name).commit()) { "数据库切换未保存" }
                        committed = true
                        val prior = swapDatabase(fresh, nextStore, FocusCoordinator(nextStore, name))
                        markInitialized()
                        adopted = verified
                        try {
                            prior?.close()
                        } catch (error: Exception) {
                            android.util.Log.w("BlockcolcP3", "Recovery committed; previous connection did not close cleanly", error)
                        }
                    } catch (e: Throwable) {
                        if (!committed) {
                            runCatching { fresh.close() }
                            runCatching { context.deleteDatabase(name) }
                        }
                        throw e
                    }
                } else {
                    val c = openCoordinator(true)
                    adopted = c.importBackup(nextId(), backup, System.currentTimeMillis()).state
                    committed = true
                    markInitialized()
                }
                applyRestoredPreferences(checkNotNull(currentStore()))
                discardPending()
                finishSetup()
                publish(currentLatest().copy(ready = false, importSummary = null, busy = true))
                releaseUi()
                adopt(adopted)
            } catch (error: Exception) {
                android.util.Log.w("BlockcolcBackup", "Backup confirm import failed", error)
                val lang = currentLatest().preferences.language
                handleImportFailure(error, AppErrorMapper.fromThrowable(error, AppErrorCode.BACKUP_RESTORE_FAILED).message(lang))
            } catch (error: OutOfMemoryError) {
                val lang = currentLatest().preferences.language
                handleImportFailure(error, AppError(AppErrorCode.STORAGE_OOM).message(lang))
            } finally {
                releaseUi()
            }
        }
    }
}
