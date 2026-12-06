package com.karin.hyperpill.hook

/**
 * Decision core for "release the GAIA/RFCOMM control channel while the official
 * MOONDROP app is running".
 *
 * Ported from HyperDrop, where the same conflict exists: the official app and this
 * module both open the same SPP UUID on the earbud. The earbud accepts a single
 * RFCOMM client, so two clients fight over the socket and both push conflicting
 * control frames and battery values at the system UI. When the user is actually
 * using the official app, letting it own the channel is the only way to keep its
 * settings pages working.
 *
 * Liveness is a lease, not a process callback: the official app exposes no
 * reliable exit hook, so module code injected into its process refreshes a
 * heartbeat and the Bluetooth process treats it as alive while the lease is
 * fresh. The clock is [android.os.SystemClock.elapsedRealtime], a monotonic
 * clock shared by every process (unlike wall-clock time it cannot jump).
 */
object YieldPolicy {
    /** How often the hooked official app refreshes its lease. */
    const val HEARTBEAT_INTERVAL_MS = 4_000L

    /**
     * How long a lease stays valid without a refresh.
     *
     * Also the hand-back latency: after the user leaves the official app the
     * module waits this long before reopening the socket, so the value is kept
     * as tight as the 4 s heartbeat allows without flickering on a slow beat.
     */
    const val LEASE_TIMEOUT_MS = 12_000L

    /** How often the Bluetooth process re-evaluates the lease while a session exists. */
    const val YIELD_CHECK_INTERVAL_MS = 3_000L

    /** Preference key holding the monotonic timestamp of the last heartbeat. */
    const val PREF_KEY_OFFICIAL_APP_LAST_SEEN_MS = "official_app_last_seen_ms"

    /** Default package of the official app, used for the presence allow-list. */
    const val OFFICIAL_APP_PACKAGE = "com.moondroplab.moondrop.moondrop_app"

    /**
     * A lease is fresh when a heartbeat exists and is not older than the timeout.
     * A future timestamp (a stale value surviving a reboot) is NOT alive.
     */
    fun officialAlive(nowMs: Long, lastHeartbeatMs: Long): Boolean {
        if (lastHeartbeatMs <= 0L) return false
        val age = nowMs - lastHeartbeatMs
        return age in 0 until LEASE_TIMEOUT_MS
    }

    /**
     * All three conditions must hold: the user opted in, the official app is
     * actually alive, and an earbud is currently connected.
     */
    fun shouldYield(enabled: Boolean, officialAlive: Boolean, headsetConnected: Boolean): Boolean =
        enabled && officialAlive && headsetConnected
}
