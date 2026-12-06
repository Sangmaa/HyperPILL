package com.karin.hyperpill.utils

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Bundle
import com.karin.hyperpill.hook.Log
import com.karin.hyperpill.pods.BatteryParams
import com.karin.hyperpill.utils.SystemApisUtils.cancelAsUser
import com.karin.hyperpill.utils.SystemApisUtils.notifyAsUser
import com.xzakota.hyper.notification.focus.FocusNotification
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

@SuppressLint("MissingPermission", "WrongConstant")
object HyperPillNotificationUtil {
    private const val TAG = "HyperPILL-Notification"
    private const val NOTIFICATION_ID = 10003
    private const val NOTIFICATION_TAG_PREFIX = "HyperPILL"

    /**
     * Broadcast the system sends when the user swipes the headset card away. HyperOS does not
     * forbid clearing an ongoing card, so without a delete intent a cleared card stays gone
     * until the next GAIA battery packet (up to 30 s with our polling interval).
     */
    const val ACTION_NOTIFICATION_DISMISSED = "com.android.bluetooth.headset.notification.cancle"

    /** Grace period before a swiped card is republished, so a deliberate clear still feels done. */
    private const val RESTORE_DELAY_MS = 10_000L

    private data class CachedPayload(val device: BluetoothDevice, val battery: BatteryParams)

    /** Latest payload per address, so a swipe can be undone while the headset stays connected. */
    private val payloadCache = ConcurrentHashMap<String, CachedPayload>()
    private val activeAddresses: MutableSet<String> =
        java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val restoreHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val restoreTasks = ConcurrentHashMap<String, Runnable>()

    /** Context of the bluetooth host that posted the card; needed to rebuild it on restore. */
    @Volatile
    private var hostContext: Context? = null

    /**
     * This notification is posted from inside the Bluetooth host process, so the permission
     * that actually matters is the host package's (e.g. com.xiaomi.bluetooth), not the module's.
     * Warn loudly instead of failing silently so the missing permission is traceable in logs.
     */
    @SuppressLint("NotificationPermission")
    private fun hasNotificationPermission(context: Context): Boolean {
        val granted = context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            Log.diag("[Notification] ABORT: POST_NOTIFICATIONS not granted for host ${context.packageName}")
        }
        return granted
    }

    fun showPodsNotification(context: Context, device: BluetoothDevice, battery: BatteryParams) {
        // Reading the address can throw on newer Android releases when the caller process is
        // not the device owner. Returning silently here was why a missing notification left no
        // trace at all in logcat; log the reason instead.
        val address = runCatching { device.address }.getOrElse {
            Log.diag("[Notification] ABORT: cannot read device address: ${it}")
            return
        } ?: run {
            Log.diag("[Notification] ABORT: device address is null")
            return
        }
        if (!hasNotificationPermission(context)) return

        val host = context.applicationContext ?: context
        hostContext = host
        activeAddresses.add(address)
        payloadCache[address] = CachedPayload(device, battery)
        restoreTasks.remove(address)?.let { restoreHandler.removeCallbacks(it) }

        val alias = runCatching { device.alias ?: device.name }.getOrNull() ?: address
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("HyperPILL$address", alias, NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                setAllowBubbles(true)
            }
        )

        val contentText = buildContentText(context, battery)
        val headsetIcon = DeviceIconProvider.getDeviceIcon(context, alias)
        val contentIntent = Intent(Intent.ACTION_MAIN)
            .setClassName("com.karin.hyperpill", "com.karin.hyperpill.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            contentIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val disconnectAction = buildDisconnectAction(context, device, address)

        // Lock-screen / AOD line. It has to be part of the template at build time; injecting it
        // into the serialized focus JSON afterwards does not survive the focus session.
        val aodText = buildAodText(battery)
        val closeIcon = buildCloseButton(context)

        val focusExtras = FocusNotification.buildV3 {
            val logo = createPicture("key_headset", headsetIcon)
            // createPicture registers the Parcelable and returns the string key the template
            // refers to; actionIcon/actionIconDark are keys, not Icon objects.
            val closeKey = closeIcon?.let { createPicture("key_close", it) }
            // 10003 carries the persistent card and the AOD text only. The floating island is
            // the separate 10086 carrier (left/right ear art + battery) in FocusIslandUtil,
            // shown once on connect and cancelled after a few seconds. The island block below
            // exists so HyperOS does not add a default permanent summary capsule of its own.
            enableFloat = false
            ticker = alias
            updatable = true
            if (aodText.isNotBlank()) aodTitle = aodText

            iconTextInfo {
                animIconInfo {
                    type = 0
                    src = logo
                }
                title = alias
                content = contentText
            }

            island {
                islandProperty = 1
                dismissIsland = true
                islandTimeout = 5
                bigIslandArea {
                    imageTextInfoLeft {
                        type = 1
                        picInfo {
                            type = 1
                            pic = logo
                        }
                        textInfo {
                            title = alias
                        }
                    }
                    imageTextInfoRight {
                        type = 2
                        textInfo {
                            // The island right column only renders title, not content.
                            title = contentText
                        }
                    }
                }
            }

            actions {
                addActionInfo {
                    type = 0
                    actionBgColor = "#66000000"
                    actionBgColorDark = "#66000000"
                    closeKey?.let {
                        actionIcon = it
                        actionIconDark = it
                    }
                    action = createAction("key_disconnect", disconnectAction)
                }
            }
        }

        val notification = Notification.Builder(context, "HyperPILL$address")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setWhen(0L)
            .setTicker(alias)
            .setOnlyAlertOnce(true)
            .setContentTitle(alias)
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .setDeleteIntent(buildDeleteIntent(context, device))
            .apply { accentColor(context)?.let { setColor(it) } }
            .apply { focusExtras?.let { addExtras(it) } }
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()

        runCatching {
            // Focus notifications MUST be posted for the current user. UserHandle.ALL
            // resolves to appUid=-1 inside SystemUI, which silently discards the island data
            // and leaves a bare notification icon behind.
            nm.notifyAsUser(
                "$NOTIFICATION_TAG_PREFIX$address",
                NOTIFICATION_ID,
                notification,
                android.os.Process.myUserHandle()
            )
            Log.diag("[Notification] posted alias=$alias text=${contentText.replace("\n", "\\n")} aod=$aodText")
        }.onFailure {
            Log.diag("[Notification] post FAILED: ${it}", it)
        }
    }

    fun cancelPodsNotification(context: Context, address: String?) {
        if (address.isNullOrBlank()) return
        activeAddresses.remove(address)
        payloadCache.remove(address)
        restoreTasks.remove(address)?.let { restoreHandler.removeCallbacks(it) }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            nm.cancelAsUser("$NOTIFICATION_TAG_PREFIX$address", NOTIFICATION_ID, android.os.Process.myUserHandle())
            Log.n(TAG, "pods notification cancelled $address")
        }.onFailure {
            Log.w(TAG, "cancel pods notification failed", it)
        }
    }

    /**
     * Called when the headset card was swiped away. Republishing is deferred so the swipe
     * visibly completes; if the headset disconnects meanwhile the restore is dropped.
     */
    fun scheduleRestoreAfterSwipe(device: BluetoothDevice?) {
        if (device == null) return
        val address = runCatching { device.address }.getOrNull() ?: return
        if (!activeAddresses.contains(address)) return
        restoreTasks.remove(address)?.let { restoreHandler.removeCallbacks(it) }
        val task = Runnable {
            restoreTasks.remove(address)
            if (!activeAddresses.contains(address)) return@Runnable
            val cached = payloadCache[address] ?: return@Runnable
            val ctx = hostContext ?: return@Runnable
            Log.diag("[Notification] restoring card after swipe address=$address")
            showPodsNotification(ctx, cached.device, cached.battery)
        }
        restoreTasks[address] = task
        restoreHandler.postDelayed(task, RESTORE_DELAY_MS)
        Log.diag("[Notification] card swiped, will restore in ${RESTORE_DELAY_MS}ms")
    }

    private fun buildDeleteIntent(context: Context, device: BluetoothDevice): PendingIntent? = runCatching {
        val intent = Intent(ACTION_NOTIFICATION_DISMISSED)
            .putExtra("android.bluetooth.device.extra.DEVICE", device)
        PendingIntent.getBroadcast(
            context,
            1,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }.getOrNull()

    private fun accentColor(context: Context): Int? = runCatching {
        val id = context.resources.getIdentifier("system_notification_accent_color", "color", "android")
        if (id == 0) null else context.getColor(id)
    }.getOrNull()

    /** Localised labels come from the bluetooth host's own resources, like the stock card. */
    private fun hostString(context: Context, name: String, fallback: String): String = runCatching {
        val id = context.resources.getIdentifier(name, "string", "com.xiaomi.bluetooth")
        if (id == 0) fallback else context.resources.getString(id)
    }.getOrDefault(fallback)

    private fun buildContentText(context: Context, battery: BatteryParams): String {
        val boxLabel = hostString(context, "miheadset_notification_Box", "C")
        val leftLabel = hostString(context, "miheadset_notification_LeftEar", "L")
        val rightLabel = hostString(context, "miheadset_notification_RightEar", "R")

        val box = battery.case?.takeIf { it.isConnected }?.let {
            "$boxLabel ${it.battery}%" + (if (it.isCharging) " ⚡" else "")
        }
        val left = battery.left?.takeIf { it.isConnected }?.let {
            "$leftLabel ${it.battery}%" + (if (it.isCharging) "⚡" else "")
        }
        val right = battery.right?.takeIf { it.isConnected }?.let {
            "$rightLabel ${it.battery}%" + (if (it.isCharging) "⚡" else "")
        }
        val ears = listOfNotNull(left, right).joinToString("  ")

        // A single-pod device reports no left/right, so without this the text fell through
        // to the "已连接" placeholder and the percentage never reached the user.
        val single = battery.single?.takeIf { it.isConnected }?.let {
            "${it.battery}%" + (if (it.isCharging) "⚡" else "")
        }

        return when {
            box != null && ears.isNotEmpty() -> "$box\n$ears"
            box != null -> box
            ears.isNotEmpty() -> ears
            single != null -> single
            else -> "已连接"
        }
    }

    private fun buildAodText(battery: BatteryParams): String {
        val parts = mutableListOf<String>()
        battery.left?.takeIf { it.isConnected && it.battery > 0 }?.let { parts.add("L ${it.battery}%") }
        battery.right?.takeIf { it.isConnected && it.battery > 0 }?.let { parts.add("R ${it.battery}%") }
        if (parts.isEmpty()) {
            battery.single?.takeIf { it.isConnected && it.battery > 0 }?.let { parts.add("${it.battery}%") }
        }
        return parts.joinToString(" | ")
    }

    /**
     * Round translucent chip with a stroked X, matching the Miuix close glyph. The circle is
     * baked into the bitmap as well as passed as actionBgColor because some HyperOS builds
     * ignore the JSON colour for type=0 actions.
     */
    private fun buildCloseButton(context: Context): Icon? = runCatching {
        val density = context.resources.displayMetrics.density
        val size = (20f * density).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66000000
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, bg)
        val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = android.graphics.Paint.Style.STROKE
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeWidth = size * 0.055f
        }
        val pad = size * 0.34f
        canvas.drawLine(pad, pad, size - pad, size - pad, stroke)
        canvas.drawLine(size - pad, pad, pad, size - pad, stroke)
        Icon.createWithBitmap(bitmap)
    }.getOrNull()

    private fun buildDisconnectAction(context: Context, device: BluetoothDevice, address: String): Notification.Action {
        val bundle = Bundle().apply { putParcelable("Device", device) }
        val intent = Intent("com.android.bluetooth.headset.notification").apply {
            putExtra("btData", bundle)
            putExtra("disconnect", "1")
            setIdentifier("HyperPILL$address")
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            2,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return Notification.Action.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_delete),
            "断开",
            pendingIntent
        ).build()
    }
}
