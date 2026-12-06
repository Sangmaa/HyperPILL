package com.karin.hyperpill

import android.app.Application
import com.karin.hyperpill.hook.ConfigManager
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

/**
 * Holds the LSPosed service handle for the whole app process.
 *
 * The module's settings live in the hook process's remote preferences, so the UI can only
 * read and write them while this service is bound. Keeping the handle here (instead of in an
 * Activity) means it survives configuration changes and rotation.
 */
class HyperPILLApplication : Application(), XposedServiceHelper.OnServiceListener {

    override fun onCreate() {
        super.onCreate()
        XposedServiceHelper.registerListener(this)
    }

    override fun onServiceBind(service: XposedService) {
        xposedService = service
        listeners.toList().forEach { it(service) }
    }

    override fun onServiceDied(service: XposedService) {
        if (xposedService == service) xposedService = null
        listeners.toList().forEach { it(null) }
    }

    companion object {
        @Volatile
        var xposedService: XposedService? = null
            private set

        private val listeners = mutableListOf<(XposedService?) -> Unit>()

        fun addServiceListener(listener: (XposedService?) -> Unit) {
            listeners += listener
            listener(xposedService)
        }

        fun removeServiceListener(listener: (XposedService?) -> Unit) {
            listeners -= listener
        }

        /**
         * Writes one module setting into the hook process's preferences.
         *
         * Returns false when LSPosed is not bound, so the caller can tell the user the change
         * will only apply after a reboot instead of silently pretending it worked.
         */
        fun writeRemote(key: String, value: Any): Boolean {
            val remote = runCatching {
                xposedService?.getRemotePreferences(ConfigManager.PREFS_NAME)
            }.getOrNull() ?: return false
            val editor = remote.edit()
            when (value) {
                is Int -> editor.putInt(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is String -> editor.putString(key, value)
                else -> return false
            }
            return runCatching { editor.commit() }.getOrDefault(false)
        }
    }
}
