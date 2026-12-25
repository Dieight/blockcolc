package com.blockcolc.preview

import android.content.Context

/** Durable fencing at the application writer and OS deadline entry.
 * - Legacy signed-in accounts keep one executing owner (`owned`).
 * - Shared-focus accounts (`sharedFocus = true`) arbitrate commands on the
 *   server; only the `sharedOrigin` (or an active `offlineTemporary` device)
 *   owns local alarms, live notifications, and focus-integrity excursions. */
internal class CloudExecutionGate(context: Context, private val name: String = "cloud-execution") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    @Volatile private var bound = prefs.getBoolean("bound", false)
    @Volatile private var owned = prefs.getBoolean("owned", false)
    @Volatile private var sharedFocus = prefs.getBoolean("shared_focus", false)
    @Volatile private var sharedOrigin = prefs.getBoolean("shared_origin", false)
    @Volatile private var offlineTemporary = prefs.getBoolean("offline_temporary", false)

    fun isBound() = bound
    fun isSharedFocus() = bound && sharedFocus
    fun isSharedOrigin() = bound && sharedFocus && sharedOrigin
    fun isOfflineTemporary() = bound && sharedFocus && offlineTemporary

    /** True when direct local SQLite focus mutations are permitted. */
    fun canExecute(): Boolean = when {
        !bound -> true
        sharedFocus -> offlineTemporary
        else -> owned
    }

    /** True when legacy single-owner account execution is active. */
    fun ownsAccountExecution(): Boolean = bound && !sharedFocus && owned

    /** True when this device should schedule AlarmManager deadlines, play phase
     * chimes, post live notifications/Fluid Cloud, and record integrity excursions. */
    fun ownsAlerts(): Boolean = when {
        !bound -> true
        sharedFocus -> sharedOrigin || offlineTemporary
        else -> owned
    }

    fun update(
        bound: Boolean,
        owned: Boolean,
        sharedFocus: Boolean = if (!bound) false else this.sharedFocus,
        sharedOrigin: Boolean = if (!bound || !sharedFocus) false else this.sharedOrigin,
        offlineTemporary: Boolean = if (!bound || !sharedFocus) false else this.offlineTemporary,
    ): Boolean {
        val nextShared = bound && sharedFocus
        val nextOrigin = nextShared && sharedOrigin
        val nextOffline = nextShared && offlineTemporary
        if (this.bound == bound && this.owned == owned && this.sharedFocus == nextShared &&
            this.sharedOrigin == nextOrigin && this.offlineTemporary == nextOffline
        ) return false
        check(
            prefs.edit()
                .putBoolean("bound", bound)
                .putBoolean("owned", owned)
                .putBoolean("shared_focus", nextShared)
                .putBoolean("shared_origin", nextOrigin)
                .putBoolean("offline_temporary", nextOffline)
                .commit(),
        )
        this.bound = bound
        this.owned = owned
        this.sharedFocus = nextShared
        this.sharedOrigin = nextOrigin
        this.offlineTemporary = nextOffline
        return true
    }
}
