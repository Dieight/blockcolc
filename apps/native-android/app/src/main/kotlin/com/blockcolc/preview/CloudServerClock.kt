package com.blockcolc.preview

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings

/** Monotonic offset clock anchored to serverTime and persisted per device boot. */
internal class CloudServerClock(
    context: Context,
    private val prefs: () -> SharedPreferences,
) {
    private data class Reference(val time: Long, val observedAt: Long)

    @Volatile private var reference: Reference? = null
    private val bootCount by lazy {
        runCatching { Settings.Global.getInt(context.contentResolver, "boot_count", -1) }.getOrDefault(-1)
    }
    private var persistedAt = -1L

    fun now(hasSession: Boolean): Long? = reference?.takeIf { hasSession }
        ?.let { it.time + SystemClock.elapsedRealtime() - it.observedAt }

    fun record(serverTime: Long, observedAt: Long) {
        val next = Reference(serverTime, observedAt)
        reference = next
        if (bootCount >= 0 && (persistedAt < 0 || next.observedAt - persistedAt >= 300_000)) {
            prefs().edit()
                .putInt("clock-boot", bootCount)
                .putLong("clock-server", next.time)
                .putLong("clock-monotonic", next.observedAt)
                .apply()
            persistedAt = next.observedAt
        }
    }

    fun load() {
        val store = prefs()
        if (bootCount < 0 || store.getInt("clock-boot", -1) != bootCount) return
        val observed = store.getLong("clock-monotonic", -1)
        val time = store.getLong("clock-server", -1)
        if (observed in 0..SystemClock.elapsedRealtime() && time > 0) {
            reference = Reference(time, observed)
            persistedAt = observed
        }
    }

    fun clear() {
        reference = null
    }
}
