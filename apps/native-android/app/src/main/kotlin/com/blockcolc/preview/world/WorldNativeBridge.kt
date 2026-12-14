package com.blockcolc.preview.world

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.blockcolc.presentation.BuildingMemoryFact
import com.blockcolc.presentation.SettlementHistory
import com.blockcolc.presentation.WorkspaceProjection
import com.blockcolc.preview.*
import com.blockcolc.preview.ui.*
import com.blockcolc.preview.updates.NativeUpdateController
import com.blockcolc.updates.UpdateView

/** A temporary display descriptor, not an archive. External hours have no task,
 * date, round or editable workspace record. Keep them out of statistics. */
internal val BuildingMemoryFact.isDisplayCredit: Boolean
    get() = projectId.isEmpty() && id.startsWith("duration-credit:")

internal fun WorkspaceProjection.withDisplayCredits(
    credits: List<DurationConstruction.Building>,
    title: (Int) -> String,
): WorkspaceProjection {
    if (credits.isEmpty()) return this
    val occupied = memories.buildings.mapTo(hashSetOf()) { it.id }
    val additions = credits.mapIndexedNotNull { index, item ->
        if (!occupied.add(item.id)) return@mapIndexedNotNull null
        BuildingMemoryFact(
            id = item.id, projectId = "", title = title(index + 1), cycleNumber = null,
            status = "monument", active = false, blueprint = item.blueprintId,
            progress = 10_000, condition = 10_000, durationMs = 0L, completed = 0,
            interrupted = 0, interruptedMs = 0L, unknownRounds = 0, unknownMs = 0L,
            lastFocusDate = null, nextTask = null, nextHabitRound = null,
            habitTarget = null, awaitingBuilding = false,
        )
    }
    return copy(memories = memories.copy(buildings = memories.buildings + additions))
}

@Stable
internal class WorldNativeSheets {
    var planning by mutableStateOf(false)
    var account by mutableStateOf(false)
    var directory by mutableStateOf(false)
        private set
    private var peer by mutableStateOf<String?>(null)
    val visible get() = planning || account || directory

    fun friends(id: String? = null) {
        account = false
        peer = id
        directory = true
    }

    @Composable fun Provide(
        s: WorkspaceUiState, runtime: PreviewRuntime,
        controller: NativeCloudController, view: CloudView,
        construction: DurationConstruction?, houses: FriendHouses?,
        content: @Composable () -> Unit,
    ) {
        val configuration = LocalConfiguration.current
        val layout = NativeWindowLayout.from(
            configuration.screenWidthDp.dp, configuration.screenHeightDp.dp, railVisible = false,
        )
        val reader = remember(runtime) {
            SettlementReader { history ->
                SettlementHistory.read(checkNotNull(runtime.committedWorld).document, runtime.focusNow(), history)
            }
        }
        val owner = view.account?.optString("id")
        val designs = remember(this, controller, owner) {
            DesignAccount(controller.community, owner) { account = true }
        }
        CompositionLocalProvider(
            LocalNativeWindowLayout provides layout, LocalVisitLibrary provides s.blueprints,
            LocalSettlementReader provides reader, LocalDesignAccount provides designs,
            LocalDurationConstruction provides construction, LocalFriendHouses provides houses,
            LocalFriendTarget provides peer, LocalOpenFriendCenter provides { friends() },
        ) {
            NativeCloudPanels(controller, view, account, directory, { account = false }, {
                directory = false
                peer = null
            })
            NativeVillagePlanner(planning, s, runtime, onClose = { planning = false })
            content()
        }
    }
}

@Composable internal fun WorldUpdateSurfaces(
    s: WorkspaceUiState, updates: NativeUpdateController, updateView: UpdateView,
    foreground: Boolean, idle: Boolean, brief: MutableState<Boolean>, showAbout: () -> Unit,
) {
    val canPresent = foreground && idle && !brief.value && s.ready && s.error == null &&
        !s.refreshRequired && !s.busy && !s.setupRequired && s.reportPool == null &&
        s.importSummary == null && s.backupImportIssue == null && s.backupOperation == null
    val automatic = s.ready && !s.preferencesReadFailed && s.preferences.autoCheckUpdates
    LaunchedEffect(automatic, canPresent, s.preferences.language) {
        updates.configure(automatic, canPresent, s.preferences.language)
    }
    LaunchedEffect(foreground) { updates.foreground(foreground) }
    LaunchedEffect(updateView.notice, canPresent) {
        if (canPresent && updates.claimNotice(updateView.notice)) showAbout()
    }
    val presentation = updates.brief.presentation
    presentation.issue?.let { issue ->
        val host = remember(presentation, issue) { Any() }
        DisposableEffect(presentation, host) { onDispose { presentation.release(host) } }
        NativeBriefSheet(issue, presentation.available && canPresent && !s.preferencesReadFailed, brief,
            claim = { presentation.claim(host) },
            onVisible = { presentation.visible(host) },
            onClosed = { presentation.visible(host); presentation.release(host) },
        )
    }
}
