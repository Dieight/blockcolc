package com.blockcolc.preview

import android.content.Context
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.cloud.CloudSession
import com.blockcolc.domain.StrictJson
import com.blockcolc.presentation.ClientPreferences
import com.blockcolc.preview.resources.NativeResourceController
import com.blockcolc.storage.CloudBaseline
import com.blockcolc.storage.CloudPackageHead
import com.blockcolc.storage.CloudWorkspace
import com.blockcolc.storage.ContinuationGrant
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Pure worker-lane workspace sync protocol engine (v2 package delta/commit/replace). */
internal class CloudSyncEngine(
    private val context: Context,
    private val runtime: PreviewRuntime,
    private val assetCache: CloudAssetCache,
    private val progress: CloudSyncTracker,
    private val resourceChoices: () -> CloudResourceChoices,
    private val api: (path: String, method: String, body: JSONObject?, timeoutMillis: Long?) -> JSONObject,
    private val fetchHead: () -> JSONObject,
    private val adoptHead: (JSONObject) -> Unit,
    private val refreshAccount: () -> JSONObject,
    private val refreshFriends: () -> Unit,
    private val currentSession: () -> CloudSession?,
    private val currentView: () -> CloudView,
    private val currentExecution: () -> Long,
    private val isFocusEditable: () -> Boolean,
    private val getRemotePlanHint: () -> String?,
    private val setRemotePlanHint: (String?) -> Unit,
    private val publish: ((CloudView) -> CloudView) -> Unit,
    private val readLocalChanges: () -> Long,
    private val startFocusUpload: () -> Long,
    private val markSynced: (remote: JSONObject, dirtyAtStart: Long, focusAtStart: Long) -> Unit,
    private val refreshConstruction: (CloudSession, String, String, Boolean) -> Unit = { _, _, _, _ -> },
) {
    fun packageHeads(state: JSONObject) = CloudPackageHead.readAll(state.getJSONObject("packages"))

    private fun localEntries(local: CloudLocal): CloudWorkspace {
        val facts = CloudWorkspace.split(local.domain)
        val recovery = JSONObject(local.recovery.canonical())
        val plan = JSONObject().put("plan", recovery.get("plan")).put("automaticEnabled", local.recovery.automatic != null)
        val planWire = if (!isFocusEditable()) getRemotePlanHint() ?: StrictJson.render(plan) else StrictJson.render(plan)
        val preferences = JSONObject(local.preferences.canonical())
        resourceChoices().read()?.let { preferences.put("resourceSelection", it) }
        // Keep the preview usable with older versions of the cloud service.
        if (local.preferences.lightingQuality == "paper") preferences.put("lightingQuality", "performance")
        return facts.copy(entries = facts.entries + ("@preferences" to StrictJson.render(preferences)) + ("@plan" to planWire))
    }

    private fun applyEntries(target: MutableMap<String, String>, updates: JSONObject) {
        for (key in updates.keys()) {
            if (updates.isNull(key)) target.remove(key) else target[key] = updates.getString(key)
        }
    }

    private fun applyDelta(target: MutableMap<String, String>, received: JSONObject) {
        val delta = received.optJSONObject("delta") ?: return
        for (name in delta.keys()) {
            val update = delta.getJSONObject(name)
            if (update.getBoolean("snapshot")) target.keys.removeAll { CloudWorkspace.packageOf(it) == name }
            applyEntries(target, update.getJSONObject("entries"))
        }
    }

    private fun hashEntries(entries: Map<String, String>): Map<String, String> {
        var done = 0
        progress.stage(SyncStage.VERIFYING, done, entries.size)
        return entries.mapValues { (_, wire) ->
            val hash = StrictJson.sha(wire)
            done++
            if (done % 32 == 0 || done == entries.size) progress.stage(SyncStage.VERIFYING, done, entries.size)
            hash
        }
    }

    fun sync(
        strategy: String? = null,
        takeover: Boolean = false,
        header: JSONObject? = null,
        profile: Boolean = true,
        acceptCloudLayout: Boolean = false,
    ): CloudResult = progress.track {
        require(!acceptCloudLayout || strategy == "cloud" && !takeover)
        synchronize(strategy, takeover, header, profile, acceptCloudLayout)
    }

    private fun synchronize(
        strategy: String?, takeover: Boolean, header: JSONObject?, profile: Boolean, acceptCloudLayout: Boolean,
    ): CloudResult {
        val login = currentSession() ?: throw CloudFailure("UNAUTHORIZED")
        val dirtyAtStart = readLocalChanges()
        val focusAtStart = startFocusUpload()
        val account = if (profile || currentView().account?.has("friendsEnabled") != true) refreshAccount() else currentView().account
        if (profile) {
            val devices = api("devices", "GET", null, 8000).getJSONArray("devices")
            publish { it.copy(devices = List(devices.length()) { index -> devices.getJSONObject(index) }) }
        }
        var status = header ?: fetchHead()
        adoptHead(status)
        val sharedFocus = status.optInt("sharedFocusVersion") == 1
        if (!sharedFocus && status.optBoolean("claimable")) {
            api("execution/claim", "POST", JSONObject().put("generation", currentExecution()), null)
            status = fetchHead()
            adoptHead(status)
        }
        progress.stage(SyncStage.PREPARING)
        val local = runtime.cloudCapture(login.account).get()
        val fullLocal = localEntries(local)
        val sandboxSupported = status.optInt("settlementSandboxVersion") == 2
        val encoded = if (sandboxSupported) fullLocal else CloudSettlementWire.forCloud(fullLocal)
        var sandboxLocalOnly = fullLocal !== encoded
        publish { it.copy(sandboxLocalOnly = sandboxLocalOnly) }
        val previous = local.baseline
        val epoch = status.getString("epoch")
        val reset = previous != null && previous.epoch != epoch
        val knownEpoch = previous?.epoch
        val known = JSONObject(previous?.packages.orEmpty().mapValues { it.value.json() })
        val incoming = encoded.entries.toMutableMap()
        val rawChanges = if (strategy == "cloud" || reset) emptyList() else {
            CloudWorkspace.changes(encoded.entries, previous?.hashes.orEmpty())
        }
        val changes = filterSharedFocusChanges(
            rawChanges = rawChanges,
            sharedFocus = sharedFocus,
            hasActivePlan = currentView().sharedFocus?.isActivePlan == true,
        )
        var preserveLocal = reset || strategy == "cloud"
        var remote: JSONObject
        if (strategy == "local" && status.getLong("revision") != 0L) {
            if (!sharedFocus && !currentView().owned) throw CloudFailure("EXECUTION_CHANGED")
            assetCache.upload(encoded.assets)
            val replaceBody = JSONObject()
                .put("revision", status.getLong("revision"))
                .put("entries", JSONObject(encoded.entries))
                .put("requestId", UUID.randomUUID().toString())
            if (!sharedFocus) replaceBody.put("execution", currentExecution())
            api("workspace/replace", "POST", replaceBody, null)
            remote = api("sync/pull", "POST", JSONObject().put("known", JSONObject()), null)
        } else if (changes.isNotEmpty()) {
            val wantedAssets = CloudAssetCache.requiredAssets(changes)
            assetCache.upload(encoded.assets.filterKeys { it in wantedAssets })
            val request = JSONObject()
                .put("epoch", epoch)
                .put("execution", currentExecution())
                .put("knownEpoch", knownEpoch ?: JSONObject.NULL)
                .put("known", known)
                .put("changes", JSONArray(changes))
            request.put("requestId", StrictJson.sha(StrictJson.render(request)))
            val receipt = api("sync/commit", "POST", request, null)
            val winners = receipt.getJSONObject("winners")
            preserveLocal = preserveLocal || winners.length() > 0
            applyEntries(incoming, winners)
            remote = receipt.getJSONObject("state")
        } else {
            remote = if (!reset && strategy != "cloud" && previous?.packages == packageHeads(status)) status else {
                api(
                    "sync/pull",
                    "POST",
                    JSONObject()
                        .put("epoch", if (strategy == "cloud") JSONObject.NULL else knownEpoch ?: JSONObject.NULL)
                        .put("known", known),
                    null,
                )
            }
        }
        applyDelta(incoming, remote)
        var hashes = hashEntries(incoming)
        if (!CloudWorkspace.matchesPackages(hashes, packageHeads(remote))) {
            remote = api("sync/pull", "POST", JSONObject().put("known", JSONObject()), null)
            incoming.clear()
            applyDelta(incoming, remote)
            hashes = hashEntries(incoming)
            if (!CloudWorkspace.matchesPackages(hashes, packageHeads(remote))) throw CloudFailure("CLOUD_PACKAGE_DIGEST")
            preserveLocal = true
        }
        if (incoming.isEmpty()) throw CloudFailure("CLOUD_EMPTY")
        if ((remote.optInt("settlementSandboxVersion") == 2) != sandboxSupported) {
            throw CloudFailure("CLOUD_SANDBOX_MODE_CHANGED")
        }

        adoptHead(remote)
        setRemotePlanHint(incoming["@plan"])
        val baseline = CloudBaseline(
            login.account,
            remote.getString("epoch"),
            remote.getLong("revision"),
            hashes,
            currentExecution(),
            packageHeads(remote),
        )
        if (incoming != encoded.entries || takeover) {
            progress.stage(SyncStage.ASSEMBLING)
            val localApplyEntries = if (sandboxSupported) incoming else
                CloudSettlementWire.forLocalApply(incoming, fullLocal.entries, acceptCloudLayout)
            sandboxLocalOnly = sandboxLocalOnly && localApplyEntries !== incoming
            val document = CloudWorkspace.joinWithAssetProgress(localApplyEntries) { key, completed, total ->
                assetCache.download(key, completed, total).also {
                    if (completed + 1 == total) progress.stage(SyncStage.ASSEMBLING)
                }
            }
            var recovery = CloudWorkspace.recovery(incoming, document)
            val replaced = previous != null && previous.epoch != baseline.epoch
            val targetGeneration = if (replaced) Math.addExact(local.token.replacementGeneration, 1) else local.token.replacementGeneration
            val keepsLocalAlerts = if (sharedFocus) {
                currentView().sharedFocus?.isOrigin(login.device) == true
            } else currentView().owned
            if (keepsLocalAlerts) {
                val old = local.recovery.automatic?.takeIf { !replaced && local.recovery.plan == recovery.plan }
                val plan = recovery.plan
                val grant = old ?: if ((takeover || sharedFocus) && local.preferences.autoContinueFocus &&
                    JSONObject(incoming["@plan"] ?: "{}").optBoolean("automaticEnabled") && plan != null &&
                    plan.extensionStartedAt == null && !plan.cancelled
                ) {
                    ContinuationGrant(UUID.randomUUID().toString(), targetGeneration, plan.completedSessionIds.lastOrNull())
                } else null
                recovery = recovery.copy(
                    automatic = grant,
                    returnReminder = local.recovery.returnReminder.takeIf { !replaced && plan == local.recovery.plan },
                )
            }
            val synced = incoming["@preferences"]?.let(ClientPreferences::parseText) ?: local.preferences
            val preferences = if (local.preferences.lightingQuality == "paper" && synced.lightingQuality == "performance") {
                synced.copy(lightingQuality = "paper")
            } else synced
            progress.stage(SyncStage.APPLYING)
            runtime.cloudApply(
                local,
                document,
                recovery,
                preferences,
                baseline,
                replacement = replaced,
                preserveRollback = preserveLocal || replaced || acceptCloudLayout,
            ).get()
            incoming["@preferences"]?.let(::JSONObject)?.optJSONObject("resourceSelection")?.let { selection ->
                resourceChoices().save(selection.opt("activeId") as? String, selection.opt("baseId") as? String)
                NativeResourceController.get(context).cloudSelection(
                    selection.opt("activeId") as? String,
                    selection.opt("baseId") as? String,
                )
            }
        } else if (previous != baseline) {
            progress.stage(SyncStage.APPLYING)
            runtime.cloudAcknowledge(local, baseline).get()
        }

        progress.stage(SyncStage.FINISHING)
        remote.remove("delta")
        markSynced(remote, dirtyAtStart, focusAtStart)
        publish { current ->
            current.copy(
                choiceRequired = false,
                conflicts = emptyList(),
                sandboxConflict = false,
                sandboxLocalOnly = sandboxLocalOnly,
                error = null,
                lastSync = System.currentTimeMillis(),
                syncRetry = CloudSyncRetry(),
                receipt = current.receipt?.let {
                    if (it.result == CloudResult.RETRY_PENDING) CloudReceipt(it.action, CloudResult.COMPLETE) else it
                },
            )
        }
        // This account-owned read model can change with a completely unchanged
        // v15 revision. A manual refresh must not depend on receiving a delta.
        // Ordinary syncs only request a new projection when the binding changed.
        refreshConstruction(login, baseline.epoch, local.database, profile || reset)
        if (profile && account?.optBoolean("friendsEnabled") == true) refreshFriends()
        return CloudResult.COMPLETE
    }

    companion object {
        /** Filters outgoing sync/commit changes for shared-focus accounts.
         * Active focus mutations route through /v1/focus/command, while idle
         * DeleteMonument(purgeHistory=true) deletes focusHistory/<id> or
         * progressReports/<id> and re-indexes surviving ordinals (!before.isNull). */
        internal fun filterSharedFocusChanges(
            rawChanges: List<JSONObject>,
            sharedFocus: Boolean,
            hasActivePlan: Boolean,
        ): List<JSONObject> {
            if (!sharedFocus) return rawChanges
            val nonPlanFocus = rawChanges.filter {
                val k = it.getString("key")
                k.startsWith("focusHistory/") || k.startsWith("progressReports/")
            }
            val isIdleMonumentPurge = !hasActivePlan &&
                rawChanges.any { c ->
                    val k = c.getString("key")
                    k.startsWith("projects/") || k.startsWith("habitBuildings/")
                } &&
                nonPlanFocus.any { it.isNull("canonical") } &&
                nonPlanFocus.all { !it.isNull("before") }
            return if (isIdleMonumentPurge) {
                rawChanges.filter {
                    val k = it.getString("key")
                    CloudWorkspace.packageOf(k) != "focus" || k.startsWith("focusHistory/") || k.startsWith("progressReports/")
                }
            } else {
                rawChanges.filter { CloudWorkspace.packageOf(it.getString("key")) != "focus" }
            }
        }
    }
}
