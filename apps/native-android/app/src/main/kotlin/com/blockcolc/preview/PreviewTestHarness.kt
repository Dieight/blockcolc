package com.blockcolc.preview

import android.content.Context
import android.content.SharedPreferences
import com.blockcolc.focus.FocusCoordinator
import com.blockcolc.focus.Operation
import com.blockcolc.presentation.AchievementAttention
import com.blockcolc.presentation.AchievementReceipts
import com.blockcolc.presentation.PreferencesController
import com.blockcolc.storage.StoredState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/** Actor-confined diagnostic/instrumentation isolation harness (guarded by BuildConfig.NATIVE_DIAGNOSTICS). */
internal class PreviewTestHarness(
    private val context: Context,
    private val actor: ExecutorService,
    private val prefs: SharedPreferences,
    private val deviceCloudGate: CloudExecutionGate,
    private val nextId: () -> String,
    private val getRecordingTest: () -> Boolean,
    private val setRecordingTest: (Boolean) -> Unit,
    private val setCloudTesting: (Boolean) -> Unit,
    private val setCloudGate: (CloudExecutionGate) -> Unit,
    private val getClientPreferences: () -> PreferencesController,
    private val setClientPreferences: (PreferencesController) -> Unit,
    private val getPresentation: () -> PresentationContext,
    private val setPresentation: (PresentationContext) -> Unit,
    private val getUiPrefs: () -> SharedPreferences,
    private val setSetupFinished: (Boolean) -> Unit,
    private val openCoordinator: (prepareAssets: Boolean, forceDailyPool: Boolean) -> FocusCoordinator,
    private val markInitialized: () -> Unit,
    private val committedEvents: (Operation) -> Unit,
    private val adopt: (StoredState, List<String>, Boolean) -> Unit,
    private val currentLatest: () -> PreviewSnapshot,
    private val publish: (PreviewSnapshot) -> Unit,
    private val hasPendingImport: () -> Boolean,
    private val discardPendingImport: () -> Unit,
    private val resetBeforeSwitch: () -> Unit,
) {
    internal data class PresentationContext(
        val celebrations: NativeCelebrations,
        val receipts: AchievementReceipts,
        val attention: AchievementAttention,
        val firstUse: SharedPreferences,
        val setupFinished: Boolean,
    )

    private var realPresentation: PresentationContext? = null
    private var testPreferences: Pair<PreferencesController, File>? = null
    private var testFocusReservation: ((String) -> FocusReservation?)? = null
    private val testJournal = JSONArray()

    fun isIsolatedFirstUse(): Boolean =
        realPresentation != null && getUiPrefs() !== realPresentation!!.firstUse

    fun reservationFor(request: String): FocusReservation? = testFocusReservation?.invoke(request)

    fun record(result: Operation) {
        if (getRecordingTest()) {
            require(testJournal.length() < 1000)
            testJournal.put(
                JSONObject()
                    .put("commands", JSONArray(result.journal.map { JSONObject().put("command", JSONObject(it.command)).put("now", it.now) }))
                    .put("events", JSONArray(result.events.map { JSONObject(it) }))
                    .put("after", result.state.domain.canonical)
                    .put("replayed", result.replayed),
            )
        }
    }

    fun isolatePresentation(database: String) {
        if (realPresentation != null) return
        realPresentation = getPresentation()
        val directory = File(context.filesDir, "presentation-$database")
        check(directory.isDirectory || directory.mkdir())
        setPresentation(
            PresentationContext(
                celebrations = NativeCelebrations(),
                receipts = AchievementReceipts(AndroidAchievementReceiptStorage(directory)),
                attention = AchievementAttention(AndroidAchievementReceiptStorage.attention(directory)),
                firstUse = context.getSharedPreferences("native-ui-$database", Context.MODE_PRIVATE),
                setupFinished = false,
            ),
        )
    }

    private fun restorePresentation() {
        realPresentation?.let {
            setPresentation(it)
            realPresentation = null
        }
    }

    fun measuredOperation(cost: P2OperationCost?, block: (FocusCoordinator) -> Operation): Future<Operation> {
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        return actor.submit<Operation> {
            P2OperationCost.collect(cost) {
                cost?.mark("actorStartedNs")
                val result = P2OperationCost.section("coordinator") { block(openCoordinator(true, true)) }
                cost?.mark("coordinatorReturnedNs")
                markInitialized()
                committedEvents(result)
                P2OperationCost.section("host-adoption") { adopt(result.state, result.events + result.signals, true) }
                cost?.mark("adoptedNs")
                P2OperationCost.section("test-journal") { record(result) }
                cost?.mark("actorFinishedNs")
                result
            }
        }
    }

    fun read(): Future<StoredState> {
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        return actor.submit<StoredState> { openCoordinator(false, false).load() }
    }

    fun reproject(): Future<Unit> {
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        return actor.submit<Unit> {
            adopt(openCoordinator(false, false).load(), emptyList(), true)
            Unit
        }
    }

    fun cloud(begin: Boolean, reservation: ((String) -> FocusReservation?)? = null): Future<Unit> {
        check(BuildConfig.NATIVE_DIAGNOSTICS || BuildConfig.NATIVE_PAGES_TEST)
        return actor.submit<Unit> {
            if (BuildConfig.NATIVE_PAGES_TEST && begin) setRecordingTest(true)
            check(getRecordingTest())
            testFocusReservation = reservation.takeIf { begin }
            setCloudTesting(begin)
            setCloudGate(if (begin) CloudExecutionGate(context, "cloud-execution-isolated") else deviceCloudGate)
            if (BuildConfig.NATIVE_PAGES_TEST && !begin) setRecordingTest(false)
            Unit
        }
    }

    fun clientPreferences(begin: Boolean): Future<Unit> {
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        return actor.submit<Unit> {
            if (begin) {
                check(testPreferences == null)
                check(getRecordingTest()) { "Preferences may only be isolated after the test DB is selected" }
                val directory = File(context.filesDir, "p3-ui-${nextId()}")
                check(directory.mkdir())
                testPreferences = getClientPreferences() to directory
                setClientPreferences(PreferencesController(AndroidPreferencesStorage(context, directory)))
            } else {
                val prior = checkNotNull(testPreferences)
                setClientPreferences(prior.first)
                check(prior.second.parentFile == context.filesDir && prior.second.name.startsWith("p3-ui-"))
                check(prior.second.deleteRecursively())
                testPreferences = null
            }
            val saved = getClientPreferences().load()
            publish(currentLatest().copy(preferences = saved.value, preferencesReadFailed = saved.readFailed))
        }
    }

    fun recording(clear: Boolean = false): Future<String> {
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        return actor.submit<String> {
            if (clear) {
                while (testJournal.length() > 0) testJournal.remove(testJournal.length() - 1)
                setRecordingTest(true)
            }
            testJournal.toString()
        }
    }

    fun firstUse(setup: Boolean, tutorial: Boolean): Future<Unit> {
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        return actor.submit<Unit> {
            check(getRecordingTest() && isIsolatedFirstUse())
            check(getUiPrefs().edit().putBoolean("setupRequired", setup).putBoolean("tutorialPending", tutorial).commit())
            setSetupFinished(false)
            adopt(openCoordinator(false, false).load(), emptyList(), true)
        }
    }

    fun database(begin: Boolean, prepareAssets: Boolean = begin, beforeSwitch: () -> Unit = {}): Future<String> {
        check(BuildConfig.NATIVE_DIAGNOSTICS)
        return actor.submit<String> {
            if (begin) check(!hasPendingImport()) { "Cancel the pending import before test isolation" }
            else discardPendingImport()
            beforeSwitch()
            resetBeforeSwitch()
            val current = prefs.getString("database", "p2-state.db")!!
            val next = if (begin) {
                require(prefs.getString("beforeTest", null) == null) { "Previous P2 test storage must be restored first" }
                val name = "p2-device-${nextId()}.db"
                check(prefs.edit().putString("beforeTest", current).putString("database", name).commit())
                name
            } else {
                val original = prefs.getString("beforeTest", null) ?: throw IllegalStateException("No test database to restore")
                check(prefs.edit().putString("database", original).remove("beforeTest").commit())
                original
            }
            val c = openCoordinator(prepareAssets, begin && prepareAssets)
            markInitialized()
            if (!begin) restorePresentation()
            adopt(c.load(), emptyList(), begin)
            next
        }
    }
}
