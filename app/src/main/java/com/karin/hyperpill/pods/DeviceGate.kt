package com.karin.hyperpill.pods

/**
 * Single place that decides whether a device may be claimed by this module.
 *
 * The hook classes each used to carry their own copy of the "is this a Pill?" test, and
 * they had drifted apart: two of them also accepted the address set, one did not, and
 * all four spelled the name keywords inline. Every hook that claims a device swallows
 * the official app's control channel for it, so the decision has to be identical
 * everywhere or a device can end up half-claimed (island shown, config swallowed).
 */
object DeviceGate {

    /**
     * Legacy keyword fallback for variants the catalogue does not list yet.
     *
     * The Pill family shares these words in its broadcast names, so an unreleased or
     * renamed variant still gets picked up instead of silently losing all support.
     */
    private val PILL_KEYWORDS = listOf("pill", "oba", "laplace")

    /**
     * @return true when this module should act as the device's companion app.
     */
    fun isSupportedName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        if (PillProducts.fromDeviceName(name) != null) return true
        val entry = DeviceCatalog.match(name)
        if (entry != null) {
            // DeviceCatalog decides whether non-Pill entries are claimable at all.
            return true
        }
        val n = name.lowercase()
        return PILL_KEYWORDS.any { n.contains(it) }
    }

    fun isSupportedDevice(device: android.bluetooth.BluetoothDevice?): Boolean {
        if (device == null) return false
        val name = runCatching { device.name ?: device.alias }.getOrNull()
        return isSupportedName(name)
    }

    /**
     * Broader test used by the app's device list only.
     *
     * Listing a device is harmless: the list is a picker, and tapping a model the
     * module cannot drive simply fails to connect. The hook gates stay on
     * [isSupportedName] so no unsupported device is ever claimed behind the user's back.
     */
    fun isListedName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        if (isSupportedName(name)) return true
        if (DeviceCatalog.match(name) != null) return true
        return name.lowercase().contains("moondrop")
    }

    /** Display name used for artwork and the notification title. */
    fun displayName(device: android.bluetooth.BluetoothDevice?): String? {
        if (device == null) return null
        return runCatching { device.alias ?: device.name }.getOrNull()
    }
}
