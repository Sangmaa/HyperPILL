package com.karin.hyperpill

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.karin.hyperpill.hook.ConfigManager

/**
 * Exposes the module settings to the processes the module hooks into.
 *
 * The intended channel was LSPosed's `getRemotePreferences()`, but on this device that
 * returns an empty view inside the hooked process: the hooks logged `keys=[]` while the
 * app's own `hyperpill_settings.xml` held `island_enabled` and friends. The optional
 * `XposedService` binder never bound either, so there was no second channel. A plain
 * exported provider has neither problem -- any process can ask it through the normal
 * ContentResolver, and it reads the very same file the UI writes.
 */
class SettingsProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val prefs = context?.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        val out = Bundle()
        when (method) {
            KEY_ISLAND_ENABLED -> out.putBoolean(
                VALUE,
                prefs?.getBoolean(ConfigManager.PREF_KEY_ISLAND_ENABLED, true) ?: true
            )
            KEY_LOG_LEVEL -> out.putInt(
                VALUE,
                prefs?.getInt(ConfigManager.PREF_KEY_LOG_LEVEL, ConfigManager.LOG_LEVEL_BASIC)
                    ?: ConfigManager.LOG_LEVEL_BASIC
            )
            KEY_FAKE_DEVICE_ID -> out.putString(
                VALUE,
                prefs?.getString(ConfigManager.PREF_KEY_FAKE_DEVICE_ID, ConfigManager.DEFAULT_FAKE_DEVICE_ID)
                    ?: ConfigManager.DEFAULT_FAKE_DEVICE_ID
            )
            KEY_YIELD_TO_OFFICIAL_APP -> out.putBoolean(
                VALUE,
                prefs?.getBoolean(ConfigManager.PREF_KEY_YIELD_TO_OFFICIAL_APP, false) ?: false
            )
            KEY_ALL -> {
                out.putBoolean(
                    ConfigManager.PREF_KEY_ISLAND_ENABLED,
                    prefs?.getBoolean(ConfigManager.PREF_KEY_ISLAND_ENABLED, true) ?: true
                )
                out.putInt(
                    ConfigManager.PREF_KEY_LOG_LEVEL,
                    prefs?.getInt(ConfigManager.PREF_KEY_LOG_LEVEL, ConfigManager.LOG_LEVEL_BASIC)
                        ?: ConfigManager.LOG_LEVEL_BASIC
                )
                out.putBoolean(
                    ConfigManager.PREF_KEY_YIELD_TO_OFFICIAL_APP,
                    prefs?.getBoolean(ConfigManager.PREF_KEY_YIELD_TO_OFFICIAL_APP, false) ?: false
                )
            }
        }
        return out
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        const val AUTHORITY = "com.karin.hyperpill.SettingsProvider"
        const val VALUE = "value"
        const val KEY_ISLAND_ENABLED = "islandEnabled"
        const val KEY_LOG_LEVEL = "logLevel"
        const val KEY_FAKE_DEVICE_ID = "fakeDeviceId"
        const val KEY_YIELD_TO_OFFICIAL_APP = "yieldToOfficialApp"
        const val KEY_ALL = "all"
    }
}
