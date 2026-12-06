package com.karin.hyperpill.hook

import android.content.SharedPreferences

/**
 * Configuration manager for the system hooks.
 *
 * Values are read from the prefs file on every call instead of being cached in fields.
 * The app writes `hyperpill_settings` from its own process, and the hooks see that file
 * through LSPosed's remote preferences, which do **not** deliver
 * `OnSharedPreferenceChangeListener` callbacks for changes made by another process.
 * Caching made the settings look broken: switching a setting had no effect until the
 * Bluetooth process was restarted.
 *
 * Reading a few ints per call is far cheaper than a Bluetooth restart, and
 * [SharedPreferences.getString] on the remote implementation re-reads the backing file
 * when it changed on disk.
 */
object ConfigManager {
    const val PREFS_NAME = "hyperpill_settings"
    const val PREF_KEY_FAKE_DEVICE_ID = "fake_device_id"
    const val PREF_KEY_LOG_LEVEL = "log_level"

    /**
     * Boolean island switch.
     *
     * The module used to expose three modes (off / official island / module island). The
     * official one turned out to be a dead end on HyperOS 4 -- the system's own
     * `headset_wear_notification` island is never posted on every build, so the mode
     * silently behaved like "off". The switch is now a plain on/off: either the module
     * draws its own island when the earbuds connect, or it draws nothing.
     */
    const val PREF_KEY_ISLAND_ENABLED = "island_enabled"

    /** Pre-1.5 int preference; only read once, to migrate existing installs. */
    const val PREF_KEY_LEGACY_ISLAND_MODE = "island_mode"

    const val DEFAULT_FAKE_DEVICE_ID = "01010607"
    const val LOG_LEVEL_OFF = 0
    const val LOG_LEVEL_BASIC = 1
    const val LOG_LEVEL_DEBUG = 2

    @Volatile
    private var prefs: SharedPreferences? = null

    // Last known values, used only when no prefs instance has been handed over yet.
    @Volatile
    private var fallbackFakeDeviceId: String = DEFAULT_FAKE_DEVICE_ID
    @Volatile
    private var fallbackLogLevel: Int = LOG_LEVEL_BASIC
    @Volatile
    private var fallbackIslandEnabled: Boolean = true

    fun init(prefs: SharedPreferences) {
        this.prefs = prefs
        // Seed the fallbacks so a read that fails still returns the last good value.
        refreshFromPrefs(prefs)
    }

    fun refreshFromPrefs(prefs: SharedPreferences) {
        runCatching {
            fallbackFakeDeviceId = prefs.getString(PREF_KEY_FAKE_DEVICE_ID, DEFAULT_FAKE_DEVICE_ID)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: DEFAULT_FAKE_DEVICE_ID
            fallbackLogLevel = prefs.getInt(PREF_KEY_LOG_LEVEL, LOG_LEVEL_BASIC)
                .coerceIn(LOG_LEVEL_OFF, LOG_LEVEL_DEBUG)
            fallbackIslandEnabled = readIslandEnabled(prefs)
        }
    }

    /**
     * Reads the switch, migrating the three-mode value written by 1.4 and earlier.
     *
     * Only "module island" (2) meant a pop-up actually appeared; both "off" (0) and
     * "official island" (1) left the user without the module's island, so both migrate to
     * disabled rather than springing a pop-up on an unsuspecting user.
     */
    private fun readIslandEnabled(prefs: SharedPreferences): Boolean {
        if (prefs.contains(PREF_KEY_ISLAND_ENABLED)) {
            return prefs.getBoolean(PREF_KEY_ISLAND_ENABLED, true)
        }
        if (prefs.contains(PREF_KEY_LEGACY_ISLAND_MODE)) {
            val legacy = prefs.getInt(PREF_KEY_LEGACY_ISLAND_MODE, 2)
            val migrated = legacy >= 2
            runCatching { prefs.edit().putBoolean(PREF_KEY_ISLAND_ENABLED, migrated).apply() }
            return migrated
        }
        return true
    }

    private inline fun <T> read(live: (SharedPreferences) -> T, fallback: () -> T): T {
        val p = prefs ?: return fallback()
        return runCatching { live(p) }.getOrElse { fallback() }
    }

    fun fakeDeviceId(): String = providerString("fakeDeviceId")
        ?: read(
            live = { p ->
                p.getString(PREF_KEY_FAKE_DEVICE_ID, DEFAULT_FAKE_DEVICE_ID)
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: DEFAULT_FAKE_DEVICE_ID
            },
            fallback = { fallbackFakeDeviceId }
        )

    fun fakeSupport(): String = "${fakeDeviceId()},000000000000000010000000"

    fun logLevel(): Int = providerInt("logLevel")
        ?: read(
            live = { p -> p.getInt(PREF_KEY_LOG_LEVEL, LOG_LEVEL_BASIC).coerceIn(LOG_LEVEL_OFF, LOG_LEVEL_DEBUG) },
            fallback = { fallbackLogLevel }
        )

    /** Reads one value from the app's settings provider, or null when it is unreachable. */
    private fun providerBundle(method: String): android.os.Bundle? {
        val ctx = hostContext ?: return null
        return runCatching {
            ctx.contentResolver.call(
                android.net.Uri.parse("content://com.karin.hyperpill.SettingsProvider"),
                method,
                null,
                null
            )
        }.getOrNull()
    }

    private fun providerString(method: String): String? =
        providerBundle(method)?.getString("value")?.trim()?.takeIf { it.isNotEmpty() }

    private fun providerInt(method: String): Int? {
        val bundle = providerBundle(method) ?: return null
        val value = bundle.getInt("value", Int.MIN_VALUE)
        return if (value == Int.MIN_VALUE) null else value
    }

    /**
     * Context of the hooked process, used to reach the app's settings provider.
     *
     * Handed over as soon as a hook has one (the notification hook receives a Context while
     * installing its receiver). Without it the switch can only be read from the remote
     * preferences, which turned out to be an empty view on this device.
     */
    @Volatile
    private var hostContext: android.content.Context? = null

    @Volatile
    private var cachedIslandEnabled: Boolean? = null

    @Volatile
    private var cachedIslandAt = 0L

    /** Cache window for the provider read; the value only changes when the user taps the switch. */
    private const val SETTINGS_CACHE_MS = 1_000L

    fun attachContext(context: android.content.Context?) {
        hostContext = context?.applicationContext ?: context
        cachedIslandEnabled = null
        cachedIslandAt = 0L
        // One line per process start: tells whether the settings channel is actually live,
        // which is the difference between a switch that works and one that silently does not.
        android.util.Log.i("HyperPILL", "[Settings] ${debugState()}")
    }

    fun islandEnabled(): Boolean {
        val ctx = hostContext
        if (ctx != null) {
            val now = android.os.SystemClock.elapsedRealtime()
            cachedIslandEnabled?.let { if (now - cachedIslandAt < SETTINGS_CACHE_MS) return it }
            val live = providerBundle("islandEnabled")?.getBoolean("value")
            if (live != null) {
                cachedIslandEnabled = live
                cachedIslandAt = now
                return live
            }
        }
        return read(
            live = { p -> readIslandEnabled(p) },
            fallback = { fallbackIslandEnabled }
        )
    }

    /** One-line snapshot of what the hook actually sees, for diagnosing settings that "do not stick". */
    fun debugState(): String = runCatching {
        val ctx = hostContext
        val viaProvider = if (ctx == null) "ctx=null" else runCatching {
            ctx.contentResolver.call(
                android.net.Uri.parse("content://com.karin.hyperpill.SettingsProvider"),
                "islandEnabled",
                null,
                null
            )?.getBoolean("value")?.toString() ?: "null"
        }.getOrElse { "error:$it" }
        val p = prefs ?: return "prefs=null provider=$viaProvider fallback=$fallbackIslandEnabled"
        "prefs=ok keys=${p.all.keys.sorted()} provider=$viaProvider"
    }.getOrElse { "error $it" }
}
