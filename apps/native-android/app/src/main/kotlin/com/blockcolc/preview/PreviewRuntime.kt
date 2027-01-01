package com.blockcolc.preview

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import com.blockcolc.domain.*
import com.blockcolc.focus.*
import com.blockcolc.presentation.*
import com.blockcolc.preview.blueprints.NativeBlueprintLibrary
import com.blockcolc.preview.resources.NativeResourceController
import com.blockcolc.preview.widget.BlockcolcWidgets
import com.blockcolc.preview.world.WorldRequestIdentity
import com.blockcolc.storage.*
import com.blockcolc.storage.android.AndroidDomainReadCache
import com.blockcolc.storage.android.AndroidStateDatabase
import com.blockcolc.world.generation.BuiltinBlueprintCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.Collections
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** One process-wide writer, including receiver/service entry. No renderer or main-thread storage. */
class PreviewRuntime private constructor(private val context: Context) : WorkspaceActions, AchievementReceiptActions {
    private val deviceCloudGate = CloudExecutionGate(context)
    internal var cloudGate = deviceCloudGate
        private set
    @Volatile private var cloudTesting = false
    val platform = FocusPlatform(context, ::focusNow)
    private val actor = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "blockcolc-p2-actor") }.apply { removeOnCancelPolicy = true }
    private val domainReadCache by lazy {
        val cache = AndroidDomainReadCache(context.applicationContext)
        if (BuildConfig.NATIVE_DIAGNOSTICS || BuildConfig.BUILD_TYPE == "benchmark") object : DomainReadCache by cache {
            override fun read(contentDigest: String, domainSha: String, parts: () -> List<String>) =
                cache.read(contentDigest, domainSha, parts).also { domain ->
                    NativeStartupTrace.point(if (domain == null) "domain-checkpoint-miss" else "domain-checkpoint-hit")
                }
            override fun readBlueprints(assetDigest: String) =
                cache.readBlueprints(assetDigest).also { proofs ->
                    NativeStartupTrace.point(if (proofs == null) "blueprint-checkpoint-miss" else "blueprint-checkpoint-hit")
                }
        } else cache
    }
    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("p2-storage", Context.MODE_PRIVATE)
    @Volatile private var uiPrefs = context.getSharedPreferences("native-ui", Context.MODE_PRIVATE)
    internal fun focusEntryPreferences() = uiPrefs
    private var clientPreferences = PreferencesController(AndroidPreferencesStorage(context))
    private var setupFinishedInProcess = false
    private val pendingPreferences = AtomicInteger()
    private var uiResources: UiResources? = null
    private var blueprintNames: Map<String, String>? = null
    private var blueprintCatalog: BuiltinBlueprintCatalog? = null
    private var blueprintLibrary: Pair<String, NativeBlueprintLibrary>? = null
    private var rewardsPreparedFor: Pair<String, Long>? = null
    private val receipts = ArrayDeque<UiReceipt>()
    private var db: AndroidStateDatabase? = null
    private var store: NativeStateStore? = null
    private var coordinator: FocusCoordinator? = null
    private var dailyFuture: ScheduledFuture<*>? = null
    private var firstBackupEligibleAt = 0L
    private val dailyBackups = DailyBackupCoordinator(
        System::currentTimeMillis,
        SystemClock::elapsedRealtime,
        { date, at ->
            val storage = checkNotNull(store)
            val capture = storage.captureDaily(StateToken(latest.revision, latest.generation), DomainTime.format(at), targetDate = date)
            check(!capture.overBudget) { "DAILY_BACKUP_LIMIT" }
            if (capture.changed && latest.backupListingReady) publish(latest.copy(roots = storage.backupRoots(), backupListingReady = true))
        },
        { failed -> publish(latest.copy(dailyBackupFailed = failed)) },
    )
    private val listeners = CopyOnWriteArraySet<(PreviewSnapshot) -> Unit>()
    private val worldListeners = CopyOnWriteArraySet<(CommittedWorldInput) -> Unit>()
    private val celebrationState = mutableStateOf(NativeCelebrations())
    var celebrations: NativeCelebrations
        get() = celebrationState.value
        private set(value) { celebrationState.value = value }
    private val navigation = SystemNavigation(SystemClock::elapsedRealtime)
    @Volatile private var backgroundFocusReason: String? = null
    private var achievementReceipts = AchievementReceipts(AndroidAchievementReceiptStorage(context))
    private var achievementAttention = AchievementAttention(AndroidAchievementReceiptStorage.attention(context.filesDir))
    private val observingBirthday = AtomicBoolean(false)
    @Volatile var currentRealWeatherKind: (() -> String?)? = null
    @Volatile var committedWorld: CommittedWorldInput? = null
        private set
    @Volatile var latest = PreviewSnapshot()
        private set
    private var initialized = false
    private val uiPending = AtomicBoolean(false)
    @Volatile private var recordingTest = false
    private val backupResourceChoices by lazy { CloudResourceChoices(context) }

    private val workspaceProjector = PreviewWorkspaceProjector(
        actor = actor,
        isRecordingTest = { recordingTest },
        currentLatest = { latest },
        currentWorld = { committedWorld },
        currentCatalog = { blueprintCatalog },
        currentAttention = { achievementAttention },
        publish = ::publish,
    )
    private val platformProjector = PreviewPlatformProjector(
        context = context,
        actor = actor,
        platform = platform,
        focusNow = ::focusNow,
        isRecordingTest = { recordingTest },
        isCloudTesting = { cloudTesting },
        currentCloudGate = { cloudGate },
        currentPreferences = { clientPreferences },
        currentLatest = { latest },
        publish = ::publish,
        onDeadlineTick = { ticketJson -> receive(ticketJson) {} },
    )
    private val backups = PreviewBackupCoordinator(
        context = context,
        actor = actor,
        prefs = prefs,
        uiPending = uiPending,
        nextId = ::id,
        currentLatest = { latest },
        openCoordinator = { prepareAssets -> open(prepareAssets = prepareAssets) },
        currentStore = { store },
        swapDatabase = { fresh, nextStore, nextCoordinator ->
            val prior = db
            db = fresh
            store = nextStore
            coordinator = nextCoordinator
            prior
        },
        markInitialized = { initialized = true },
        backupPreferenceWire = ::backupPreferenceWire,
        applyRestoredPreferences = ::applyRestoredPreferences,
        finishSetup = ::finishSetup,
        addReceipt = ::receipt,
        publish = ::publish,
        adopt = { state -> adopt(state) },
    )
    private val cloudBridge = PreviewCloudBridge(
        context = context,
        runtime = this,
        actor = actor,
        nextId = ::id,
        isRecordingTest = { recordingTest },
        isCloudTesting = { cloudTesting },
        currentCloudGate = { cloudGate },
        databaseName = ::databaseName,
        openCoordinator = { open(prepareAssets = false) },
        currentStore = { store },
        currentPreferences = { clientPreferences },
        applyRestoredPreferences = ::applyRestoredPreferences,
        currentLatest = { latest },
        finishSetup = ::finishSetup,
        publish = ::publish,
        adoptQuiet = { state -> adopt(state, notifyCloud = false) },
    )
    private val testHarness = PreviewTestHarness(
        context = context,
        actor = actor,
        prefs = prefs,
        deviceCloudGate = deviceCloudGate,
        nextId = ::id,
        getRecordingTest = { recordingTest },
        setRecordingTest = { recordingTest = it },
        setCloudTesting = { cloudTesting = it },
        setCloudGate = { cloudGate = it },
        getClientPreferences = { clientPreferences },
        setClientPreferences = { clientPreferences = it },
        getPresentation = {
            PreviewTestHarness.PresentationContext(celebrations, achievementReceipts, achievementAttention, uiPrefs, setupFinishedInProcess)
        },
        setPresentation = { ctx ->
            celebrations = ctx.celebrations
            achievementReceipts = ctx.receipts
            achievementAttention = ctx.attention
            uiPrefs = ctx.firstUse
            setupFinishedInProcess = ctx.setupFinished
        },
        getUiPrefs = { uiPrefs },
        setSetupFinished = { setupFinishedInProcess = it },
        openCoordinator = ::open,
        markInitialized = { initialized = true },
        committedEvents = ::committedEvents,
        adopt = { state, events, observe -> adopt(state, events = events, observePresentation = observe) },
        currentLatest = { latest },
        publish = ::publish,
        hasPendingImport = { backups.hasPendingImport },
        discardPendingImport = backups::discardPending,
        resetBeforeSwitch = {
            navigation.cancel()
            workspaceProjector.cancelPending()
            recordingTest = false
            platformProjector.cancelDeadline()
            dailyFuture?.cancel(false)
            platform.update(null, PreviewSnapshot())
            db?.close()
            db = null
            store = null
            coordinator = null
            initialized = false
        },
    )

    private fun scheduleDaily() {
        dailyFuture?.cancel(false)
        dailyFuture = null
        if (recordingTest || !latest.ready || latest.refreshRequired || latest.error != null) return
        val afterPendingAction = if (uiPending.get()) SystemClock.elapsedRealtime() + 100 else 0L
        dailyBackups.check(maxOf(firstBackupEligibleAt, afterPendingAction))?.let { delay ->
            dailyFuture = actor.schedule({ scheduleDaily() }, delay, TimeUnit.MILLISECONDS)
        }
    }

    internal fun cloudIoAllowed(isolated: Boolean) =
        if (isolated) BuildConfig.NATIVE_DIAGNOSTICS && recordingTest && cloudTesting else !recordingTest

    private fun id() = UUID.randomUUID().toString()

    internal fun focusNow(): Long = if (recordingTest) System.currentTimeMillis()
    else NativeCloudController.peek()?.focusNow() ?: System.currentTimeMillis()

    fun subscribe(listener: (PreviewSnapshot) -> Unit): () -> Unit {
        listeners.add(listener)
        listener(latest)
        return { listeners.remove(listener) }
    }

    fun subscribeWorld(listener: (CommittedWorldInput) -> Unit): () -> Unit {
        check(Looper.myLooper() == Looper.getMainLooper())
        worldListeners.add(listener)
        committedWorld?.let(listener)
        return { worldListeners.remove(listener) }
    }

    fun start() = enqueue("startup", prepareRewardsBefore = false) { c ->
        val now = focusNow()
        val ticket = if (latest.ready && !latest.refreshRequired) latest.ticket else c.deadline(c.load())
        prepareDueRewards(c, ticket, now)
        c.observeLifecycle(true, "app-switch", now) { "resume:${id()}" }
    }

    private fun committedEvents(result: Operation) {
        if (!result.replayed) {
            result.reachedDeadline?.takeIf { !recordingTest && cloudGate.ownsAlerts() }?.let(platform::phaseEnded)
            cloudBridge.observeFocus(result.state)
            if (cloudGate.isOfflineTemporary() && result.state.domain.activeFocusSession() == null && result.state.recovery.plan?.phase != PlanPhase.FOCUS) {
                val history = result.state.domain.focusControlJson().optJSONArray("focusHistory")
                val last = if (history != null && history.length() > 0) history.getJSONObject(history.length() - 1) else null
                if (last != null) {
                    val status = last.optString("status", "completed")
                    val endIso = last.optString("completedAt").ifEmpty { last.optString("interruptedAt") }
                    val endedAt = runCatching { DomainTime.millis(endIso) }.getOrElse { focusNow() }
                    NativeCloudController.peek()?.finishOfflineTemporary(
                        status = status,
                        endedAt = endedAt,
                        interruptionCategory = last.optString("interruptionCategory").takeIf { !last.isNull("interruptionCategory") && it.isNotEmpty() },
                        interruptionNote = last.optString("interruptionNote").takeIf { !last.isNull("interruptionNote") && it.isNotEmpty() },
                    )
                }
            }
        }
        val target = celebrations
        if (!result.replayed && result.events.isNotEmpty()) {
            val completions = ProjectCompletion.all(result.state.domain, result.events)
            val completionEvents = result.events.filter { raw ->
                val ev = runCatching { JSONObject(raw) }.getOrNull()
                ev != null && (
                    ev.optString("type") == "ProjectSealedAsMonument" ||
                        (ev.optString("type") == "HabitBuildingCompleted" && ev.optString("buildingId").isNotBlank())
                    )
            }
            main.post {
                target.accept(result.events, false, completions.firstOrNull())
                for (i in 1 until completions.size) {
                    val single = completionEvents.getOrNull(i) ?: continue
                    target.accept(listOf(single), false, completions[i])
                }
            }
            val focused = result.events.any { raw ->
                val type = runCatching { JSONObject(raw).optString("type") }.getOrNull()
                type == "FocusCompleted" || type == "FocusCompletedEarly"
            }
            if (focused) {
                when (currentRealWeatherKind?.invoke()) {
                    "rain" -> recordDiscovery("weather-rain-focus")
                    "snow" -> recordDiscovery("weather-snow-focus")
                }
            }
        }
    }

    override fun recordDiscovery(flag: String) {
        if (flag !in com.blockcolc.domain.DomainEngine.discoveryFlags) return
        if (latest.workspace?.discoveryFlags?.contains(flag) == true) return
        actor.execute {
            runCatching {
                val c = open(prepareAssets = false)
                val before = c.load()
                val existing = before.domain.projectionJson().optJSONArray("discoveryFlags")
                if (existing != null && (0 until existing.length()).any { existing.optString(it) == flag }) return@runCatching
                val result = WorkspaceCommands.commit(c, "discovery:$flag:${id()}", WorkspaceMutation.RecordDiscovery(flag), focusNow())
                if (!result.replayed && result.state.domain != before.domain) {
                    committedEvents(result)
                    adopt(result.state, events = result.events + result.signals)
                    testHarness.record(result)
                }
            }.onFailure { error ->
                android.util.Log.w("BlockcolcP3", "Discovery flag $flag deferred", error)
            }
        }
    }

    /** Called on visible startup, resume, settings change and at a bounded
     * interval. Ineligible checks do not write or create a command receipt. */
    fun observeBirthday() {
        val display = latest
        val known = committedWorld?.takeIf {
            it.identity.revision == display.revision && it.identity.replacementGeneration == display.generation
        }?.document
        val workspace = display.workspace
        if (known != null && workspace != null) {
            val now = System.currentTimeMillis()
            val today = DomainTime.localDate(DomainTime.format(now), workspace.settings.timeZone)
            if (today == workspace.today && !BirthdayObservation.due(known, now)) return
        }
        if (!observingBirthday.compareAndSet(false, true)) return
        actor.execute {
            var committed = false
            try {
                val c = open(prepareAssets = false)
                val before = c.load()
                val now = System.currentTimeMillis()
                if (BirthdayObservation.due(before.domain, now)) {
                    prepareDueRewards(c, c.deadline(before), now)
                    val result = WorkspaceCommands.commit(c, id(), WorkspaceMutation.ObserveBirthday, now)
                    committed = true
                    committedEvents(result)
                    adopt(result.state, events = result.events + result.signals)
                    testHarness.record(result)
                } else {
                    val date = DomainTime.localDate(DomainTime.format(now), before.domain.focusControlJson().getJSONObject("calendar").getString("timeZone"))
                    if (latest.workspace?.today != date || latest.revision != before.token.revision || latest.generation != before.token.replacementGeneration) {
                        adopt(before)
                    }
                }
            } catch (error: Exception) {
                if (committed || error is CommittedStateUnavailable) publish(latest.copy(refreshRequired = true, message = null))
                android.util.Log.w("BlockcolcP3", "Birthday observation needs a later visible check or display recovery", error)
            } finally {
                observingBirthday.set(false)
            }
        }
    }

    override fun readAchievementReceipts(done: (Set<String>?, Boolean) -> Unit) {
        actor.execute {
            val result = runCatching { achievementReceipts.read() }
            main.post { done(result.getOrNull(), result.isFailure) }
        }
    }

    override fun acknowledgeAchievements(ids: List<String>, done: (Set<String>?, Boolean) -> Unit) {
        val frozen = ids.toList()
        actor.execute {
            val result = runCatching { achievementReceipts.acknowledge(frozen) }
            main.post { done(result.getOrNull(), result.isFailure) }
        }
    }

    private fun open(prepareAssets: Boolean = true, forceDailyPool: Boolean = false): FocusCoordinator {
        val assets = if (uiResources == null) FutureTask {
            val ui = NativeStartupTrace.measure("ui-resources", benchmark = true) { UiResources.load() }
            val catalog = NativeStartupTrace.measure("blueprint-catalog", benchmark = true) { BuiltinBlueprintCatalog.load() }
            ui to catalog
        }.also { task -> Thread(task, "blockcolc-startup-assets").apply { isDaemon = true; start() } } else null
        val preferences = clientPreferences.load()
        if (!latest.ready && latest.uiResources == null) {
            publish(latest.copy(uiResources = uiResources ?: UiResources.storageLoading, preferences = preferences.value, preferencesReadFailed = preferences.readFailed))
        }
        val opened = try {
            coordinator ?: openDatabase()
        } finally {
            if (assets != null) {
                val (ui, catalog) = assets.get()
                blueprintNames = Collections.unmodifiableMap(catalog.entries.associate { it.id to it.displayName })
                blueprintCatalog = catalog
                uiResources = ui
            }
        }
        return if (prepareAssets) prepareRewards(opened, forceDailyPool) else opened
    }

    private fun databaseName(): String = checkNotNull(prefs.getString("database", "p2-state.db")).also {
        require(it.matches(Regex("p2-[a-zA-Z0-9-]+\\.db")))
    }

    private fun openDatabase(): FocusCoordinator {
        val name = databaseName()
        db?.close()
        val database = AndroidStateDatabase(context, name)
        db = database
        recordingTest = BuildConfig.NATIVE_DIAGNOSTICS && prefs.getString("beforeTest", null) != null
        val measured = P2MeasuredDatabase(database)
        val openedStore = (if (recordingTest) NativeStateStore(measured) else NativeStateStore(measured, domainReadCache)).also { store = it }
        if (recordingTest) testHarness.isolatePresentation(name)
        openedStore.bindBackupPreferences(::backupPreferenceWire)
        P2Trace.event("database-open-start")
        NativeStartupTrace.measure("database-first-read", benchmark = true) {
            if (NativeStartupTrace.measureInitialRead { openedStore.load() } == null) {
                if (!recordingTest) check(uiPrefs.edit().putBoolean("setupRequired", true).putBoolean("tutorialPending", true).commit()) {
                    "First-use marker was not saved"
                }
                openedStore.initialize(DomainEngine.initial(TimeZone.getDefault().id))
            }
        }
        P2Trace.event("database-validated")
        applyRestoredPreferences(openedStore)
        return FocusCoordinator(openedStore, name).also { coordinator = it }
    }

    private fun backupPreferenceWire(): String? {
        val saved = clientPreferences.load().takeUnless { it.readFailed }?.value ?: return null
        val preferences = JSONObject(saved.canonical())
        if (!recordingTest) backupResourceChoices.read()?.let { preferences.put("resourceSelection", it) }
        return StrictJson.render(preferences)
    }

    private fun applyRestoredPreferences(storage: NativeStateStore) {
        val wire = storage.pendingPreferences() ?: return
        clientPreferences.update { ClientPreferences.parseText(wire) }
        if (!recordingTest) JSONObject(wire).optJSONObject("resourceSelection")?.let { selection ->
            val active = selection.opt("activeId") as? String
            val base = selection.opt("baseId") as? String
            backupResourceChoices.save(active, base)
            NativeResourceController.get(context).cloudSelection(active, base)
        }
        storage.acknowledgePreferences(wire)
    }

    private fun prepareRewards(c: FocusCoordinator, force: Boolean = false): FocusCoordinator {
        if (rewardsPreparedFor == (c.databaseIdentity to latest.generation)) return c
        val current = c.load()
        if (!force && !current.domain.hasFocusFacts()) return c
        val key = c.databaseIdentity to current.token.replacementGeneration
        if (rewardsPreparedFor != key) {
            val catalog = checkNotNull(blueprintCatalog)
            NativeStartupTrace.measure("daily-reward-registration", benchmark = true) {
                val prepared = workspaceProjector.preparedDailyBlueprints()
                DailyRewardRegistration.prepare(
                    c,
                    catalog.entries.filter { it.category == "daily" }.map { it.id },
                    blueprint = { catalog.content(it).json() },
                    requestId = { "daily-register:${id()}" },
                    now = System.currentTimeMillis(),
                    prepared = prepared,
                    onCommitted = testHarness::record,
                )
            }
            rewardsPreparedFor = key
            workspaceProjector.clearDailyBlueprints()
        }
        return c
    }

    private fun prepareDueRewards(c: FocusCoordinator, ticket: DeadlineTicket?, now: Long) {
        if (ticket != null && ticket.delayMillis(now)==0L) prepareRewards(c)
    }

    private fun publish(value: PreviewSnapshot) {
        if (BuildConfig.BUILD_TYPE == "benchmark" && value.phase == "FOCUS" && !value.busy && latest.phase != "FOCUS") {
            NativeStartupTrace.point("focus-state-published")
        }
        val current = value.copy(importSummary = backups.summary, backupImportIssue = backups.issue)
        latest = current
        if (!recordingTest) BlockcolcWidgets.publishFromRuntime(context, current)
        main.post { if (latest === current) listeners.forEach { it(current) } }
    }

    private fun receipt(id: String?, saved: Boolean, reason: String? = null): List<UiReceipt> {
        if (id != null) {
            receipts.addLast(UiReceipt(id, saved, reason))
            while (receipts.size > 256) receipts.removeFirst()
        }
        return receipts.toList()
    }

    private data class FocusStartContext(val room: String?, val project: String?, val timer: TimerPresentation?, val focusMs: Long?)

    private fun PreviewSnapshot.focusStartContext() =
        FocusStartContext(roomContext, activeProject, timer?.copy(remainingMs = 0, taskTitle = null, integrityNotice = null), plannedFocusMs)

    private fun enqueue(
        name: String,
        uiRequest: String? = null,
        lockUi: Boolean = true,
        prepareRewardsBefore: Boolean = true,
        focusRequest: String? = null,
        replayBeforeReservation: ((FocusCoordinator) -> Operation?)? = null,
        onFinished: (() -> Unit)? = null,
        work: (FocusCoordinator) -> Operation,
    ) {
        val finished = AtomicBoolean(false)
        fun notifyFinished() {
            if (onFinished != null && finished.compareAndSet(false, true)) {
                runCatching { onFinished() }
            }
        }
        if (uiRequest != null && latest.refreshRequired && name != "refresh-workspace") {
            actor.execute {
                try {
                    publish(latest.copy(receipts = receipt(uiRequest, false, "VIEW_NOT_READY")))
                } finally {
                    notifyFinished()
                }
            }
            return
        }
        val lifecycle = name in setOf("startup", "RecordFocusBackgrounded", "RecordFocusForegrounded")
        val gated = !lifecycle && lockUi
        if (gated && !uiPending.compareAndSet(false, true)) {
            if (uiRequest != null) {
                actor.execute {
                    try {
                        publish(latest.copy(receipts = receipt(uiRequest, false, "BUSY")))
                    } finally {
                        notifyFinished()
                    }
                }
            } else {
                notifyFinished()
            }
            return
        }
        val expectedFocus = focusRequest?.let { latest.focusStartContext() }
        fun applyCommand(reservation: FocusReservation? = null, reply: Result<Boolean> = Result.success(false), replay: Operation? = null) {
            val begin = SystemClock.elapsedRealtimeNanos()
            val held = reservation?.takeIf { reply.getOrNull() == true }
            var acknowledged: Operation? = null
            var ownsPending = gated
            fun releaseUi() {
                if (ownsPending) {
                    uiPending.set(false)
                    ownsPending = false
                }
            }
            try {
                reply.getOrThrow()
                val c = NativeStartupTrace.measure("runtime-open", benchmark = true) { open(prepareAssets = prepareRewardsBefore) }
                val result = replay ?: NativeStartupTrace.measure("runtime-command", benchmark = true) {
                    val viewOnly = (!recordingTest || cloudTesting) && !cloudGate.canExecute()
                    val protected = name in setOf(
                        "confirm-plan", "start-plan", "begin-focus", "amend-plan",
                        "start-focus", "manual", "focus-decision", "report-draft",
                        "report-partial-habit", "report",
                    )
                    if (viewOnly && protected) throw FocusFailure("CLOUD_VIEW_ONLY")
                    if (reservation != null) {
                        if (!cloudGate.ownsAccountExecution() || !reservation.isCurrent()) throw FocusFailure("CLOUD_VIEW_ONLY")
                        if (latest.refreshRequired || expectedFocus != latest.focusStartContext()) throw FocusFailure("VIEW_NOT_READY")
                    }
                    if (viewOnly && lifecycle) Operation(c.load())
                    else if (BuildConfig.BUILD_TYPE == "benchmark" && (name == "begin-focus" || name == "start-plan")) {
                        NativeStartupTrace.measureFocusWrite { work(c) }
                    } else work(c)
                }
                acknowledged = result
                initialized = true
                if (held != null && result.state.domain.activeFocusSession() == null) runCatching { held.cancel() }
                releaseUi()
                committedEvents(result)
                NativeStartupTrace.measure("presentation", benchmark = true) {
                    adopt(result.state, uiRequest, result.events + result.signals)
                }
                testHarness.record(result)
                trace(name, begin, result.state, result.replayed)
            } catch (error: Exception) {
                if (acknowledged != null || error is CommittedStateUnavailable) {
                    initialized = true
                    releaseUi()
                    publish(latest.copy(busy = uiPending.get(), refreshRequired = true, receipts = receipt(uiRequest, true, "DISPLAY_UNAVAILABLE"), message = null))
                    android.util.Log.e("BlockcolcP3", "Committed operation $name needs display recovery", error)
                    return
                }
                if (held != null) runCatching { held.cancel() }
                val broken = error is StorageCorruption || !initialized && !latest.ready
                val lang = latest.preferences.language
                val reasonCode = when {
                    error is FocusFailure -> error.reason
                    error is StorageConflict -> error.reason
                    com.blockcolc.presentation.errors.AppErrorMapper.isDiskFull(error) -> "STORAGE_FULL"
                    else -> error.javaClass.simpleName
                }
                val displayMessage = com.blockcolc.presentation.errors.AppErrorMapper.fromDomainOrRequest(reasonCode)?.message(lang)
                    ?: com.blockcolc.presentation.errors.AppErrorMapper.fromThrowable(
                        error,
                        if (broken) com.blockcolc.presentation.errors.AppErrorCode.STORAGE_CORRUPT
                        else com.blockcolc.presentation.errors.AppErrorCode.STORAGE_WRITE_FAILED,
                    ).message(lang)
                releaseUi()
                publish(
                    latest.copy(
                        ready = if (broken) false else latest.ready,
                        refreshRequired = if (broken) false else latest.refreshRequired,
                        error = if (broken) com.blockcolc.presentation.errors.AppError(com.blockcolc.presentation.errors.AppErrorCode.STORAGE_CORRUPT).message(lang) else latest.error,
                        busy = uiPending.get(),
                        message = displayMessage,
                        receipts = receipt(uiRequest, false, reasonCode),
                        uiResources = uiResources,
                    ),
                )
                android.util.Log.e("BlockcolcP2", name, error)
            } catch (error: OutOfMemoryError) {
                if (held != null) runCatching { held.cancel() }
                releaseUi()
                val lang = latest.preferences.language
                publish(
                    latest.copy(
                        busy = uiPending.get(),
                        refreshRequired = acknowledged != null || latest.refreshRequired,
                        message = if (acknowledged != null) null else com.blockcolc.presentation.errors.AppError(com.blockcolc.presentation.errors.AppErrorCode.STORAGE_OOM).message(lang),
                        receipts = receipt(uiRequest, acknowledged != null, if (acknowledged != null) "DISPLAY_UNAVAILABLE" else "OUT_OF_MEMORY"),
                        uiResources = uiResources,
                    ),
                )
                android.util.Log.e("BlockcolcP2", "OutOfMemoryError during $name", error)
            } finally {
                val hadPending = ownsPending
                releaseUi()
                if (hadPending && latest.busy && !uiPending.get()) {
                    publish(
                        latest.copy(
                            busy = false,
                            receipts = if (uiRequest != null && receipts.none { it.id == uiRequest }) receipt(uiRequest, false, "SAVE_FAILED") else receipts.toList(),
                        ),
                    )
                }
                notifyFinished()
            }
        }
        actor.execute {
            var dispatchedToApply = false
            try {
                if (lifecycle && name != "startup" && !initialized) return@execute
                if (gated) publish(latest.copy(busy = true, message = null))
                val reservation = if (focusRequest != null && cloudGate.ownsAccountExecution()) {
                    if (recordingTest) testHarness.reservationFor(focusRequest)
                    else NativeCloudController.peek()?.focusReservation(focusRequest)
                } else null
                if (reservation == null) {
                    dispatchedToApply = true
                    applyCommand()
                } else try {
                    // An acknowledged start belongs to local history. Replaying it must not
                    // recreate a remote hold, fail because its plan is over, or cancel a new focus.
                    val replay = replayBeforeReservation?.invoke(open(prepareAssets = false))
                    if (replay != null) applyCommand(replay = replay)
                    else reservation.reserve { reply -> actor.execute { applyCommand(reservation, reply) } }
                    dispatchedToApply = true
                } catch (error: Exception) {
                    dispatchedToApply = true
                    applyCommand(reservation, Result.failure(error))
                }
            } finally {
                if (!dispatchedToApply) {
                    if (gated && !finished.get()) uiPending.set(false)
                    notifyFinished()
                }
            }
        }
    }

    internal fun onFirstWorkspaceFrame() = workspaceProjector.onFirstWorkspaceFrame()

    private fun adopt(
        state: StoredState,
        uiRequest: String? = null,
        events: List<String> = emptyList(),
        observePresentation: Boolean = true,
        notifyCloud: Boolean = true,
    ) {
        val c = coordinator!!
        val s = NativeStartupTrace.measure("workspace-wire-projection", benchmark = true) { state.domain.projectionJson() }
        val p = state.recovery.plan
        val room = c.workspaceContext(state.token.replacementGeneration)
        val root = latest.roots.takeIf { latest.roomContext == room }.orEmpty()
        fun rows(name: String) = s.getJSONArray(name).let { a -> List(a.length()) { a.getJSONObject(it) } }
        val projects = rows("projects").map { item ->
            val tasks = item.getJSONArray("subtasks").let { a -> List(a.length()) { a.getJSONObject(it) } }.map {
                TaskRow(it.getString("id"), it.getString("title"), it.getInt("progressBasisPoints"))
            }
            ProjectRow(item.getString("id"), item.getString("title"), item.getString("kind"), item.getString("status"), tasks, DomainEngine.progress(item), item.getString("blueprintId"))
        }
        val ticket = c.deadline(state)
        val (phase, round, count, heading, detail) = buildFocusSurface(
            state,
            s.optJSONObject("activeFocusSession"),
            { task -> projects.asSequence().flatMap { it.tasks.asSequence() }.firstOrNull { it.id == task }?.title },
            { projectId -> projects.firstOrNull { it.id == projectId && it.kind == "habit" }?.title?.takeIf { it.isNotBlank() } },
        )
        val history = rows("focusHistory")
        val now = System.currentTimeMillis()
        val date = DomainTime.localDate(DomainTime.format(now), s.getJSONObject("calendar").getString("timeZone"))
        val key = WorkspaceKey(room, state.domain.sha256, date)
        val previous = committedWorld?.takeIf {
            it.identity.database == c.databaseIdentity && it.identity.replacementGeneration == state.token.replacementGeneration
        }
        val focusBase = previous?.takeIf { state.domain.activeFocusWireFrom(it.document) != null }?.let { key.copy(sha = it.document.sha256) }
        val workspace = workspaceProjector.project(s, now, key, focusBase, observePresentation)
        val library = blueprintLibrary?.takeIf { it.first == key.sha || it.first == focusBase?.sha }?.second
            ?: NativeBlueprintLibrary.from(s, blueprintCatalog!!, state.domain)
        blueprintLibrary = key.sha to library
        val allocation = workspaceProjector.allocations(workspace)
        val preferences = clientPreferences.load()
        if (observePresentation && (projects.isNotEmpty() || history.isNotEmpty())) finishSetup()
        val attention = workspaceProjector.attention(room, workspace, observePresentation)
        val display = PreviewSnapshot(
            ready = true,
            projects = projects,
            activeProject = if (s.isNull("activeProjectId")) null else s.getString("activeProjectId"),
            notes = rows("quickNotes").map { NoteRow(it.getString("id"), it.getString("text"), it.getBoolean("completed")) },
            phase = phase,
            round = round,
            rounds = count,
            heading = heading,
            detail = detail,
            ticket = ticket,
            millis = history.sumOf { it.getLong("actualDurationMs") },
            completed = history.count { it.getString("status") != "interrupted" },
            allocations = allocation,
            roots = root,
            revision = state.token.revision,
            progress = projects.firstOrNull { it.id == "complex-0" }?.progress,
            planMode = p?.mode,
            preferences = preferences.value,
            preferencesReadFailed = preferences.readFailed,
            preferencesSaving = pendingPreferences.get() > 0,
            choices = FocusChoices.projects(s),
            reportPool = ReportPool.from(s, state.recovery),
            planId = p?.id,
            plannedFocusMs = p?.focusDurationMs,
            timer = TimerPresentation.from(s, state.recovery, preferences.value, now, events),
            uiResources = uiResources,
            workspace = workspace,
            blueprintNames = blueprintNames.orEmpty(),
            receipts = receipt(uiRequest, true),
            busy = uiPending.get(),
            setupRequired = !setupFinishedInProcess && uiPrefs.getBoolean("setupRequired", false) && projects.isEmpty() && history.isEmpty(),
            tutorialPending = uiPrefs.getBoolean("tutorialPending", false),
            generation = state.token.replacementGeneration,
            dailyBackupFailed = latest.dailyBackupFailed,
            automaticAuthorized = state.recovery.keepDeadlineService(),
            blueprints = library,
            lastSelectedBlueprintId = uiPrefs.getString("last_selected_blueprint_id", null) ?: library.lastUsedBlueprintId,
            returnReminderKey = state.recovery.returnReminder?.takeIf { it.database == c.databaseIdentity }?.key,
            achievementAttention = attention.getOrDefault(emptySet()),
            achievementAttentionFailed = attention.isFailure,
            roomContext = room,
            extensionStartedAt = p?.extensionStartedAt?.takeIf { phase == "FOCUS" },
            plannedRestMs = p?.restDurationMs,
            extendAfterPlan = p?.extendAfterPlan == true,
            todayGoalReached = workspace.todayGoal.isComplete,
        )
        val identity = WorldRequestIdentity(c.databaseIdentity, state.token.replacementGeneration, state.token.revision)
        val sceneIdentity = if (previous != null && (previous.document.sha256 == state.domain.sha256 || focusBase != null)) previous.sceneIdentity else identity
        if (previous?.identity != identity && sceneIdentity != identity) NativeStartupTrace.point("world-facts-reused")
        val worldInput = CommittedWorldInput(identity, state.domain, s.getJSONObject("worldSettings").getString("environmentStyle"), sceneIdentity)
        committedWorld = worldInput
        main.post { if (committedWorld === worldInput) worldListeners.forEach { it(worldInput) } }
        if (!latest.ready) firstBackupEligibleAt = SystemClock.elapsedRealtime() + 2_000
        publish(display)
        if (!recordingTest && notifyCloud) NativeCloudController.peek()?.changed()
        if (workspace.details == WorkspaceDetails.PREPARING) {
            NativeStartupTrace.point("workspace-summary-published")
            workspaceProjector.startDetails()
        }
        P2Trace.event("state-published")
        if (platformProjector.projectFocus(c, display, events) { adopt(it) }) return
        if (recordingTest) platformProjector.writeLiveDiagnostic(c, state, phase, round, count)
        dailyBackups.context("${c.databaseIdentity}:${state.token.replacementGeneration}", s.getJSONObject("calendar").getString("timeZone"))
        actor.execute { scheduleDaily() }
    }

    fun receive(raw: String?, done: () -> Unit) {
        actor.execute {
            var delegated = false
            try {
                val ticket = raw?.let { DeadlineTicket.parse(JSONObject(it)) }
                if ((!recordingTest || cloudTesting) && cloudGate.isSharedFocus() && !cloudGate.isOfflineTemporary()) {
                    if (!cloudGate.isSharedOrigin()) {
                        NativeStartupTrace.point("receiver-shared-viewer")
                        platform.update(null, PreviewSnapshot())
                        return@execute
                    }
                    delegated = true
                    NativeCloudController.get(context, this).onSharedDeadlineReached(done)
                    return@execute
                }
                if (coordinator == null && !context.getDatabasePath(databaseName()).exists()) {
                    NativeStartupTrace.point("receiver-no-local-state")
                    return@execute
                }
                val c = NativeStartupTrace.measure("receiver-open", benchmark = true) { open(prepareAssets = false) }
                if ((!recordingTest || cloudTesting) && !cloudGate.canExecute()) {
                    NativeStartupTrace.point("receiver-execution-not-owned")
                    platform.update(null, PreviewSnapshot())
                    return@execute
                }
                val now = focusNow()
                if (ticket != null) {
                    val expected = NativeStartupTrace.measure("receiver-read-ticket", benchmark = true) { c.deadline(c.load()) }
                    if (ticket != expected) {
                        NativeStartupTrace.point("receiver-stale-ticket")
                        return@execute
                    }
                    if (ticket.delayMillis(now)>0) {
                        NativeStartupTrace.point("receiver-early-ticket")
                        platformProjector.rescheduleEarly(expected, now)
                        return@execute
                    }
                }
                NativeStartupTrace.measure("receiver-reward-preparation", benchmark = true) { prepareRewards(c) }
                val begin = SystemClock.elapsedRealtimeNanos()
                val result = if (ticket == null) {
                    NativeStartupTrace.measure("system-observation") { c.resume(now) { "system:${id()}" } }
                } else NativeStartupTrace.measure("deadline-delivery", benchmark = true) {
                    val req = "deadline:${StrictJson.sha(StrictJson.render(ticket.json())).take(64)}"
                    if (BuildConfig.BUILD_TYPE == "benchmark") NativeStartupTrace.measureDeadlineWrite { c.reconcile(req, now, ticket) }
                    else c.reconcile(req, now, ticket)
                }
                committedEvents(result)
                val events = result.events + result.signals
                if (!recordingTest && !latest.ready && latest.error == null) {
                    NativeStartupTrace.measure("receiver-platform-projection", benchmark = true) {
                        platformProjector.adoptPlatformOnly(c, result.state, events)
                    }
                } else {
                    NativeStartupTrace.measure("receiver-presentation", benchmark = true) { adopt(result.state, events = events) }
                }
                testHarness.record(result)
                trace("receiver", begin, result.state, result.replayed)
            } catch (error: Exception) {
                android.util.Log.e("BlockcolcP2", "Deadline not committed; retained for foreground recovery", error)
            } finally {
                if (!delegated) done()
            }
        }
    }

    fun command(command: JSONObject, uiRequest: String? = null) = enqueue(
        command.getString("type"),
        uiRequest,
        lockUi = command.getString("type") !in setOf("AddQuickNote", "RenameQuickNote", "SetQuickNoteCompleted", "DeleteQuickNote"),
    ) { it.command(uiRequest ?: id(), command, System.currentTimeMillis()) }

    override fun dispatch(mutation: WorkspaceMutation, uiRequest: String) {
        val captured = WorkspaceCommands.freeze(mutation)
        val pickedBlueprintId = when (captured) {
            is WorkspaceMutation.CreateProject -> captured.blueprint
            is WorkspaceMutation.CreateHabit -> captured.blueprint
            is WorkspaceMutation.NextHabitBuilding -> captured.blueprint
            else -> null
        }
        val prepareRewards = captured is WorkspaceMutation.DailyGoal && captured.rounds > 0
        enqueue("workspace:${captured.javaClass.simpleName}", uiRequest, lockUi = captured !is WorkspaceMutation.Note, prepareRewardsBefore = prepareRewards) {
            val result = WorkspaceCommands.commit(it, uiRequest, captured, System.currentTimeMillis()) { id ->
                val resource = latest.blueprints.items.firstOrNull { entry -> entry.id == id && entry.selectable }
                    ?: error("Blueprint selection is no longer available")
                when (resource.category) {
                    "native" -> null
                    "supplemental" -> NativeBlueprintLibrary.importedSnapshot(blueprintCatalog!!.content(id).json())
                    else -> JSONObject(checkNotNull(resource.previewCanonical()))
                }
            }
            if (pickedBlueprintId != null) {
                uiPrefs.edit().putString("last_selected_blueprint_id", pickedBlueprintId).apply()
            }
            result
        }
    }

    private fun isSharedFocusRouted(): Boolean =
        (!recordingTest || cloudTesting) && cloudGate.isSharedFocus() && !cloudGate.isOfflineTemporary() && NativeCloudController.peek() != null

    private fun publishSharedReceipt(uiRequest: String?, saved: Boolean, reason: String? = null, onFinished: (() -> Unit)? = null) {
        actor.execute {
            uiPending.set(false)
            publish(latest.copy(busy = false, receipts = receipt(uiRequest, saved, reason)))
            onFinished?.let { runCatching { it() } }
        }
    }

    private fun buildSharedStartSpec(draft: FocusDraft, now: Long): SharedStartSpec {
        val prefs = latest.preferences
        val project = latest.choices.find { it.id == draft.projectId }
        val focusMin = if (project?.habit == true && draft.mode == PlanMode.ROUNDS) prefs.habitFocusMinutes else prefs.focusMinutes
        val focusMs = focusMin * 60_000L
        val restMs = prefs.breakMinutes * 60_000L
        return when (val schedule = draft.schedule) {
            is DraftSchedule.Rounds -> SharedStartSpec(
                projectId = draft.projectId,
                subtaskId = if (draft.mode == PlanMode.MINIMAL || project?.habit == true) null else draft.subtaskId,
                mode = draft.mode,
                rounds = schedule.count.coerceIn(1, 24),
                focusMs = focusMs,
                restMs = restMs,
                automatic = prefs.autoContinueFocus,
                extendAfterPlan = prefs.autoExtendFocus,
                exactEndAt = null,
            )
            is DraftSchedule.EndAt -> {
                val computed = EndTimeSchedule.forDuration((schedule.epochMs - now).coerceAtLeast(1L), focusMin, prefs.breakMinutes, maxRounds = 24)
                SharedStartSpec(
                    projectId = draft.projectId,
                    subtaskId = if (draft.mode == PlanMode.MINIMAL || project?.habit == true) null else draft.subtaskId,
                    mode = draft.mode,
                    rounds = (computed?.rounds ?: 1).coerceIn(1, 24),
                    focusMs = focusMs,
                    restMs = restMs,
                    automatic = prefs.autoContinueFocus,
                    extendAfterPlan = prefs.autoExtendFocus,
                    exactEndAt = schedule.epochMs,
                )
            }
        }
    }

    override fun decideFocus(decision: FocusDecision, uiRequest: String) =
        decideFocus(decision, uiRequest, onFinished = null)

    internal fun decideFocus(decision: FocusDecision, uiRequest: String, noticeKey: String? = null, onFinished: (() -> Unit)?) {
        if (isSharedFocusRouted()) {
            val cloud = NativeCloudController.peek()!!
            if (!uiPending.compareAndSet(false, true)) {
                publishSharedReceipt(uiRequest, false, "BUSY", onFinished)
                return
            }
            actor.execute { publish(latest.copy(busy = true, message = null)) }
            cloud.sharedDecision(uiRequest, decision) { outcome ->
                when (outcome) {
                    is SharedCommandOutcome.Applied, is SharedCommandOutcome.OfflineQueued ->
                        publishSharedReceipt(uiRequest, true, null, onFinished)
                    is SharedCommandOutcome.Failed ->
                        publishSharedReceipt(uiRequest, false, outcome.code, onFinished)
                    SharedCommandOutcome.OfflineStartAllowed ->
                        publishSharedReceipt(uiRequest, false, "NETWORK_UNAVAILABLE", onFinished)
                }
            }
            return
        }
        val completesRound = decision == FocusDecision.CompleteEarly || decision == FocusDecision.FinishExtension
        enqueue("focus-decision", uiRequest, prepareRewardsBefore = completesRound, onFinished = onFinished) { c ->
            c.requireFocusNotice(noticeKey)
            val now = focusNow()
            if (!completesRound) prepareDueRewards(c, latest.ticket, now)
            WorkspaceCommands.decide(c, uiRequest, decision, now)
        }
    }

    override fun updatePreferences(change: (ClientPreferences) -> ClientPreferences) {
        savePreferences(change)
    }

    /** An asset operation may wait for this local-preference receipt on its
     * own IO lane. Its audio bytes never run on the focus writer. */
    fun savePreferences(change: (ClientPreferences) -> ClientPreferences): Future<Unit> = savePreferencesNotifying(change, null)

    private fun savePreferencesNotifying(change: (ClientPreferences) -> ClientPreferences, onComplete: ((Boolean) -> Unit)?): Future<Unit> {
        val receipt = PreferenceSaveReceipt()
        pendingPreferences.incrementAndGet()
        actor.execute {
            var failure: String? = null
            var cause: Throwable? = null
            try {
                publish(latest.copy(preferencesSaving = true, message = null))
                val desired = change(clientPreferences.load().value)
                if (!desired.autoContinueFocus) {
                    val c = open(prepareAssets = false)
                    if (c.load().recovery.automatic != null) {
                        val revoked = c.revokeAutomatic("revoke:${id()}")
                        adopt(revoked.state)
                        testHarness.record(revoked)
                    }
                }
                clientPreferences.update { desired }
                if (!desired.returnToFocusReminders) {
                    val c = open(prepareAssets = false)
                    c.load().recovery.returnReminder?.let { r ->
                        val cleared = c.acknowledgeReturnReminder("notice:${r.key}", r.key)
                        adopt(cleared.state)
                    }
                }
            } catch (error: Throwable) {
                cause = error
                android.util.Log.w("BlockcolcP3", "Preference save failed", error)
                val lang = latest.preferences.language
                failure = com.blockcolc.presentation.errors.AppErrorMapper.fromThrowable(
                    error,
                    com.blockcolc.presentation.errors.AppErrorCode.STORAGE_PREF_SAVE_FAILED,
                ).message(lang)
            } finally {
                val pending = pendingPreferences.decrementAndGet() > 0
                try {
                    val saved = clientPreferences.load()
                    val timer = latest.timer?.let { view ->
                        if (view.surface == TimerSurface.IDLE) {
                            val habit = latest.projects.find { it.id == latest.activeProject }?.kind == "habit"
                            view.copy(remainingMs = (if (habit) saved.value.habitFocusMinutes else saved.value.focusMinutes) * 60000L)
                        } else view
                    }
                    publish(latest.copy(preferences = saved.value, preferencesReadFailed = saved.readFailed, preferencesSaving = pending, message = failure, timer = timer))
                    val notice = if (recordingTest && !cloudTesting || cloudGate.ownsAlerts()) latest else PreviewSnapshot()
                    runCatching { platform.update(notice.ticket, notice) }.onFailure {
                        android.util.Log.w("BlockcolcP3", "Saved preference; notification refresh unavailable", it)
                    }
                    if (!recordingTest) NativeCloudController.peek()?.changed()
                } catch (error: Throwable) {
                    if (cause == null) cause = error
                    android.util.Log.e("BlockcolcP3", "Preference save completion failed", error)
                } finally {
                    val terminal = cause
                    if (terminal == null) receipt.saved() else receipt.failed(terminal)
                    onComplete?.let { callback ->
                        val ok = terminal == null
                        main.post { callback(ok) }
                    }
                }
            }
        }
        return receipt
    }

    override fun confirmPlan(draft: FocusDraft, uiRequest: String?) = enqueue("confirm-plan", uiRequest, prepareRewardsBefore = false) { c ->
        FocusActions(c, clientPreferences).confirm(uiRequest ?: id(), draft, focusNow())
    }

    override fun startPlan(uiRequest: String?) = startPlan(uiRequest, onFinished = null)

    internal fun startPlan(uiRequest: String?, noticeKey: String? = null, onFinished: (() -> Unit)?) {
        NativeStartupTrace.point("focus-action-accepted")
        val request = uiRequest ?: id()
        if (isSharedFocusRouted()) {
            val cloud = NativeCloudController.peek()!!
            if (!uiPending.compareAndSet(false, true)) {
                publishSharedReceipt(uiRequest, false, "BUSY", onFinished)
                return
            }
            actor.execute { publish(latest.copy(busy = true, message = null)) }
            cloud.sharedResume(request, latest.preferences.autoContinueFocus) { outcome ->
                when (outcome) {
                    is SharedCommandOutcome.Applied -> publishSharedReceipt(uiRequest, true, null, onFinished)
                    is SharedCommandOutcome.Failed -> publishSharedReceipt(uiRequest, false, outcome.code, onFinished)
                    else -> publishSharedReceipt(uiRequest, false, "NETWORK_UNAVAILABLE", onFinished)
                }
            }
            return
        }
        enqueue("start-plan", uiRequest, prepareRewardsBefore = false, focusRequest = request,
            replayBeforeReservation = if (uiRequest == null) null else { c -> c.replayStartFromUi(request) }, onFinished = onFinished) { c ->
            c.requireFocusNotice(noticeKey)
            FocusActions(c, clientPreferences).start(request, focusNow(), backgroundFocusReason)
        }
    }

    override fun beginFocus(draft: FocusDraft, uiRequest: String) {
        NativeStartupTrace.point("focus-action-accepted")
        if (isSharedFocusRouted()) {
            val cloud = NativeCloudController.peek()!!
            if (!uiPending.compareAndSet(false, true)) {
                publishSharedReceipt(uiRequest, false, "BUSY")
                return
            }
            val now = focusNow()
            val spec = buildSharedStartSpec(draft, now)
            val project = latest.choices.find { it.id == draft.projectId }
            val taskTitle = project?.tasks?.find { it.id == draft.subtaskId }?.title ?: project?.title
            actor.execute { publish(latest.copy(busy = true, message = null)) }
            cloud.sharedStart(uiRequest, spec) { outcome ->
                when (outcome) {
                    is SharedCommandOutcome.Applied -> publishSharedReceipt(uiRequest, true)
                    SharedCommandOutcome.OfflineStartAllowed -> {
                        // Seamless offline temporary focus ("本机待同步") when disconnected while idle.
                        cloud.startOfflineTemporary(spec, project?.title, taskTitle, now)
                        uiPending.set(false)
                        enqueue("begin-focus", uiRequest, prepareRewardsBefore = false) { c ->
                            FocusActions(c, clientPreferences).begin(uiRequest, draft, now, backgroundFocusReason)
                        }
                    }
                    is SharedCommandOutcome.Failed -> publishSharedReceipt(uiRequest, false, outcome.code)
                    is SharedCommandOutcome.OfflineQueued -> publishSharedReceipt(uiRequest, true)
                }
            }
            return
        }
        enqueue("begin-focus", uiRequest, prepareRewardsBefore = false, focusRequest = uiRequest,
            replayBeforeReservation = { c -> FocusActions(c, clientPreferences).replayBegin(uiRequest, draft) }) { c ->
            FocusActions(c, clientPreferences).begin(uiRequest, draft, focusNow(), backgroundFocusReason)
        }
    }

    internal fun warmFocusConnection() {
        if (!recordingTest && deviceCloudGate.ownsAccountExecution()) NativeCloudController.peek()?.warmFocusConnection()
    }

    override fun amendPlan(planId: String, draft: FocusDraft, uiRequest: String) = enqueue("amend-plan", uiRequest, prepareRewardsBefore = false) { c ->
        FocusActions(c, clientPreferences).amend(uiRequest, planId, draft, focusNow())
    }

    fun focus(mode: PlanMode, rounds: Int, focusMinutes: Int, restMinutes: Int, automatic: Boolean, selected: String?, endAt: Long? = null) =
        enqueue("start-focus", prepareRewardsBefore = false) { c ->
            val now = focusNow()
            val current = c.load()
            if (current.recovery.plan == null) {
                val controls = current.domain.focusControlJson()
                val p = controls.getJSONArray("projects").let { a -> List(a.length()) { a.getJSONObject(it) } }
                    .first { it.getString("id") == controls.getString("activeProjectId") }
                val task = if (mode == PlanMode.MINIMAL || p.getString("kind") == "habit") null else selected ?: p.getJSONArray("subtasks").getJSONObject(0).getString("id")
                c.confirm(id(), PlanRequest(id(), p.getString("id"), task, mode, rounds, focusMinutes * 60000L, restMinutes * 60000L, endAt?.let(DomainTime::format)), now)
            }
            c.start(id(), automatic, now)
        }

    fun manual(early: Boolean, whole: Boolean = false, category: String? = "other", note: String? = null, uiRequest: String? = null) =
        enqueue("manual", uiRequest) { it.manual(uiRequest ?: id(), early, whole, category, note, focusNow()) }

    override fun submitReport(draft: ReportDraft, uiRequest: String?) {
        NativeStartupTrace.point("report-input-accepted")
        if (isSharedFocusRouted()) {
            val cloud = NativeCloudController.peek()!!
            val req = uiRequest ?: id()
            if (!uiPending.compareAndSet(false, true)) {
                publishSharedReceipt(uiRequest, false, "BUSY")
                return
            }
            actor.execute { publish(latest.copy(busy = true, message = null)) }
            cloud.sharedReport(req, draft) { outcome ->
                when (outcome) {
                    is SharedCommandOutcome.Applied -> publishSharedReceipt(uiRequest, true)
                    is SharedCommandOutcome.Failed -> publishSharedReceipt(uiRequest, false, outcome.code)
                    else -> publishSharedReceipt(uiRequest, false, "NETWORK_UNAVAILABLE")
                }
            }
            return
        }
        val wasOffline = cloudGate.isSharedFocus() && !isSharedFocusRouted()
        enqueue("report-draft", uiRequest) { c ->
            FocusActions(c, clientPreferences).report(uiRequest ?: id(), draft, focusNow()).also {
                NativeStartupTrace.point("report-saved")
                if (wasOffline) {
                    val reportPayload = JSONObject()
                    if (draft.tasks.size == 1 && draft.habits.isEmpty()) {
                        reportPayload.put("progressBasisPoints", draft.tasks.first().progress)
                    } else {
                        reportPayload.put(
                            "entries",
                            JSONArray(
                                draft.tasks.filter { it.rounds > 0 }.map { t ->
                                    JSONObject()
                                        .put("projectId", t.projectId)
                                        .put("subtaskId", t.taskId)
                                        .put("progressBasisPoints", t.progress)
                                        .put("rounds", t.rounds)
                                },
                            ),
                        )
                        reportPayload.put(
                            "habitAllocations",
                            JSONArray(draft.habits.map { h -> JSONObject().put("projectId", h.projectId).put("rounds", h.rounds) }),
                        )
                    }
                    val step = draft.nextSteps.values.firstOrNull { it.isNotBlank() }?.trim()
                    NativeCloudController.peek()?.attachOfflineReport(reportPayload.toString(), step)
                }
            }
        }
    }

    override fun submitPartialHabitReport(planId: String, habitProjectId: String, rounds: Int, uiRequest: String?, nextStep: String) {
        if (isSharedFocusRouted()) {
            val cloud = NativeCloudController.peek()!!
            val req = uiRequest ?: id()
            if (!uiPending.compareAndSet(false, true)) {
                publishSharedReceipt(uiRequest, false, "BUSY")
                return
            }
            actor.execute { publish(latest.copy(busy = true, message = null)) }
            cloud.sharedPartialHabitReport(req, habitProjectId, rounds) { outcome ->
                when (outcome) {
                    is SharedCommandOutcome.Applied -> publishSharedReceipt(uiRequest, true)
                    is SharedCommandOutcome.Failed -> publishSharedReceipt(uiRequest, false, outcome.code)
                    else -> publishSharedReceipt(uiRequest, false, "NETWORK_UNAVAILABLE")
                }
            }
            return
        }
        enqueue("report-partial-habit", uiRequest) { c ->
            FocusActions(c, clientPreferences).reportPartialHabit(uiRequest ?: id(), planId, habitProjectId, rounds, focusNow(), nextStep)
        }
    }

    override fun finishTutorial() {
        val target = uiPrefs
        actor.execute {
            val saved = target.edit().putBoolean("tutorialPending", false).commit()
            if (target === uiPrefs) publish(
            latest.copy(
                tutorialPending = false,
                message = if (saved) null else if (latest.preferences.language == "en") {
                    "Tutorial completion was not saved; it may appear again next time. [ERR-STO-PREF]"
                } else {
                    "教程状态未保存，下次可能再次出现。[ERR-STO-PREF]"
                },
            ),
        )
        }
    }

    private fun finishSetup() {
        if (recordingTest && !testHarness.isIsolatedFirstUse()) return
        setupFinishedInProcess = true
        if (uiPrefs.getBoolean("setupRequired", false) && !uiPrefs.edit().putBoolean("setupRequired", false).commit()) {
            android.util.Log.w("BlockcolcP3", "First-use completion marker could not be saved")
        }
    }

    fun report(progress: Int, projectId: String, taskId: String?, rounds: Int) = enqueue("report") { c ->
        val plan = c.load().recovery.plan ?: throw FocusFailure("PLAN_NOT_FOUND")
        val now = focusNow()
        val request = id()
        if (plan.mode == PlanMode.ROUNDS) {
            c.command(
                request,
                DomainEngine.command(
                    "ReportSubtaskProgress",
                    "reportId" to id(),
                    "subtaskId" to plan.subtaskId,
                    "focusSessionIds" to JSONArray().put(plan.completedSessionIds.last()),
                    "progressBasisPoints" to progress,
                ),
                now,
            )
        } else {
            val entries = JSONArray()
            val habits = JSONArray()
            if (rounds > 0) {
                if (taskId == null) habits.put(JSONObject().put("projectId", projectId).put("rounds", rounds))
                else entries.put(JSONObject().put("reportId", id()).put("projectId", projectId).put("subtaskId", taskId).put("progressBasisPoints", progress).put("rounds", rounds))
            }
            c.report(request, entries, habits, now)
        }
    }

    fun create(title: String, habit: Boolean) = command(
        if (habit) DomainEngine.command("CreateHabitProject", "projectId" to id(), "title" to title, "blueprintId" to NativeBlueprintLibrary.DEFAULT_PROJECT_BLUEPRINT_ID, "targetRounds" to 10)
        else DomainEngine.command("CreateProject", "projectId" to id(), "title" to title, "blueprintId" to NativeBlueprintLibrary.DEFAULT_PROJECT_BLUEPRINT_ID, "subtasks" to JSONArray().put(JSONObject().put("id", id()).put("title", "第一件小事"))),
    )

    override fun restore(root: String, uiRequest: String?) = enqueue("restore", uiRequest) {
        val operation = it.restore(uiRequest ?: id(), root, System.currentTimeMillis())
        try {
            applyRestoredPreferences(checkNotNull(store))
        } catch (error: Exception) {
            throw CommittedStateUnavailable(CommitReceipt(operation.state.token, operation.replayed), error)
        }
        operation
    }

    override fun refreshBackups(uiRequest: String) = backups.refreshBackups(uiRequest)

    override fun refreshWorkspace(uiRequest: String) = enqueue("refresh-workspace", uiRequest) {
        applyRestoredPreferences(checkNotNull(store))
        Operation(it.load())
    }

    fun example() = enqueue("example-import") { c ->
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        require(c.load().domain.json().getJSONArray("projects").length() == 0) { "示例只能载入空的隔离预览" }
        val doc = DomainDocument.parse(context.assets.open("p2-fixture-domain.json").bufferedReader().use { it.readText() })
        val now = System.currentTimeMillis()
        c.importBackup(id(), BackupCodec.read(BackupCodec.write(doc, DomainTime.format(now))), now)
    }

    fun export(uri: Uri) = backups.export(uri)
    fun import(uri: Uri) = backups.import(uri)
    fun confirmImport(confirm: Boolean) = backups.confirmImport(confirm)

    internal fun cloudCapture(account: String): Future<CloudLocal> = cloudBridge.capture(account)
    internal fun cloudAcknowledge(expected: CloudLocal, baseline: CloudBaseline): Future<Unit> = cloudBridge.acknowledge(expected, baseline)
    internal fun cloudApply(
        expected: CloudLocal,
        domain: DomainDocument,
        recovery: RecoveryContext,
        preferences: ClientPreferences,
        baseline: CloudBaseline,
        replacement: Boolean = false,
        preserveRollback: Boolean = replacement,
    ): Future<Unit> = cloudBridge.apply(expected, domain, recovery, preferences, baseline, replacement, preserveRollback)
    internal fun cloudPermission(
        owned: Boolean,
        bound: Boolean = true,
        sharedFocus: Boolean = if (!bound) false else cloudGate.isSharedFocus(),
        sharedOrigin: Boolean = if (!bound || !sharedFocus) false else cloudGate.isSharedOrigin(),
        offlineTemporary: Boolean = if (!bound || !sharedFocus) false else cloudGate.isOfflineTemporary(),
    ): Future<Unit> = cloudBridge.permission(owned, bound, sharedFocus, sharedOrigin, offlineTemporary)

    fun openSystemSettings(intent: Intent) {
        main.post {
            navigation.begin()
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure {
                    runCatching { context.startActivity(platform.settingsIntent("battery").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure {
                            navigation.cancel()
                            android.util.Log.w("BlockcolcP3", "Settings activity unavailable", it)
                        }
                }
        }
    }

    internal fun activityStopped(activity: Activity) {
        if (activity.isChangingConfigurations) return
        val asleep = activity.getSystemService(PowerManager::class.java)?.isInteractive == false
        val locked = activity.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        foreground(false, screenLocked = asleep || locked)
    }

    fun foreground(foreground: Boolean, screenLocked: Boolean = false) {
        val reason = if (foreground) {
            navigation.cancel()
            "app-switch"
        } else navigation.backgroundReason(screenLocked)
        backgroundFocusReason = reason.takeUnless { foreground }
        if (isSharedFocusRouted()) {
            // In shared-focus mode, only the origin device reports focus-integrity excursions.
            if (cloudGate.isSharedOrigin()) {
                NativeCloudController.peek()?.sharedLifecycle(foreground, reason)
            }
        } else {
            enqueue(if (foreground) "RecordFocusForegrounded" else "RecordFocusBackgrounded", lockUi = false, prepareRewardsBefore = false) { c ->
                val now = focusNow()
                val ticket = if (latest.refreshRequired) c.deadline(c.load()) else latest.ticket
                prepareDueRewards(c, ticket, now)
                c.observeLifecycle(foreground, reason, now) { id() }
            }
        }
        actor.execute {
            dailyBackups.foreground(foreground)
            scheduleDaily()
        }
    }

    private fun trace(name: String, begin: Long, state: StoredState, replay: Boolean) {
        android.util.Log.i(
            "BlockcolcP2",
            JSONObject()
                .put("operation", name)
                .put("durationMs", (SystemClock.elapsedRealtimeNanos() - begin) / 1e6)
                .put("revision", state.token.revision)
                .put("generation", state.token.replacementGeneration)
                .put("replayed", replay)
                .toString(),
        )
    }

    /** Test APK callers use this same actor and real Android DB, never another writer. */
    internal fun testOperation(block: (FocusCoordinator) -> Operation): Future<Operation> = testHarness.measuredOperation(null, block)
    internal fun testMeasuredOperation(cost: P2OperationCost?, block: (FocusCoordinator) -> Operation): Future<Operation> = testHarness.measuredOperation(cost, block)
    internal fun testRead(): Future<StoredState> = testHarness.read()
    internal fun testReproject(): Future<Unit> = testHarness.reproject()
    internal fun testCloud(begin: Boolean, reservation: ((String) -> FocusReservation?)? = null): Future<Unit> = testHarness.cloud(begin, reservation)
    internal fun testClientPreferences(begin: Boolean): Future<Unit> = testHarness.clientPreferences(begin)
    internal fun testRecording(clear: Boolean = false): Future<String> = testHarness.recording(clear)
    internal fun testFirstUse(setup: Boolean, tutorial: Boolean): Future<Unit> = testHarness.firstUse(setup, tutorial)
    internal fun testDatabase(begin: Boolean, prepareAssets: Boolean = begin, beforeSwitch: () -> Unit = {}): Future<String> =
        testHarness.database(begin, prepareAssets, beforeSwitch)

    companion object {
        @android.annotation.SuppressLint("StaticFieldLeak") // Only applicationContext is retained, never an Activity.
        @Volatile private var instance: PreviewRuntime? = null
        fun get(context: Context): PreviewRuntime = instance ?: synchronized(this) {
            instance ?: PreviewRuntime(context.applicationContext).also { instance = it }
        }
    }
}
