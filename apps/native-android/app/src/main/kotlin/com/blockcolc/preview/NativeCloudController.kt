package com.blockcolc.preview

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.blockcolc.cloud.AccountPreferenceOutbox
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.cloud.CloudSession
import com.blockcolc.cloud.CloudSessionStorage
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.StrictJson
import org.json.JSONObject
import java.io.File
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

internal enum class CloudAction { SYNC, USE_CLOUD, REPLACE_CLOUD, TAKEOVER, BACKUP, RESTORE, REVOKE_DEVICE }
internal enum class CloudResult { WORKING, COMPLETE, NEEDS_CHOICE, RETRY_PENDING, FAILED }
internal data class CloudReceipt(val action: CloudAction, val result: CloudResult, val error: String? = null)

internal data class CloudView(
    val ready: Boolean = false,
    val requestBusy: Boolean = false,
    val account: JSONObject? = null,
    val error: String? = null,
    val choiceRequired: Boolean = false,
    val conflicts: List<String> = emptyList(),
    val owner: String? = null,
    val owned: Boolean = false,
    val devices: List<JSONObject> = emptyList(),
    val friends: List<JSONObject> = emptyList(),
    val backup: JSONObject? = null,
    val lastSync: Long? = null,
    val accountPending: Boolean = false,
    val receipt: CloudReceipt? = null,
    val friendsError: String? = null,
    val revocationUnconfirmed: Boolean = false,
    val friendOrder: List<String> = emptyList(),
    val syncRetry: CloudSyncRetry = CloudSyncRetry(),
    val duration: BoundConstruction? = null,
    val showFriendHouses: Boolean = true,
) {
    val busy get() = requestBusy || receipt?.result == CloudResult.WORKING
    val syncIssue get() = syncRetry.visibleError
    fun working(action: CloudAction) = receipt?.action == action && receipt.result == CloudResult.WORKING
}

/** State changes upload through one lane. Foreground polls read just the
 * package heads until either side changes its committed facts. */
internal class NativeCloudController private constructor(
    private val context: Context,
    private val runtime: PreviewRuntime,
    private val transport: CloudTransport = CloudTransport(context),
    directory: File = context.noBackupFilesDir,
    preferenceName: String = "cloud-device",
) {
    private val isolatedTransport = preferenceName != "cloud-device"
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "blockcolc-cloud-io") }
    private val storage = CloudSessionStorage(context, directory)
    private val prefs by lazy { context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE) }
    private val accountOutbox by lazy {
        AccountPreferenceOutbox(
            { prefs.getString("pending-account-preferences", null) },
            { wire ->
                prefs.edit().apply {
                    if (wire == null) remove("pending-account-preferences") else putString("pending-account-preferences", wire)
                }.apply()
            },
        )
    }
    private val resourceChoices by lazy {
        CloudResourceChoices(context, if (preferenceName == "cloud-device") "cloud-resource-choice" else "cloud-resource-choice-isolated")
    }
    private val device by lazy {
        prefs.getString("id", null) ?: UUID.randomUUID().toString().also { check(prefs.edit().putString("id", it).commit()) }
    }
    private val listeners = CopyOnWriteArrayList<(CloudView) -> Unit>()
    private val viewGate = Any()
    @Volatile private var value = CloudView()
    private class SignedIn(val session:CloudSession,val weatherScope:Any=Any())
    @Volatile private var signedIn:SignedIn?=null
    private var session:CloudSession?
        get()=signedIn?.session
        set(value){signedIn=value?.let{SignedIn(it)}}
    @Volatile private var execution = 0L
    @Volatile private var started = false
    @Volatile private var foreground = false
    private val localChanges = AtomicLong()
    private var acknowledgedChanges = -1L
    private val focusUploadGate = Any()
    private var focusUpload = 0L
    private var attemptedFocusUpload = 0L
    private var acknowledgedFocusUpload = 0L
    private var remoteHead: JSONObject? = null
    private var focusEditable = false
    private var remotePlanHint: String? = null
    private var delayed: ScheduledFuture<*>? = null
    private var scheduledPoll: ScheduledFuture<*>? = null

    private val serverClock = CloudServerClock(context) { prefs }
    private val assetCache = CloudAssetCache(
        assetsDir = File(directory, "cloud-assets"),
        transport = transport,
        token = { checkNotNull(session).token },
        api = { path, method, body -> api(path, method, body) },
    )
    private val reservations = CloudFocusReservations(
        transport = transport,
        cancelExecutor = worker,
        currentSession = { session },
        currentExecution = { execution },
        ioAllowed = { runtime.cloudIoAllowed(isolatedTransport) },
    )
    private val social = CloudSocialClient(
        transport = transport,
        prefs = { prefs },
        currentSession = { session },
        currentView = { value },
        ioAllowed = { runtime.cloudIoAllowed(isolatedTransport) },
        errorCode = ::errorCode,
        publish = ::publish,
    )
    private val syncEngine = CloudSyncEngine(
        context = context,
        runtime = runtime,
        assetCache = assetCache,
        resourceChoices = { resourceChoices },
        api = ::api,
        fetchHead = ::fetchHead,
        adoptHead = ::adoptHead,
        refreshAccount = ::refreshAccount,
        refreshFriends = social::refreshFriends,
        refreshConstruction = ::refreshConstruction,
        currentSession = { session },
        currentView = { value },
        currentExecution = { execution },
        isFocusEditable = { focusEditable },
        getRemotePlanHint = { remotePlanHint },
        setRemotePlanHint = { remotePlanHint = it },
        publish = ::publish,
        readLocalChanges = localChanges::get,
        startFocusUpload = {
            val focusAtStart = synchronized(focusUploadGate) { focusUpload }
            attemptedFocusUpload = focusAtStart
            focusAtStart
        },
        markSynced = { remote, dirtyAtStart, focusAtStart ->
            remoteHead = remote
            acknowledgedChanges = dirtyAtStart
            synchronized(focusUploadGate) {
                acknowledgedFocusUpload = focusAtStart
                if (!isolatedTransport && focusUpload == focusAtStart) CloudFocusSyncJob.cancel(context)
            }
        },
    )

    // The weather controller gets a process-local scope, never a Blockcolc bearer.
    internal fun weatherScope()=signedIn?.weatherScope
    internal fun requestWeatherToken(scope:Any,request:com.blockcolc.weather.WeatherRequest):String{
        val active=signedIn?.takeIf{it.weatherScope===scope}?:throw com.blockcolc.weather.WeatherTokenFailure.fromCloud("UNAUTHORIZED")
        try{
            val value=transport.text("/v1/weather/token","POST",active.session.token,null,8000,4096,request::bind,request::release)
            if(signedIn!==active)throw com.blockcolc.weather.WeatherTokenFailure.fromCloud("UNAUTHORIZED")
            return value
        }catch(e:CloudFailure){throw com.blockcolc.weather.WeatherTokenFailure.fromCloud(e.code)}
    }

    fun snapshot() = value
    fun subscribe(listener: (CloudView) -> Unit): () -> Unit {
        listeners.add(listener)
        listener(value)
        return { listeners.remove(listener) }
    }

    private fun publish(update: (CloudView) -> CloudView) {
        synchronized(viewGate) {
            val next = update(value)
            val account = next.account?.let(accountOutbox::overlay)
            val accountId = account?.optString("id")
            val order = when {
                accountId == null -> emptyList()
                accountId == value.account?.optString("id") -> next.friendOrder
                else -> social.readFriendOrder(accountId)
            }
            value = next.copy(
                account = account,
                accountPending = account?.optString("id")?.let { accountOutbox.pending(it) != null } ?: false,
                friends = if (account?.optBoolean("friendsEnabled") != true ||
                    accountId != value.account?.optString("id") || next.error == "UNAUTHORIZED") emptyList() else next.friends,
                friendOrder = order,
                showFriendHouses = when {
                    accountId == null -> true
                    accountId == value.account?.optString("id") -> next.showFriendHouses
                    else -> social.readFriendHouses(accountId)
                },
            )
        }
        // A queued server reply must not repaint over a newer local choice.
        notifyView()
    }

    private fun notifyView() {
        main.post {
            val current = value
            listeners.forEach { it(current) }
        }
    }

    fun saveFriendOrder(account: String, ids: List<String>) = social.saveFriendOrder(account, ids)
    fun setShowFriendHouses(account: String, visible: Boolean) = social.setShowFriendHouses(account, visible)

    @Synchronized fun start(syncOnOpen: Boolean = true) {
        if (started || !runtime.cloudIoAllowed(isolatedTransport)) return
        started = true
        worker.execute {
            var loaded = false
            try {
                session = storage.read()
                loaded = true
                if (session != null) serverClock.load()
                if (session == null) runtime.cloudPermission(owned = true, bound = false).get()
                publish { current ->
                    current.copy(
                        ready = true,
                        account = session?.let { login ->
                            JSONObject().put("id", login.account).put("username", login.username)
                        },
                    )
                }
                if (session != null && syncOnOpen) perform(synchronizing = true) { syncEngine.sync() }
            } catch (error: Exception) {
                if (!loaded) synchronized(this@NativeCloudController) { started = false }
                failure(error, synchronizing = true)
            }
        }
    }

    @Synchronized fun changed() {
        if (!started || session == null) return
        localChanges.incrementAndGet()
        delayed?.cancel(false)
        delayed = worker.schedule({
            if (session == null) return@schedule
            val newFocusTransition = synchronized(focusUploadGate) { focusUpload != attemptedFocusUpload }
            if (localChanges.get() != acknowledgedChanges && (value.syncRetry.failures == 0 || newFocusTransition)) {
                perform(false, synchronizing = true) { syncEngine.sync(header = remoteHead, profile = false) }
            }
        }, 150, TimeUnit.MILLISECONDS)
    }

    internal fun focusChanged() {
        synchronized(focusUploadGate) {
            focusUpload++
            CloudFocusSyncJob.enqueue(context)
        }
        start()
        changed()
    }

    internal fun flushPendingFocus(done: (Boolean) -> Unit) {
        start(syncOnOpen = false)
        worker.execute {
            var complete = session == null
            if (!complete) perform(false, synchronizing = true) {
                syncEngine.sync(profile = false)
                complete = synchronized(focusUploadGate) { focusUpload == acknowledgedFocusUpload }
            }
            val retry = !complete && value.error != "UNAUTHORIZED"
            main.post { done(retry) }
        }
    }

    fun foreground(active: Boolean) {
        val previous = foreground
        foreground = active
        if (active == previous || !started) return
        worker.execute {
            if (!foreground) scheduleNextPoll()
            else if (session != null && scheduledPoll == null && !value.working(CloudAction.SYNC)) {
                perform(false, synchronizing = true) { poll() }
            }
        }
    }

    // Worker-owned so the countdown and the actual retry use the same deadline.
    private fun scheduleNextPoll() {
        scheduledPoll?.cancel(false)
        scheduledPoll = null
        val due = if (foreground && session != null && !worker.isShutdown) SystemClock.elapsedRealtime() + CLOUD_SYNC_INTERVAL_MS else null
        if (due != null) scheduledPoll = worker.schedule({
            scheduledPoll = null
            if (foreground && session != null && !value.working(CloudAction.SYNC)) {
                perform(false, synchronizing = true) { poll() }
            }
        }, (due - SystemClock.elapsedRealtime()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
        if (value.syncRetry.failures > 0) publish { current ->
            current.copy(syncRetry = current.syncRetry.copy(nextAt = due, inFlight = false))
        }
    }

    fun focusNow(): Long? = serverClock.now(session != null)

    private fun fetchHead(): JSONObject {
        val sent = SystemClock.elapsedRealtime()
        val state = api("sync/head", timeoutMillis = 8000)
        serverClock.record(state.getLong("serverTime"), (sent + SystemClock.elapsedRealtime()) / 2)
        return state
    }

    private fun poll() {
        val head = fetchHead()
        val known = remoteHead
        val same = known != null && known.optString("epoch") == head.optString("epoch") &&
            known.optLong("revision") == head.optLong("revision") &&
            syncEngine.packageHeads(known) == syncEngine.packageHeads(head) &&
            known.getJSONObject("execution").optLong("generation") == head.getJSONObject("execution").optLong("generation") &&
            known.optBoolean("focusLocked") == head.optBoolean("focusLocked")
        if (same && localChanges.get() == acknowledgedChanges) {
            remoteHead = head
            if (value.syncRetry.failures > 0) publish { current ->
                current.copy(
                    syncRetry = CloudSyncRetry(),
                    lastSync = System.currentTimeMillis(),
                    error = current.error.takeUnless { it == current.syncRetry.lastError },
                )
            }
        } else {
            syncEngine.sync(header = head, profile = false)
        }
    }

    private fun api(path: String, method: String = "GET", body: JSONObject? = null, timeoutMillis: Long? = null): JSONObject {
        check(runtime.cloudIoAllowed(isolatedTransport)) { "TEST_WORKSPACE" }
        val wire = body?.let(StrictJson::render)
        return if (timeoutMillis == null) transport.request("/v1/$path", method, session?.token, wire)
        else transport.request("/v1/$path", method, session?.token, wire, timeoutMillis)
    }

    internal fun focusReservation(request: String): FocusReservation? = reservations.create(request)
    internal fun warmFocusConnection() = reservations.warmConnection()

    private fun errorCode(error: Throwable): String {
        val causes = generateSequence(error) { it.cause }.toList()
        return causes.filterIsInstance<CloudFailure>().firstOrNull()?.code ?: when {
            causes.any { it is SocketTimeoutException } -> "REQUEST_TIMEOUT"
            causes.any { it is SSLException } -> "TLS_UNAVAILABLE"
            causes.any { it is OutOfMemoryError } -> "CLOUD_DEVICE_MEMORY_LIMIT"
            else -> causes.last().message?.takeIf {
                it in setOf("LOCAL_CHANGED", "WORKSPACE_CHANGED", "TEST_WORKSPACE", "CLOUD_ASSET_DIGEST", "CLOUD_RESPONSE_TOO_LARGE")
            } ?: "NETWORK_UNAVAILABLE"
        }
    }

    private fun failure(error: Throwable, action: CloudAction? = null, synchronizing: Boolean = action == CloudAction.SYNC) {
        val code = errorCode(error)
        val cloud = generateSequence(error) { it.cause }.filterIsInstance<CloudFailure>().firstOrNull()
        android.util.Log.w("BlockcolcCloud", "Request failed: " + error.javaClass.simpleName)
        val revoked = code == "UNAUTHORIZED"
        if (revoked && session != null) runCatching { runtime.cloudPermission(false).get() }
        val keys = cloud?.details?.optJSONArray("keys")?.let { a -> List(a.length()) { a.optString(it) }.filter(String::isNotEmpty) }.orEmpty()
        val choice = action in setOf(CloudAction.REPLACE_CLOUD, CloudAction.RESTORE) &&
            code in setOf("EXECUTION_CHANGED", "SYNC_CONFLICT", "WORKSPACE_REPLACED")
        publish { current ->
            val result = when {
                choice -> CloudResult.NEEDS_CHOICE
                code == "LOCAL_CHANGED" -> CloudResult.RETRY_PENDING
                else -> CloudResult.FAILED
            }
            current.copy(
                ready = true,
                requestBusy = false,
                owned = if (revoked) false else current.owned,
                duration = if (revoked) null else current.duration,
                error = code,
                conflicts = if (choice) keys else current.conflicts,
                choiceRequired = current.choiceRequired || choice,
                receipt = action?.let { CloudReceipt(it, result, code) } ?: current.receipt,
                syncRetry = if (synchronizing && session != null && code != "LOCAL_CHANGED") current.syncRetry.failed(code) else current.syncRetry,
            )
        }
    }

    private fun perform(showBusy: Boolean = true, synchronizing: Boolean = false, work: () -> Unit) {
        if (!runtime.cloudIoAllowed(isolatedTransport)) {
            if (synchronizing) scheduleNextPoll()
            return
        }
        if (showBusy) publish { it.copy(requestBusy = true, error = null) }
        if (synchronizing && value.syncRetry.failures > 0) publish { it.copy(syncRetry = it.syncRetry.copy(nextAt = null, inFlight = true)) }
        try {
            work()
        } catch (error: Exception) {
            failure(error, synchronizing = synchronizing)
        } catch (error: OutOfMemoryError) {
            failure(error, synchronizing = synchronizing)
        } finally {
            if (showBusy) publish { it.copy(requestBusy = false) }
            if (synchronizing) scheduleNextPoll()
        }
    }

    private fun runAction(action: CloudAction, work: () -> CloudResult) {
        synchronized(viewGate) {
            if (value.busy || action == CloudAction.SYNC && value.syncRetry.inFlight) return
            value = value.copy(receipt = CloudReceipt(action, CloudResult.WORKING), error = null)
        }
        notifyView()
        worker.execute {
            try {
                if (!runtime.cloudIoAllowed(isolatedTransport)) throw CloudFailure("TEST_WORKSPACE")
                if (session == null) throw CloudFailure("UNAUTHORIZED")
                publish { it.copy(error = null) }
                val result = work()
                publish { it.copy(receipt = CloudReceipt(action, result, it.error)) }
            } catch (error: Exception) {
                failure(error, action)
                if (value.receipt?.result == CloudResult.RETRY_PENDING) changed()
            } catch (error: OutOfMemoryError) {
                failure(error, action)
            } finally {
                if (action == CloudAction.SYNC) scheduleNextPoll()
            }
        }
    }

    fun login(username: String, password: String, register: Boolean) = worker.execute {
        perform(synchronizing = true) {
            val input = JSONObject()
                .put("username", username.trim())
                .put("password", password)
                .put("deviceId", device)
                .put("deviceName", Build.MODEL.take(64))
            if (register) input.put("name", username.trim()).put("timeZone", java.util.TimeZone.getDefault().id)
            val response = transport.request(if (register) "/v1/register" else "/v1/login", "POST", body = StrictJson.render(input))
            val account = response.getJSONObject("account")
            val saved = CloudSession(response.getString("token"), account.getString("id"), account.getString("username"), device)
            // Persist the fence before a logged-in UI or receiver can proceed.
            val previous = session
            val previousOwned = value.owned
            try {
                runtime.cloudPermission(owned = false).get()
                storage.write(saved)
                resetSyncState()
                session = saved
            } catch (error: Exception) {
                runCatching { storage.write(previous) }
                runtime.cloudPermission(previousOwned, bound = previous != null).get()
                throw CloudFailure("LOCAL_CREDENTIALS_UNAVAILABLE")
            }
            publish { CloudView(ready = true, requestBusy = true, account = account) }
            syncEngine.sync()
        }
    }

    fun logout() = worker.execute {
        perform {
            // Pending preferences are already persisted per-account. Do not let a
            // failed flush or server revocation keep syncing on a signed-out device.
            val revoked = signOutCloudDevice(session?.token, detach = {
                storage.write(null)
                session = null
                publish { CloudView(ready = true) }
                resetSyncState()
                runtime.cloudPermission(owned = true, bound = false).get()
            }) { token ->
                check(runtime.cloudIoAllowed(isolatedTransport))
                transport.request("/v1/logout", "POST", token, "{}", timeoutMillis = 8000)
            }
            if (!revoked) publish { it.copy(revocationUnconfirmed = true) }
        }
    }

    private fun resetSyncState() {
        execution = 0
        remoteHead = null
        serverClock.clear()
        acknowledgedChanges = -1L
        remotePlanHint = null
        focusEditable = false
        synchronized(this) {
            delayed?.cancel(false)
            delayed = null
        }
        scheduledPoll?.cancel(false)
        scheduledPoll = null
        synchronized(focusUploadGate) {
            attemptedFocusUpload = focusUpload
            acknowledgedFocusUpload = focusUpload
            if (!isolatedTransport) CloudFocusSyncJob.cancel(context)
        }
    }

    fun refresh() {
        publish { it.copy(syncRetry = it.syncRetry.copy(ignored = false)) }
        runAction(CloudAction.SYNC) { syncEngine.sync() }
    }

    fun ignoreSyncIssue() {
        publish { it.copy(syncRetry = it.syncRetry.copy(ignored = true)) }
    }

    fun choose(strategy: String) {
        val action = when (strategy) {
            "cloud" -> CloudAction.USE_CLOUD
            "local" -> CloudAction.REPLACE_CLOUD
            else -> error("Unknown sync strategy")
        }
        runAction(action) { syncEngine.sync(strategy) }
    }

    private fun refreshConstruction(login:CloudSession, epoch:String, database:String) {
        val scope = signedIn?.takeIf { it.session === login } ?: return
        val world = runtime.committedWorld?.identity?.takeIf { it.database == database } ?: return
        val generation = world.replacementGeneration
        fun current():Boolean = signedIn === scope && remoteHead?.optString("epoch") == epoch &&
            runtime.cloudIoAllowed(isolatedTransport) && runtime.committedWorld?.identity?.let {
                it.database == database && it.replacementGeneration == generation
            } == true
        // A catalog check can be expensive. Never hold up the domain writer,
        // execution claim or cloud sync completion on an optional projection.
        worker.execute {
            if (!current()) return@execute
            val prior = value.duration?.snapshot
            val next = try {
                val raw = transport.text("/v1/duration-construction","GET",login.token,null,8000,65536)
                DurationConstruction.read(raw,login.account,epoch,prior)
            } catch (failure:CloudFailure) {
                if (!failure.code.startsWith("DURATION_") && failure.code !in setOf("UNAUTHORIZED","NOT_FOUND")) return@execute
                null
            } catch (_:java.io.IOException) {
                return@execute // a transient outage must not clear an already verified same-owner display
            } catch (_:Exception) { null }
            if (current()) publish { view ->
                view.copy(duration=next?.takeIf { it.account == view.account?.optString("id") }
                    ?.let { BoundConstruction(it,database,generation) })
            }
        }
    }

    private fun adoptHead(remote: JSONObject) {
        val control = remote.getJSONObject("execution")
        val owner = control.opt("owner") as? String
        val owned = owner == session?.device
        val editable = owned
        if (remoteHead == null || editable != focusEditable || control.getLong("generation") != execution) {
            runtime.cloudPermission(editable).get()
        }
        focusEditable = editable
        execution = control.getLong("generation")
        publish { view -> view.copy(owner = owner, owned = owned, backup = remote.optJSONObject("backup"),
            duration = view.duration?.takeIf { it.snapshot.epoch == remote.optString("epoch") && it.snapshot.account == session?.account }) }
    }

    fun takeover() = runAction(CloudAction.TAKEOVER) {
        val head = fetchHead()
        adoptHead(head)
        val claim = api("execution/claim", "POST", JSONObject().put("generation", execution).put("takeover", true))
        execution = claim.getLong("generation")
        remoteHead = null
        focusEditable = true
        runtime.cloudPermission(true).get()
        publish { it.copy(owned = true, owner = device, choiceRequired = false, conflicts = emptyList()) }
        syncEngine.sync("cloud", takeover = true)
    }

    internal val community get()=social
    fun refreshFriends() = social.refreshFriends()

    suspend fun friendHistory(account: String, friend: String): JSONObject = social.friendHistory(account, friend)

    internal suspend fun integrations(
        account: String,
        method: String = "GET",
        input: JSONObject? = null,
        deleteId: String? = null,
    ): JSONObject = social.integrations(account, method, input, deleteId)

    private fun refreshAccount(): JSONObject {
        val login = checkNotNull(session)
        val choice = accountOutbox.pending(login.account)
        val updated = if (choice == null) api("account", timeoutMillis = 15000)
        else api("account", "PATCH", JSONObject(choice.change), timeoutMillis = 15000).also { accountOutbox.acknowledge(choice) }
        val local = accountOutbox.overlay(updated)
        publish { it.copy(account = local) }
        return local
    }

    fun account(change: JSONObject, expectedAccount: String? = session?.account) {
        val account = expectedAccount ?: return
        if (!runtime.cloudIoAllowed(isolatedTransport) || session?.account != account || change.length() == 0) return
        accountOutbox.stage(account, change)
        publish { it }
        worker.execute {
            perform(false) {
                if (session?.account == account) {
                    refreshAccount()
                    social.refreshFriends()
                }
            }
        }
    }

    fun invite(code: String) = worker.execute {
        perform {
            api("friends/invite", "POST", JSONObject().put("code", code.trim().uppercase()))
            social.refreshChangedFriends()
        }
    }

    fun respond(id: String, action: String) = worker.execute {
        perform {
            api("friends/respond", "POST", JSONObject().put("id", id).put("action", action))
            social.refreshChangedFriends()
        }
    }

    fun sharing(id: String, policy: JSONObject?) = worker.execute {
        perform {
            api("friends/sharing", "POST", JSONObject().put("id", id).put("sharing", policy ?: JSONObject.NULL))
            social.refreshChangedFriends()
        }
    }

    fun revokeDevice(id: String) = runAction(CloudAction.REVOKE_DEVICE) {
        api("devices/revoke", "POST", JSONObject().put("id", id))
        syncEngine.sync()
    }

    fun captureBackup() = runAction(CloudAction.BACKUP) {
        when (val synced = syncEngine.sync()) {
            CloudResult.COMPLETE -> {
                api("backup/capture", "POST", JSONObject())
                syncEngine.sync()
            }
            CloudResult.RETRY_PENDING -> throw CloudFailure("BACKUP_NOT_SYNCED")
            else -> synced
        }
    }

    fun restoreBackup() = runAction(CloudAction.RESTORE) {
        val head = fetchHead()
        api("backup/restore", "POST", JSONObject().put("revision", head.getLong("revision")).put("requestId", UUID.randomUUID().toString()))
        syncEngine.sync("cloud")
    }

    fun changePassword(account: String, current: String, next: String, onResult: (String?) -> Unit) = worker.execute {
        val code = try {
            if (session?.account != account) throw CloudFailure("UNAUTHORIZED")
            val response = api("password", "POST", JSONObject().put("currentPassword", current).put("password", next))
            check(response.optBoolean("ok"))
            null
        } catch (error: Exception) {
            val cloud = error as? CloudFailure
            if (cloud?.code == "UNAUTHORIZED" && session?.account == account) failure(cloud)
            cloud?.code ?: "NETWORK_UNAVAILABLE"
        }
        main.post { onResult(code) }
    }

    internal fun testClose() {
        check(BuildConfig.NATIVE_DIAGNOSTICS || BuildConfig.NATIVE_PAGES_TEST)
        synchronized(this) {
            started = false
            worker.shutdownNow()
            social.shutdownNow()
            reservations.shutdownNow()
        }
        worker.awaitTermination(5, TimeUnit.SECONDS)
        social.awaitTermination(5)
        reservations.awaitTermination(5)
    }

    companion object {
        @Volatile private var instance: NativeCloudController? = null
        fun get(context: Context, runtime: PreviewRuntime): NativeCloudController = instance ?: synchronized(this) {
            instance ?: NativeCloudController(context.applicationContext, runtime).also { instance = it }
        }
        fun peek() = instance
        @Synchronized internal fun installPageTestController(context: Context, controller: NativeCloudController?) {
            check(BuildConfig.NATIVE_PAGES_TEST && context.packageName == "com.blockcolc.preview.pages")
            if (controller != null) check(instance == null && controller.isolatedTransport)
            instance = controller
        }
        internal fun isolated(context: Context, runtime: PreviewRuntime, transport: CloudTransport, directory: File): NativeCloudController {
            check(BuildConfig.NATIVE_DIAGNOSTICS || BuildConfig.NATIVE_PAGES_TEST)
            require(directory.parentFile == context.noBackupFilesDir && directory.name.startsWith("cloud-test-"))
            check(directory.mkdir())
            return NativeCloudController(context.applicationContext, runtime, transport, directory, "cloud-device-isolated")
        }
    }
}
