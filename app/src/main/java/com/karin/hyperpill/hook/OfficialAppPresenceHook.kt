package com.karin.hyperpill.hook

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.karin.hyperpill.pods.HyperPILLAction

/**
 * Loaded into the official MOONDROP app process (it has to be added to the module
 * scope for this to run).
 *
 * Publishes a lease heartbeat so the Bluetooth process can detect that the official
 * app is alive and hand the earbud's single RFCOMM channel over to it. It does not
 * touch the official app's UI, accounts, files, Bluetooth objects or protocol code --
 * everything is wrapped so a failure here degrades silently and can never crash the
 * app the user is actually trying to use.
 */
object OfficialAppPresenceHook : HookContext() {
    private const val TAG = "HyperPILL-OfficialApp"

    @Volatile
    private var heartbeatStarted = false

    override fun onHook() {
        Log.diag("[OfficialApp] onHook package=$packageName")
        // Application.onCreate() is public and always called once per process; attach() is
        // earlier but package-private/final on some ROMs. Try both, guarded by
        // heartbeatStarted so only one loop is ever installed.
        val candidates = listOf(
            "onCreate" to emptyArray<Class<*>>(),
            "attach" to arrayOf<Class<*>>(Context::class.java)
        )
        var installed = false
        for ((name, params) in candidates) {
            val method = runCatching { findMethod("android.app.Application", name, *params) }.getOrNull()
                ?: continue
            runCatching {
                hookAfter(method) {
                    val appContext = instance as? Context
                    if (appContext != null) startHeartbeat(appContext)
                }
                installed = true
            }.onFailure { Log.diag("[OfficialApp] Application.$name hook skipped: $it") }
        }
        if (!installed) {
            Log.diag("[OfficialApp] no Application lifecycle method hookable — heartbeat disabled")
        }
    }

    private fun startHeartbeat(context: Context) {
        if (heartbeatStarted) return
        heartbeatStarted = true
        val handler = Handler(Looper.getMainLooper())
        val sender = context.applicationContext ?: context
        fun beat() {
            // The switch cannot be read from here: this process has no package visibility on
            // the module, so both the settings provider (Unknown authority) and the shared
            // preference file are unavailable. The heartbeat therefore always fires and the
            // Bluetooth process -- which can read the setting -- decides whether to yield.
            // It only runs while the official app is alive, so the cost is a broadcast every
            // few seconds while the user actually has that app open.
            runCatching {
                sender.sendBroadcast(Intent(HyperPILLAction.ACTION_OFFICIAL_APP_PRESENCE).apply {
                    setPackage("com.android.bluetooth")
                    putExtra(HyperPILLAction.EXTRA_OFFICIAL_APP_PACKAGE, packageName)
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                })
            }
            handler.postDelayed({ beat() }, YieldPolicy.HEARTBEAT_INTERVAL_MS)
        }
        beat()
        Log.diag("[OfficialApp] presence heartbeat started package=$packageName t=${SystemClock.elapsedRealtime()}")
    }
}
