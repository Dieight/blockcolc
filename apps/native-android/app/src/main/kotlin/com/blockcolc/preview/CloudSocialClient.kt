package com.blockcolc.preview

import android.content.SharedPreferences
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.cloud.CloudSession
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.StrictJson
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Runs friend summary, history, order persistence, and integration token
 * queries on their own single-thread executor separate from workspace sync. */
internal class CloudSocialClient(
    private val transport: CloudTransport,
    private val prefs: () -> SharedPreferences,
    private val currentSession: () -> CloudSession?,
    private val currentView: () -> CloudView,
    private val ioAllowed: () -> Boolean,
    private val errorCode: (Throwable) -> String,
    private val publish: ((CloudView) -> CloudView) -> Unit,
) {
    private val friendsWorker = Executors.newSingleThreadExecutor { Thread(it, "blockcolc-cloud-friends") }
    private val friendsQueued = AtomicBoolean()
    private val previewSlots = Semaphore(2)
    private val networkEpoch = AtomicLong()

    // Invalidate in-flight responses as well as images already on screen. Only
    // a summary started after the loss may make a card readable again.
    fun networkLost(account: String) {
        val login = currentSession()?.takeIf { it.account == account } ?: return
        networkEpoch.incrementAndGet()
        publish { view ->
            if (currentSession() === login && view.account?.optString("id") == account)
                view.copy(friendsError = "NETWORK_UNAVAILABLE")
            else view
        }
    }

    // Like friend order, this is a local presentation choice, never a grant.
    fun readFriendHouses(account: String): Boolean =
        prefs().getBoolean("friends-houses/$account", true)

    fun setShowFriendHouses(account: String, visible: Boolean) {
        val login = currentSession()?.takeIf { it.account == account } ?: return
        if (currentView().account?.optString("id") != account) return
        prefs().edit().putBoolean("friends-houses/$account", visible).apply()
        publish { view ->
            if (currentSession() === login && view.account?.optString("id") == account)
                view.copy(showFriendHouses = visible)
            else view
        }
    }

    fun readFriendOrder(account: String): List<String> = runCatching {
        val stored = JSONArray(prefs().getString("friends-order/$account", "[]"))
        List(stored.length()) { stored.getString(it) }
    }.getOrDefault(emptyList())

    fun saveFriendOrder(account: String, ids: List<String>) {
        if (currentSession()?.account != account) return
        val accepted = currentView().friends.filter { it.optString("status") == "accepted" }.map { it.getString("id") }.toSet()
        val ordered = ids.distinct().filter { it in accepted }
        prefs().edit().putString("friends-order/$account", JSONArray(ordered).toString()).apply()
        publish { if (it.account?.optString("id") == account) it.copy(friendOrder = ordered) else it }
    }

    private fun loadFriends(login: CloudSession) {
        val epoch = networkEpoch.get()
        if (currentView().account?.optBoolean("friendsEnabled") != true) {
            publish { if (currentSession() === login) it.copy(friends = emptyList(), friendsError = null) else it }
            return
        }
        val rows = transport.request("/v1/friends/summary", "GET", login.token, null, timeoutMillis = 8000).getJSONArray("friends")
        publish { current ->
            if (currentSession() !== login || networkEpoch.get() != epoch) current
            else current.copy(friends = List(rows.length()) { index -> rows.getJSONObject(index) }, friendsError = null)
        }
    }

    fun refreshFriends() {
        val login = currentSession() ?: return
        if (!friendsQueued.compareAndSet(false, true)) return
        friendsWorker.execute {
            try {
                if (currentSession() === login && ioAllowed()) loadFriends(login)
            } catch (error: Exception) {
                publish { if (currentSession() === login) it.copy(friendsError = errorCode(error)) else it }
            } finally {
                friendsQueued.set(false)
            }
        }
    }

    fun refreshChangedFriends() {
        val login = currentSession() ?: return
        friendsWorker.execute {
            if (currentSession() === login && ioAllowed()) {
                try {
                    loadFriends(login)
                } catch (error: Exception) {
                    publish { if (currentSession() === login) it.copy(friendsError = errorCode(error)) else it }
                }
            }
        }
    }

    suspend fun friendHistory(account: String, friend: String): JSONObject = suspendCancellableCoroutine { continuation ->
        val request = friendsWorker.submit {
            if (continuation.isActive) continuation.resumeWith(runCatching {
                val login = currentSession()?.takeIf { it.account == account && ioAllowed() }
                    ?: throw CloudFailure("UNAUTHORIZED")
                val result = transport.request("/v1/friends/history/$friend", "GET", login.token, null, timeoutMillis = 15000)
                if (currentSession() !== login) throw CloudFailure("UNAUTHORIZED")
                result
            })
        }
        continuation.invokeOnCancellation { request.cancel(false) }
    }

    suspend fun integrations(
        account: String,
        method: String = "GET",
        input: JSONObject? = null,
        deleteId: String? = null,
    ): JSONObject = suspendCancellableCoroutine { continuation ->
        val request = friendsWorker.submit {
            if (continuation.isActive) continuation.resumeWith(runCatching {
                val login = currentSession()?.takeIf { it.account == account && ioAllowed() }
                    ?: throw CloudFailure("UNAUTHORIZED")
                val path = when (method) {
                    "POST" -> "tokens"
                    "DELETE" -> "tokens/" + checkNotNull(deleteId).also { require(UUID_PATTERN.matches(it)) }
                    else -> "manage"
                }
                val response = transport.request(
                    "/v1/integrations/$path",
                    method,
                    login.token,
                    input?.let(StrictJson::render),
                    timeoutMillis = 15000,
                )
                if (currentSession() !== login) throw CloudFailure("UNAUTHORIZED")
                response
            })
        }
        continuation.invokeOnCancellation { request.cancel(false) }
    }

    private suspend fun <T> exchange(account:String,path:String,body:(()->String)?=null,
                                             decode:(JSONObject)->T):T = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val login=currentSession()?.takeIf { it.account==account && ioAllowed() } ?: throw CloudFailure("UNAUTHORIZED")
        val payload=body?.invoke()
        if(currentSession() !== login || !ioAllowed())throw CloudFailure("UNAUTHORIZED")
        val result=transport.request("/v1/$path",if(payload==null)"GET" else "POST",login.token,payload,
            timeoutMillis=if(payload!=null && payload.length>131072)60000 else 15000)
        if(currentSession() !== login || !ioAllowed())throw CloudFailure("UNAUTHORIZED")
        val decoded = decode(result)
        if(currentSession() !== login || !ioAllowed())throw CloudFailure("UNAUTHORIZED")
        decoded
    }

    suspend fun configureVillage(account:String,friend:String,visit:Boolean):VillagePermit {
        require(UUID_PATTERN.matches(friend))
        val result=exchange(account,"friends/village",{
            VillagePermit.update(friend,visit).toString()
        },VillagePermit::read)
        refreshChangedFriends()
        return result
    }

    suspend fun visit(account:String,friend:String,library:com.blockcolc.preview.blueprints.NativeBlueprintLibrary,hidden:String):
        com.blockcolc.presentation.SettlementHistory {
        require(UUID_PATTERN.matches(friend))
        val login = currentSession()?.takeIf { it.account == account } ?: throw CloudFailure("UNAUTHORIZED")
        val epoch = networkEpoch.get()
        fun ensureVisible() {
            if (currentSession() !== login || !ioAllowed()) throw CloudFailure("UNAUTHORIZED")
            if (epoch != networkEpoch.get() || !currentView().mayReadVillage(account, friend))
                throw CloudFailure("VILLAGE_PRIVATE")
        }
        ensureVisible()
        return previewSlots.withPermit {
            ensureVisible()
            val book = exchange(account,"friends/village/$friend"){CommunityWire.snapshot(it,library,hidden)}
            ensureVisible()
            book
        }
    }

    suspend fun receipts(account:String):List<DesignReceipt> = exchange(account,"blueprints/submissions"){result->
        val rows=result.getJSONArray("items")
        List(rows.length()){CommunityWire.receipt(rows.getJSONObject(it))}
    }

    suspend fun submitDesign(account:String,item:com.blockcolc.preview.blueprints.NativeBlueprintItem,credit:String)=
        exchange(account,"blueprints/submissions",{CommunityWire.submission(item,credit)}){ result->
            CommunityWire.receipt(result.getJSONObject("item")) to result.optBoolean("duplicate")
        }

    suspend fun withdrawDesign(account:String,id:String)=exchange(account,"blueprints/withdraw",{
        JSONObject().put("id",id).toString()
    }){check(it.getBoolean("withdrawn"))}

    fun shutdownNow() {
        friendsWorker.shutdownNow()
    }

    fun awaitTermination(timeoutSeconds: Long) {
        friendsWorker.awaitTermination(timeoutSeconds, TimeUnit.SECONDS)
    }

    companion object {
        private val UUID_PATTERN = Regex("[a-f0-9-]{36}")
    }
}

/** The server still checks the GET. A summary revocation or session change
 * while a card was queued or decoding must also invalidate the result. */
internal fun CloudView.mayReadVillage(accountId: String, peer: String): Boolean {
    val owner = account ?: return false
    if (owner.optString("id") != accountId || !owner.optBoolean("friendsEnabled") ||
        friendsError != null || error == "UNAUTHORIZED") return false
    val row = friends.firstOrNull { it.optString("id") == peer } ?: return false
    return row.optString("status") == "accepted" && !row.optBoolean("readOnly") &&
        row.optJSONObject("village")?.let { VillagePermit.read(it).canVisit } == true
}
