package com.karin.hyperpill.pods

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.os.Handler
import android.os.Looper
import com.karin.hyperpill.hook.ConfigManager
import com.karin.hyperpill.hook.Log
import java.util.concurrent.atomic.AtomicBoolean

object HyperPILLAction {
    const val ACTION_PODS_CONNECTED = "com.karin.hyperpill.action.pods_connected"
    const val ACTION_PODS_DISCONNECTED = "com.karin.hyperpill.action.pods_disconnected"
    const val ACTION_PODS_BATTERY_CHANGED = "com.karin.hyperpill.action.pods_battery_changed"
    const val ACTION_PODS_CONFIG_CHANGED = "com.karin.hyperpill.action.pods_config_changed"
    const val ACTION_APPLY_CONFIG = "com.karin.hyperpill.action.apply_config"
    const val ACTION_REFRESH_STATUS = "com.karin.hyperpill.action.refresh_status"

    /**
     * Sent by the hook injected into the official MOONDROP app while it is running.
     *
     * The Bluetooth process uses it as a liveness lease: while it keeps arriving, the
     * official app owns the earbud's single RFCOMM channel and this module steps aside.
     */
    const val ACTION_OFFICIAL_APP_PRESENCE = "com.karin.hyperpill.action.official_app_presence"

    /** Package name of the sender, so a stale or foreign broadcast can be rejected. */
    const val EXTRA_OFFICIAL_APP_PACKAGE = "com.karin.hyperpill.extra.official_app_package"
}

data class PodParams(
    val battery: Int,
    val isCharging: Boolean,
    val isConnected: Boolean,
    val unused: Int = 0
)

data class BatteryParams(
    val left: PodParams? = null,
    val right: PodParams? = null,
    val case: PodParams? = null,
    val single: PodParams? = null
)

/**
 * Builds a pod reading from a raw protocol level byte.
 *
 * The headset reports a level byte of 0 while a pod is settling -- taking it out of the
 * case, re-establishing its link, or right after the RFCOMM stream is rebuilt -- and then
 * sends the real value one poll later. 0 is not a usable percentage for a pod that is
 * reporting at all (a genuinely flat pod still reports a small nonzero byte), so surfacing
 * it as "0%" told the user an earbud was empty when it was not. Returning null makes the
 * pod read as "no reading yet" and leaves null handling to each consumer.
 */
private fun podReading(level: Int?): PodParams? =
    level?.takeIf { it > 0 }?.let { PodParams(it, false, true) }

/**
 * Runs inside the Android Bluetooth process.
 * Opens a GAIA RFCOMM connection to Pill/OBA and broadcasts battery state to
 * Xiaomi Bluetooth / MiLink / Settings so later steps can feed the system UI.
 */
@SuppressLint("MissingPermission", "StaticFieldLeak")
object PillSystemController {

    private const val TAG = "HyperPILL-System"
    private const val BATTERY_POLL_INTERVAL_MS = 30_000L

    /**
     * How long after a connect the battery readings are held back before the first publish.
     *
     * The answer the headset gives immediately after RFCOMM comes up is a stale snapshot of
     * the previous session: measured 01 5A 02 00 -> L=90, R=0 while both pods were full,
     * turning into 01 64 02 64 later. The system UI renders whatever it is handed first, so
     * the focus island and the headset notification popped up showing the wrong pair of
     * percentages and corrected themselves afterwards.
     *
     * Repeated connects showed the headset ramps up instead of jumping straight to the real
     * level: right pod went 80 -> 90 -> 90 -> 90 -> 100, and the real pair only arrived
     * between 1.5s and 4.0s after RFCOMM came up (1.5s, 3.1s and 4.0s in three consecutive
     * captures). A single fixed deadline below that spread therefore published the stale
     * level roughly half the time, which is what made the flicker come back in daily use.
     * The deadline is now set above the observed worst case and the island simply appears a
     * little later with the correct numbers, instead of appearing at once with a wrong pair.
     *
     * Later captures narrowed the spread: the stale pair was replayed for 0.8s, 13ms and 0.9s
     * before the real level arrived, so the worst case is just under a second. 2.8s keeps
     * better than 1.5x headroom over that while cutting the island delay nearly in half.
     */
    private const val BATTERY_SETTLE_MS = 2_800L

    /**
     * Packages the pod-state broadcasts are addressed to.
     *
     * The module runs in several processes at once, and a broadcast sent with
     * setPackage(pkg) is only delivered to receivers inside pkg, so every consumer has to
     * be listed by name. com.karin.hyperpill is the module's own UI process: without it the
     * activity is never told that a session is already up and keeps showing a disconnected
     * state until the user taps connect by hand.
     */
    private val BROADCAST_TARGETS = listOf(
        "com.xiaomi.bluetooth",
        "com.milink.service",
        "com.android.settings",
        "com.karin.hyperpill"
    )

    /**
     * Packages that can host a live controller session.
     *
     * The activity runs in com.karin.hyperpill, but the UI process never owns a session:
     * PillViewModel.connect() opens a plain PillClient, and the only caller of
     * PillSystemController.connect() is HeadsetStateDispatcher, which HookEntry loads for
     * com.android.bluetooth only. Addressing outgoing control broadcasts to the module's own
     * package therefore reached a controller that had no socket and silently dropped every
     * write, which is why the device page stayed read-only while the system auto-connected
     * and only worked after a manual disconnect + tap-connect (that tap creates a local
     * client, so the client-first setters short-circuit before this path is used).
     */
    val CONTROL_TARGET_PACKAGES = listOf(
        "com.android.bluetooth",
        "com.xiaomi.bluetooth"
    )

    private val connected = AtomicBoolean(false)
    private var context: Context? = null
    private var device: BluetoothDevice? = null
    private var client: PillClient? = null
    private var pollThread: Thread? = null
    private var currentBattery: BatteryParams? = null

    /**
     * Last voice configuration read from the headset.
     *
     * The UI sends a partial update (it may change only the toggle or only the level), and
     * the GAIA setter needs all three fields at once, so the missing ones are filled from
     * the most recent read rather than being guessed as zero.
     */
    private var currentVoiceConf: VoiceConf? = null
    private var receiverRegistered = false

    /** Uptime deadline before which battery readings are held back; 0 means publish at once. */
    private var settleUntilMs = 0L

    /** Newest reading captured during the settle window, published when the window closes. */
    private var pendingBattery: BatteryParams? = null

    /** How many times the settle deadline was pushed back because nothing had answered yet. */
    private var settleRetries = 0

    /** Uptime of the current connect, used to timestamp frame diagnostics as +Nms. */
    private var sessionStartMs = 0L

    /**
     * Backoff for re-opening a session that died while the headset stayed connected.
     *
     * The only reconnect trigger used to be the A2DP connection event. If the RFCOMM handshake
     * failed while A2DP stayed up -- a socket still held by the previous session, a transient
     * "no channels available", a SecurityException from a revoked permission -- nothing ever
     * asked again: no frames, never a publish, so the headset notification and the focus island
     * both stayed away for the whole time the pods remained connected, and everything came back
     * only after the user put the pods away and connected them again. That is exactly the
     * "今天既没有通知也没有灵动岛" report. The watchdog walks this list while the Bluetooth layer
     * still reports the device as connected, then stands down and waits for the next event.
     */
    private val reconnectBackoffMs = listOf(3_000L, 6_000L, 12_000L, 24_000L, 45_000L)

    /** How many watchdog reconnects were already spent on the current link. */
    private var reconnectAttempts = 0

    /** Invalidates a queued watchdog run when a newer session replaces it. */
    private var reconnectToken = 0L

    /**
     * True while the RFCOMM channel has been handed to the official MOONDROP app.
     *
     * The earbud accepts a single SPP client. When the user opens the official app it
     * opens the same channel, and two clients fight over it: reads return -1, both sides
     * push conflicting control frames, and the battery values on the system UI start
     * jumping. While the official app is alive this module therefore stops owning the
     * socket entirely instead of competing for it.
     */
    private var yielded = false

    /** Loop that re-evaluates the lease while the module is standing aside. */
    private var yieldWatch: Runnable? = null

    /**
     * Session details kept across a yield.
     *
     * disconnectInternal() clears the live session, but handing control back needs the
     * same device and context to reopen it. Keeping them here means control returns by
     * itself when the official app closes, instead of waiting for the user to reconnect
     * the earbuds by hand.
     */
    private var yieldedDevice: BluetoothDevice? = null
    private var yieldedContext: Context? = null
    private var yieldedAddress: String? = null

    /**
     * Uptime of the last presence broadcast received in this process.
     *
     * Held in memory rather than read back from preferences: the broadcast is delivered
     * in-process and is authoritative, and a preference write from another process may
     * not be visible here in time.
     */
    private var officialAppLastSeenMs = 0L

    private val handler = Handler(Looper.getMainLooper())

    /**
     * True when this process already holds a live RFCOMM session for [address].
     *
     * The module is injected into several processes at once (com.android.bluetooth,
     * com.xiaomi.bluetooth, com.karin.hyperpill, ...). Because this controller is an
     * in-process singleton rather than a cross-process one, each of them owns an
     * independent socket for the same SPP UUID; two live sockets evict each other.
     * Callers use this to detect an existing session and reuse it instead of racing it.
     */
    fun isConnectedTo(address: String?): Boolean =
        address != null && connected.get() && device?.address == address

    /**
     * The device this process currently holds a session with, or null.
     *
     * The UI cannot rely on its own paired-device list to name a live session: it is only
     * populated once the user taps refresh, and auto-connect happens entirely inside the
     * hooked bluetooth process. Exposing the controller's own device lets the screen
     * describe a session it never initiated.
     */
    fun connectedDevice(): BluetoothDevice? = if (connected.get()) device else null

    /** Address of the live session, or null. Lets a caller resolve the device itself. */
    fun connectedAddress(): String? = if (connected.get()) device?.address else null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                HyperPILLAction.ACTION_OFFICIAL_APP_PRESENCE -> {
                    val fromPackage = intent.getStringExtra(HyperPILLAction.EXTRA_OFFICIAL_APP_PACKAGE)
                    Log.diag("[Yield] presence broadcast from $fromPackage")
                    noteOfficialAppPresence(fromPackage)
                }

                HyperPILLAction.ACTION_REFRESH_STATUS -> {
                    Log.d(TAG, "refresh status requested")
                    // Re-announce the session before querying. Receivers that hooked in
                    // after the original connected broadcast (process restart, APK update,
                    // module reload) would otherwise never learn the address and would drop
                    // every battery event that follows.
                    val d = device
                    if (connected.get() && d != null) {
                        Log.diag("[Controller] refresh -> re-announcing connected ${d.address}")
                        sendConnectedBroadcast(d)
                    }
                    queryBattery()
                }

                HyperPILLAction.ACTION_APPLY_CONFIG -> {
                    Log.diag("[Controller] apply config from UI")
                    applyConfig(intent)
                }
            }
        }
    }

    @Synchronized
    fun connect(context: Context, device: BluetoothDevice) {
        // A connect driven by the Bluetooth stack means a fresh link, so the backoff the
        // watchdog accumulated for the previous one no longer applies.
        reconnectAttempts = 0
        // Check the lease before touching the socket: the official app may already own the
        // channel, in which case opening it here would evict the app instead of cooperating.
        evaluateYield()
        connectInternal(context, device)
    }

    /**
     * True when the official app currently owns the earbud channel.
     *
     * Every entry point that would touch the socket consults this first. Without the
     * guard the module would reopen the channel on the next A2DP event and fight the
     * official app for it, which is exactly the conflict this feature exists to avoid.
     */
    fun isYielded(): Boolean = yielded

    /**
     * Records that the official app is alive and re-evaluates whether to stand aside.
     *
     * Called from the presence broadcast and from the lease watch loop.
     */
    @Synchronized
    fun noteOfficialAppPresence(fromPackage: String?) {
        val allowed = ConfigManager.officialAppPackages()
        if (fromPackage == null || allowed.none { it == fromPackage }) {
            Log.diag("[Yield] presence from '$fromPackage' ignored (not in ${allowed})")
            return
        }
        officialAppLastSeenMs = android.os.SystemClock.elapsedRealtime()
        evaluateYield()
    }

    /**
     * Re-evaluates the lease and enters or leaves the yielded state.
     *
     * Idempotent, so it is safe to call from a heartbeat, from a config change, from
     * connect and from the watch loop.
     */
    @Synchronized
    fun evaluateYield() {
        val enabled = ConfigManager.yieldToOfficialApp()
        val now = android.os.SystemClock.elapsedRealtime()
        val lastSeen = if (officialAppLastSeenMs > 0L) officialAppLastSeenMs
        else ConfigManager.officialAppLastSeenMs()
        val alive = com.karin.hyperpill.hook.YieldPolicy.officialAlive(now, lastSeen)
        // While yielded the socket is closed on purpose, so "a session exists" has to count
        // the parked session as well -- otherwise the very act of yielding would look like
        // a disconnect and hand control straight back, opening the socket again in a loop.
        val sessionKnown = (connected.get() && device != null) || (yielded && yieldedDevice != null)
        // The user may have put the earbuds away while the official app was open. In that
        // case there is nothing to hand back: drop the parked session instead of trying to
        // reopen a link that no longer exists.
        if (yielded && !sessionKnown) {
            clearYield()
            return
        }
        if (yielded) {
            // Do NOT probe the parked device's A2DP state here. The check runs on the very
            // A2DP state-change callback that brings the link up, and at that instant the
            // profile state has not propagated yet, so isConnected(A2DP) answers false and
            // the parked session was dropped one frame after it was created -- the module
            // then reopened the socket it had just handed over. A real disconnect is already
            // authoritative: disconnect() clears the yield before anything else runs.
            if (yieldedDevice == null) {
                clearYield()
                return
            }
        }
        val shouldYield = com.karin.hyperpill.hook.YieldPolicy.shouldYield(enabled, alive, sessionKnown)
        Log.diag("[Yield] eval enabled=$enabled alive=$alive session=$sessionKnown lastSeen=$lastSeen age=${now - lastSeen} yielded=$yielded")
        if (shouldYield && !yielded) {
            enterYield()
        } else if (!shouldYield && yielded) {
            leaveYield()
        }
    }

    /**
     * Stops owning the socket so the official app can use it.
     *
     * The session is closed without notifying the host as a disconnect: from the user's
     * point of view the earbuds are still connected, they are merely being driven by the
     * official app now. The notification and island are withdrawn because their last
     * battery snapshot would otherwise freeze on screen as stale information.
     */
    private fun enterYield() {
        yielded = true
        Log.diag("[Yield] control -> official app (lease fresh), releasing RFCOMM")
        // Capture the session before teardown: handing control back has to reopen the very
        // same device, and disconnectInternal() nulls both fields.
        val address = device?.address
        yieldedDevice = device
        yieldedContext = context
        yieldedAddress = address
        // The receiver stays registered: the presence heartbeats that end the yield arrive
        // through it, so unregistering here would make the yield permanent until a restart.
        disconnectInternal(notifyDisconnect = false, scheduleRetry = false, keepReceiver = true)
        runCatching {
            val ctx = yieldedContext
            if (ctx != null) {
                val intent = Intent(HyperPILLAction.ACTION_PODS_DISCONNECTED).apply {
                    putExtra("address", address)
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                }
                ctx.sendBroadcast(Intent(intent).setPackage(ctx.packageName))
                BROADCAST_TARGETS.forEach { pkg -> ctx.sendBroadcast(Intent(intent).setPackage(pkg)) }
            }
        }
        startYieldWatch()
    }

    /** Reopens the channel once the official app is gone. */
    private fun leaveYield() {
        Log.diag("[Yield] official app -> control (lease expired), reopening RFCOMM")
        val ctx = yieldedContext
        val dev = yieldedDevice
        clearYield()
        if (ctx != null && dev != null) {
            connectInternal(ctx, dev)
        }
    }

    /** Re-checks the lease periodically while standing aside, so control returns on its own. */
    private fun startYieldWatch() {
        stopYieldWatch()
        val r = object : Runnable {
            override fun run() {
                if (!yielded) return
                evaluateYield()
                if (yielded) handler.postDelayed(this, com.karin.hyperpill.hook.YieldPolicy.YIELD_CHECK_INTERVAL_MS)
            }
        }
        yieldWatch = r
        handler.postDelayed(r, com.karin.hyperpill.hook.YieldPolicy.YIELD_CHECK_INTERVAL_MS)
    }

    private fun stopYieldWatch() {
        yieldWatch?.let { handler.removeCallbacks(it) }
        yieldWatch = null
    }

    /** Forgets a parked session without reopening it. */
    private fun clearYield() {
        yielded = false
        stopYieldWatch()
        yieldedDevice = null
        yieldedContext = null
        yieldedAddress = null
    }

    @Synchronized
    private fun connectInternal(context: Context, device: BluetoothDevice) {
        Log.diag("[Controller] connect() dev=${device.address} alreadyConnected=${connected.get()} current=${this.device?.address}")
        // The official app owns the channel right now. Reopening here would fight it for the
        // single SPP slot, so the request is refused and the parked session keeps waiting for
        // the lease to expire -- leaveYield() reconnects on its own at that point.
        if (yielded) {
            Log.diag("[Controller]   -> yielded to the official app, refusing to open the channel")
            return
        }
        if (connected.get() && this.device?.address == device.address) {
            Log.diag("[Controller]   -> already connected, no-op")
            return
        }
        Log.diag("[Controller]   -> tearing down previous session before reconnect")
        // This attempt supersedes any watchdog run that is still queued.
        reconnectToken++
        disconnectInternal(scheduleRetry = false)
        this.context = context.applicationContext ?: context
        this.device = device
        connected.set(true)
        registerReceiverIfNeeded()

        // Hold the first battery readings: the headset answers with a boot ramp (R=80 -> 90 ->
        // 90 -> 100) and only reports the real level between 1.5s and 4.0s after RFCOMM comes
        // up. Publishing the early answers made the focus island and the notification open
        // with the wrong percentages and visibly correct themselves right after. The window
        // itself is opened in onConnected(), because the ramp only starts once the socket is
        // live; here the session is merely reset.
        pendingBattery = null
        settleUntilMs = 0L
        settleRetries = 0
        sessionStartMs = android.os.SystemClock.elapsedRealtime()

        sendConnectedBroadcast(device)

        val ctx = this.context
        if (ctx == null) {
            Log.diag("[Controller]   -> FATAL context null after applicationContext fallback")
            return
        }
        val target = device
        Thread {
            try {
                val c = PillClient(target, object : PillClient.Listener {
                    override fun onConnected() {
                        Log.diag("[Controller] RFCOMM connected ${target.address}, querying battery + config")
                        // Open the settle window here: the pods only start ramping once the
                        // socket is up, so the deadline has to count from this instant.
                        val token = sessionStartMs
                        pendingBattery = null
                        settleRetries = 0
                        settleUntilMs = android.os.SystemClock.elapsedRealtime() + BATTERY_SETTLE_MS
                        handler.postDelayed({ flushPendingBattery(token) }, BATTERY_SETTLE_MS + 120L)
                        queryBattery()
                        queryConfig()
                        // The first battery frame after RFCOMM comes up is routinely a
                        // transient: repeated captures show 01 64 02 64 (100/100) once the
                        // link has settled, but the frame issued immediately after connect
                        // is 01 5A 02 00 -> L=90, R=0 even when both pods are full. Without
                        // a retry that transient stayed on screen until the 30s poll, which
                        // read as "battery is wrong on first connect". Re-ask a few times
                        // over the next seconds so the real values land almost immediately.
                        val settleAddress = target.address
                        listOf(300L, 600L, 900L, 1_200L, 1_500L, 1_900L, 2_300L, 2_600L).forEach { delayMs ->
                            handler.postDelayed({
                                if (connected.get() && device?.address == settleAddress) {
                                    Log.d(TAG, "battery re-query after connect (+${delayMs}ms)")
                                    queryBattery()
                                }
                            }, delayMs)
                        }
                        // The official app heartbeats as soon as it starts, which is usually
                        // *before* this socket exists. evaluateYield() saw no session back then
                        // and correctly refused to stand aside; without this re-check the lease
                        // would never be consulted again and the module would keep the channel
                        // the official app is waiting for. Now that a session exists the decision
                        // can finally be made.
                        handler.postDelayed({ evaluateYield() }, 350L)
                    }

                    override fun onFrame(pdu: ByteArray) {
                        handleFrame(pdu)
                    }

                    override fun onError(throwable: Throwable) {
                        Log.diag("[Controller] RFCOMM error: ${throwable.message}", throwable)
                        // connected is set optimistically before the socket exists, so a
                        // failed attempt would otherwise leave it stuck true and make every
                        // later connect() a no-op. Clear it so the next trigger can retry.
                        disconnectInternal()
                    }

                    override fun onDisconnected() {
                        Log.diag("[Controller] RFCOMM disconnected ${target.address}")
                        disconnectInternal()
                    }
                })
                client = c
                c.connect()
            } catch (t: Throwable) {
                Log.diag("[Controller] RFCOMM connect FAILED: ${t.javaClass.simpleName}: ${t.message}", t)
                // connected was set optimistically before the socket existed. Leaving it true
                // here made every later connect() a no-op, so a single synchronous failure
                // (revoked permission, no channels left) silenced the module until the user
                // reconnected the pods by hand. Tear down and let the watchdog retry.
                disconnectInternal()
            }
        }.apply {
            name = "HyperPILL-System-RFCOMM"
            start()
        }

        startPolling()
    }

    @Synchronized
    fun disconnect(context: Context?, device: BluetoothDevice?) {
        // The user ended the session. Any parked hand-back state goes with it: reopening the
        // earbuds later on behalf of a yield the user already cancelled would be a surprise.
        clearYield()
        // A dropped RFCOMM stream tears the session down on its own (onError ->
        // disconnectInternal), which clears this.device. The headset then reports its
        // A2DP disconnect a few seconds later, and a guard of the form
        // "this.device?.address != device.address" evaluates null != address -> true and
        // returns early, so the pods_disconnected broadcast is never sent and the
        // notification plus focus island stay on screen forever. Only skip when a
        // *different* device is still actively connected.
        val current = this.device
        if (device != null && current != null && current.address != device.address) {
            Log.diag("[Controller] disconnect() ignored: ${device.address} != active ${current.address}")
            return
        }
        // Nothing left to tear down, but the host may still be showing the last battery
        // state from a session that already ended. Emit the disconnect anyway so the
        // receiver withdraws it.
        if (!connected.get() && current == null) {
            Log.diag("[Controller] disconnect() after session already cleared, notifying host unconditionally")
            val ctx = context ?: this.context
            if (ctx != null && device != null) {
                sendDisconnectedBroadcast(ctx.applicationContext ?: ctx, device.address, device)
            }
            return
        }
        disconnectInternal(notifyDisconnect = true, scheduleRetry = false)
    }

    private fun disconnectInternal(
        notifyDisconnect: Boolean = false,
        scheduleRetry: Boolean = true,
        keepReceiver: Boolean = false
    ) {
        Log.diag("[Controller] disconnectInternal notify=$notifyDisconnect (client=${client != null} connected=${connected.get()})")
        val oldContext = context
        val oldDevice = device
        connected.set(false)
        pollThread?.interrupt()
        pollThread = null
        runCatching { client?.close() }
        client = null
        currentBattery = null
        pendingBattery = null
        settleUntilMs = 0L
        settleRetries = 0
        if (receiverRegistered && !keepReceiver) {
            runCatching { oldContext?.unregisterReceiver(receiver) }
            receiverRegistered = false
        }
        context = null
        device = null
        if (notifyDisconnect && oldDevice != null && oldContext != null) {
            sendDisconnectedBroadcast(oldContext, oldDevice.address, oldDevice)
        }
        if (scheduleRetry) scheduleReconnect(oldContext, oldDevice)
    }

    /**
     * True while the Bluetooth layer still considers [dev] connected on A2DP.
     *
     * The watchdog must not resurrect a session the user actually ended, so it only retries
     * while the pods are still up. isConnected(profile) is the precise answer; the adapter-wide
     * state is the fallback for builds where that overload is unavailable.
     */
    private fun bluetoothLinkAlive(dev: BluetoothDevice): Boolean =
        runCatching { dev.isConnected(BluetoothProfile.A2DP) }.getOrElse {
            runCatching {
                val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
                adapter?.getProfileConnectionState(BluetoothProfile.A2DP) ==
                    BluetoothProfile.STATE_CONNECTED
            }.getOrDefault(false)
        }

    /**
     * Re-opens the session a few times when it ended although the headset is still connected.
     *
     * Everything downstream of the RFCOMM socket -- battery, notification, focus island -- is
     * produced only after a frame publishes, so a session that fails to come up silences the
     * whole module even though audio keeps working over A2DP. Retrying here is what makes the
     * failure self-heal instead of waiting for the user to reconnect the pods.
     */
    private fun scheduleReconnect(ctx: Context?, dev: BluetoothDevice?) {
        if (ctx == null || dev == null) return
        if (reconnectAttempts >= reconnectBackoffMs.size) {
            Log.diag("[Controller] reconnect watchdog exhausted after $reconnectAttempts attempts, standing down")
            return
        }
        val delay = reconnectBackoffMs[reconnectAttempts]
        reconnectAttempts++
        reconnectToken++
        val token = reconnectToken
        Log.diag("[Controller] reconnect watchdog queued attempt $reconnectAttempts in ${delay}ms for ${dev.address}")
        handler.postDelayed({
            if (token != reconnectToken) return@postDelayed
            if (connected.get()) return@postDelayed
            val stillConnected = bluetoothLinkAlive(dev)
            if (!stillConnected) {
                Log.diag("[Controller] reconnect watchdog stood down, ${dev.address} is no longer connected")
                reconnectAttempts = 0
                return@postDelayed
            }
            Log.diag("[Controller] reconnect watchdog firing attempt $reconnectAttempts for ${dev.address}")
            connectInternal(ctx, dev)
        }, delay)
    }

    private fun sendDisconnectedBroadcast(ctx: Context, address: String?, device: BluetoothDevice?) {
        val base = Intent(HyperPILLAction.ACTION_PODS_DISCONNECTED).apply {
            putExtra("address", address)
            device?.let { putExtra("device", it) }
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        ctx.sendBroadcast(Intent(base).setPackage(ctx.packageName))
        BROADCAST_TARGETS.forEach { pkg ->
            ctx.sendBroadcast(Intent(base).setPackage(pkg))
        }
    }

    private fun registerReceiverIfNeeded() {
        registerReceiverWith(context)
    }

    /**
     * Registers the controller receiver on [ctx].
     *
     * Takes the context explicitly because the receiver has to survive a yield: the session
     * itself is torn down, but the presence heartbeats that end the yield arrive through this
     * very receiver.
     */
    private fun registerReceiverWith(ctx: Context?) {
        if (ctx == null || receiverRegistered) return
        ctx.registerReceiver(
            receiver,
            IntentFilter(HyperPILLAction.ACTION_REFRESH_STATUS).apply {
                addAction(HyperPILLAction.ACTION_APPLY_CONFIG)
                // Needed while standing aside: the lease is refreshed by these broadcasts, and
                // without them the module would only learn about the official app through the
                // preference fallback, which is written from another process.
                addAction(HyperPILLAction.ACTION_OFFICIAL_APP_PRESENCE)
            },
            Context.RECEIVER_EXPORTED
        )
        receiverRegistered = true
    }

    private fun startPolling() {
        pollThread?.interrupt()
        pollThread = Thread {
            while (connected.get()) {
                try {
                    Thread.sleep(BATTERY_POLL_INTERVAL_MS)
                } catch (e: InterruptedException) {
                    break
                }
                if (connected.get()) queryBattery()
            }
        }.apply {
            name = "HyperPILL-System-BatteryPoll"
            start()
        }
    }

    private fun queryBattery() {
        val c = client ?: return
        if (!connected.get()) return
        runCatching {
            c.requestBatteryLevels()
            Log.d(TAG, "battery query sent")
        }.onFailure { t ->
            if (!connected.get()) return@onFailure
            Log.w(TAG, "battery query failed: ${t.message}")
            if (t is java.io.IOException) {
                // Socket is dead (e.g. Pill disconnected while polling). Stop cleanly.
                disconnectInternal()
            }
        }
    }

    /**
     * Asks the headset for its stored configuration and relays the answers to the UI.
     *
     * These queries used to be issued only by the app's own PillClient when the app owned
     * the socket. In the normal path the system side owns it, so nothing ever asked, the
     * UI's gain/EQ/voice/dual-connection fields stayed null, and every control on the device
     * page was disabled. Asking here and broadcasting the values lets the configuring screen
     * show real state and drive the live session.
     */
    private fun queryConfig() {
        val c = client ?: return
        if (!connected.get()) return
        runCatching {
            c.requestGain()
            c.requestEqState()
            c.requestAvailablePreSets()
            c.requestEqSet()
            c.requestOneBringTwoState()
            c.requestOneBringTwoTimeout()
            c.requestVoiceConf()
            Log.d(TAG, "config queries sent")
        }.onFailure { t ->
            if (!connected.get()) return@onFailure
            Log.w(TAG, "config query failed: ${t.message}")
        }
    }

    /**
     * Applies a settings change that the UI asked for.
     *
     * The device page used to write through its own PillClient, which never exists in the
     * normal path because the system side owns the socket -- so every control refused unless
     * the user disconnected and connected by hand. Forwarding the write here lets the screen
     * drive the session that is actually live. Every setter is followed by a fresh read so
     * the UI's optimistic value is corrected by the device.
     */
    private fun applyConfig(intent: Intent) {
        val c = client
        if (c == null || !connected.get()) {
            Log.diag("[Controller] apply config ignored: no live session")
            return
        }
        runCatching {
            when {
                intent.hasExtra("gain_index") ->
                    c.setGain(intent.getIntExtra("gain_index", 0))

                intent.hasExtra("eq_selected") ->
                    c.setEqSet(intent.getIntExtra("eq_selected", 0))

                intent.hasExtra("one_bring_two_enabled") ->
                    c.setOneBringTwoState(intent.getBooleanExtra("one_bring_two_enabled", false))

                intent.hasExtra("one_bring_two_timeout") ->
                    c.setOneBringTwoTimeout(intent.getIntExtra("one_bring_two_timeout", 0))

                intent.hasExtra("voice_enabled") || intent.hasExtra("voice_volume") -> {
                    val current = currentVoiceConf
                    val enabled = intent.getBooleanExtra("voice_enabled", current?.enabled ?: false)
                    val volume = intent.getIntExtra("voice_volume", current?.volume ?: 0)
                    val index = intent.getIntExtra("voice_index", current?.index ?: 0)
                    c.setVoiceConf(enabled, volume, index)
                }

                else -> {
                    Log.diag("[Controller] apply config: no recognised extra")
                    return@runCatching
                }
            }
            Log.diag("[Controller] apply config sent, re-reading")
            queryConfig()
        }.onFailure { t ->
            Log.diag("[Controller] apply config FAILED: ${t.message}", t)
        }
    }

    private fun handleFrame(pdu: ByteArray) {
        val command = GaiaProtocol.commandValueOf(pdu)
        val type = (command shr 7) and 0x03
        val feature = (command shr 9) and 0x7F
        val cmd = command and 0x7F
        // TEMP DIAGNOSTIC: timestamp every battery-related frame so the settle behaviour can
        // be traced against the query schedule. Every type is logged, including the pushes the
        // response-only branch below drops.
        if (feature == GaiaProtocol.FEATURE_BATTERY) {
            val elapsed = if (sessionStartMs == 0L) 0L
            else android.os.SystemClock.elapsedRealtime() - sessionStartMs
            Log.diag("[Frame] +${elapsed}ms type=$type cmd=$cmd hex=${pdu.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }}")
        }
        if (type != GaiaProtocol.TYPE_RESPONSE) return

        if (feature == GaiaProtocol.FEATURE_BATTERY && cmd == GaiaProtocol.CMD_GET_BATTERY_LEVELS) {
            val levels = GaiaProtocol.parseBatteryLevels(GaiaProtocol.payloadOf(pdu))
            val battery = BatteryParams(
                left = podReading(levels[GaiaProtocol.BATTERY_LEFT]),
                right = podReading(levels[GaiaProtocol.BATTERY_RIGHT]),
                case = podReading(levels[GaiaProtocol.BATTERY_CHARGER_CASE]),
                single = podReading(levels[GaiaProtocol.BATTERY_SINGLE_DEVICE])
            )
            Log.diag("[Controller] battery L=${battery.left?.battery ?: "--"} R=${battery.right?.battery ?: "--"} C=${battery.case?.battery ?: "--"} single=${battery.single?.battery ?: "--"}")
            stageBattery(battery)
            return
        }

        handleConfigFrame(feature, cmd, GaiaProtocol.payloadOf(pdu))
    }

    /**
     * Relays a configuration answer to whoever is showing the device page.
     *
     * Only the values that have a parser are forwarded; anything else is ignored so an
     * unrecognised or newer command cannot corrupt the UI's cached state.
     */
    private fun handleConfigFrame(feature: Int, cmd: Int, payload: ByteArray) {
        val values = android.os.Bundle()
        var recognised = true
        when {
            feature == GaiaProtocol.FEATURE_DAC_GAIN && cmd == GaiaProtocol.CMD_GET_GAIN ->
                values.putInt("gain_index", GaiaProtocol.parseGainIndex(payload))

            feature == GaiaProtocol.FEATURE_MUSIC_PROCESSING && cmd == GaiaProtocol.CMD_GET_EQ_STATE ->
                values.putInt("eq_state", GaiaProtocol.parseEqState(payload))

            feature == GaiaProtocol.FEATURE_MUSIC_PROCESSING && cmd == GaiaProtocol.CMD_GET_AVAILABLE_EQ_PRE_SETS -> {
                val presets = GaiaProtocol.parseAvailablePreSets(payload)
                values.putIntArray("eq_presets", presets.toIntArray())
            }

            feature == GaiaProtocol.FEATURE_MUSIC_PROCESSING && cmd == GaiaProtocol.CMD_GET_EQ_SET ->
                values.putInt("eq_selected", GaiaProtocol.parseEqSet(payload))

            feature == GaiaProtocol.FEATURE_ONEBRINGTWO && cmd == GaiaProtocol.CMD_GET_ONEBRINGTWO_STATE ->
                values.putBoolean("one_bring_two_enabled", GaiaProtocol.parseOneBringTwoState(payload))

            feature == GaiaProtocol.FEATURE_ONEBRINGTWO && cmd == GaiaProtocol.CMD_GET_ONEBRINGTWO_TIMEOUT ->
                values.putInt("one_bring_two_timeout", GaiaProtocol.parseOneBringTwoTimeout(payload))

            feature == GaiaProtocol.FEATURE_VOICE && cmd == GaiaProtocol.CMD_GET_VOICE_CONF ->
                GaiaProtocol.parseVoiceConf(payload)?.let {
                    currentVoiceConf = it
                    values.putBoolean("voice_enabled", it.enabled)
                    values.putInt("voice_volume", it.volume)
                    values.putInt("voice_index", it.index)
                } ?: run { recognised = false }

            else -> recognised = false
        }
        if (!recognised) {
            Log.d(TAG, "unhandled config response feature=$feature cmd=$cmd")
            return
        }
        Log.diag("[Config] feature=$feature cmd=$cmd -> ${values.keySet().joinToString()}")
        sendConfigBroadcast(values)
    }

    private fun sendConfigBroadcast(values: android.os.Bundle) {
        val ctx = context ?: return
        val base = Intent(HyperPILLAction.ACTION_PODS_CONFIG_CHANGED).apply {
            putExtras(values)
            device?.address?.let { putExtra("address", it) }
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        ctx.sendBroadcast(Intent(base).setPackage(ctx.packageName))
        BROADCAST_TARGETS.forEach { pkg ->
            ctx.sendBroadcast(Intent(base).setPackage(pkg))
        }
    }

    private fun sendConnectedBroadcast(device: BluetoothDevice) {
        val ctx = context ?: return
        val name = runCatching { device.alias ?: device.name }.getOrNull() ?: device.address
        val intent = Intent(HyperPILLAction.ACTION_PODS_CONNECTED).apply {
            putExtra("address", device.address)
            putExtra("device_name", name)
            putExtra("device", device)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        ctx.sendBroadcast(intent.setPackage(ctx.packageName))
        BROADCAST_TARGETS.forEach { pkg ->
            ctx.sendBroadcast(Intent(intent).setPackage(pkg))
        }
    }

    /**
     * Queues a reading, or publishes it immediately when no settle window is open.
     *
     * A reading captured inside the window is only remembered: every later frame replaces
     * the previous one, so the value that eventually reaches the system UI is the freshest
     * one obtained during settling rather than the stale first answer.
     */
    private fun stageBattery(battery: BatteryParams) {
        val remaining = settleUntilMs - android.os.SystemClock.elapsedRealtime()
        if (remaining > 0L) {
            pendingBattery = battery
            Log.d(
                TAG,
                "battery held ${remaining}ms before settle L=${battery.left?.battery ?: "--"} R=${battery.right?.battery ?: "--"}"
            )
            return
        }
        publishBattery(battery)
    }

    /** Publishes the freshest reading captured during the settle window, if any. */
    private fun flushPendingBattery(token: Long) {
        // A flush scheduled for a previous session must never publish into the current one.
        if (token != sessionStartMs) return
        val held = pendingBattery
        if (held == null) {
            // Nothing answered inside the window. Keep holding instead of letting the next
            // frame through unchecked, and look again shortly.
            if (connected.get() && settleRetries < 4) {
                settleRetries++
                settleUntilMs = android.os.SystemClock.elapsedRealtime() + 1_200L
                handler.postDelayed({ flushPendingBattery(token) }, 1_200L + 120L)
                Log.diag("[Controller] settle window extended, no reading yet (retry $settleRetries)")
                return
            }
            pendingBattery = null
            settleUntilMs = 0L
            settleRetries = 0
            Log.diag("[Controller] settle window closed with no reading, giving up")
            return
        }
        pendingBattery = null
        settleUntilMs = 0L
        settleRetries = 0
        if (!connected.get()) {
            Log.d(TAG, "settle window closed while disconnected, dropping held reading")
            return
        }
        Log.diag(
            "[Controller] settle window closed, publishing L=${held.left?.battery ?: "--"} R=${held.right?.battery ?: "--"}"
        )
        publishBattery(held)
        // The pods settle before the deadline in every capture so far, but a slow one would
        // otherwise keep the wrong pair on screen until the 30s poll. Ask once more right
        // after publishing so a late correction lands in seconds.
        val verifyAddress = device?.address
        handler.postDelayed({
            if (connected.get() && device?.address == verifyAddress) queryBattery()
        }, 1_500L)
    }

    private fun publishBattery(battery: BatteryParams) {
        currentBattery = battery
        // The link produced a real reading, so the watchdog's budget starts over.
        reconnectAttempts = 0
        reconnectToken++
        sendBatteryBroadcast(battery)
    }

    private fun sendBatteryBroadcast(battery: BatteryParams) {
        val ctx = context ?: return
        val base = Intent(HyperPILLAction.ACTION_PODS_BATTERY_CHANGED).apply {
            device?.address?.let { putExtra("address", it) }
            device?.let { d ->
                putExtra("device_name", runCatching { d.alias ?: d.name }.getOrNull() ?: d.address)
                putExtra("device", d)
            }
            putExtra("left_battery", battery.left?.battery ?: 0)
            putExtra("left_connected", battery.left?.isConnected == true)
            putExtra("right_battery", battery.right?.battery ?: 0)
            putExtra("right_connected", battery.right?.isConnected == true)
            putExtra("case_battery", battery.case?.battery ?: 0)
            putExtra("case_connected", battery.case?.isConnected == true)
            putExtra("single_battery", battery.single?.battery ?: 0)
            putExtra("single_connected", battery.single?.isConnected == true)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        ctx.sendBroadcast(Intent(base).setPackage(ctx.packageName))
        BROADCAST_TARGETS.forEach { pkg ->
            ctx.sendBroadcast(Intent(base).setPackage(pkg))
        }
    }
}
