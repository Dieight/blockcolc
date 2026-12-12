package com.blockcolc.preview

import android.content.SharedPreferences
import com.blockcolc.cloud.CloudFailure
import com.blockcolc.cloud.CloudSession
import com.blockcolc.cloud.CloudTransport
import com.blockcolc.domain.StrictJson
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
        if (currentView().account?.optBoolean("friendsEnabled") != true) {
            publish { it.copy(friends = emptyList(), friendsError = null) }
            return
        }
        val rows = transport.request("/v1/friends/summary", "GET", login.token, null, timeoutMillis = 8000).getJSONArray("friends")
        publish { current ->
            if (currentSession() !== login) current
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
