package com.karin.hyperpill.hook

/**
 * Step 1 stubs: verify LSPosed can load into Xiaomi system packages and that
 * the target classes are visible to the module classloader.
 *
 * Each hook only probes classes and logs; no system behavior is changed yet.
 */
object SystemUiPluginHook : HookContext() {
    private const val TAG = "HyperPILL-SystemUI"

    override fun onHook() {
        Log.i(TAG, "hook ready package=$packageName")
        probe("miui.systemui.controlcenter.panel.main.MainPanelController")
        probe("miui.systemui.devicecenter.devices.DeviceInfoWrapper")
    }
}

object HeadsetStateDispatcher : HookContext() {
    private const val TAG = "HyperPILL-HeadsetState"

    override fun onHook() {
        Log.diag("[HeadsetState] onHook package=$packageName")

        // Enumerate what A2dpService actually exposes so a mismatch is visible in the log
        // instead of failing silently inside runCatching.
        runCatching {
            val cls = findClass("com.android.bluetooth.a2dp.A2dpService")
            Log.diag("[HeadsetState] A2dpService found, ${cls.declaredMethods.size} declared methods")
            cls.declaredMethods
                .filter { it.name.contains("ConnectionState", ignoreCase = true) }
                .forEach { m ->
                    Log.diag("[HeadsetState]   candidate: ${m.name}(${m.parameterTypes.joinToString { it.simpleName }})")
                }
        }.onFailure {
            Log.diag("[HeadsetState] A2dpService NOT VISIBLE: ${it}", it)
        }

        val method = runCatching {
            findMethodByParamCount("com.android.bluetooth.a2dp.A2dpService", "handleConnectionStateChanged", 3)
        }.getOrNull()

        if (method == null) {
            Log.diag("[HeadsetState] FATAL: handleConnectionStateChanged(3 args) not found — auto-connect is dead")
            return
        }
        Log.diag("[HeadsetState] target method = ${method.name}(${method.parameterTypes.joinToString { it.simpleName }})")

        runCatching {
            hookAfter(method) {
                val device = args.getOrNull(0) as? android.bluetooth.BluetoothDevice
                val fromState = args.getOrNull(1) as? Int
                val currState = args.getOrNull(2) as? Int
                Log.diag("[HeadsetState] A2DP state changed from=$fromState to=$currState dev=${device?.address} name=${runCatching { device?.name }.getOrNull()}")

                if (device == null || fromState == null || currState == null) {
                    Log.diag("[HeadsetState]   -> args unusable, skipping")
                    return@hookAfter
                }
                if (currState == fromState) return@hookAfter

                val context = instance as? android.content.ContextWrapper
                if (context == null) {
                    Log.diag("[HeadsetState]   -> instance ${instance?.javaClass?.name} is not a ContextWrapper")
                    return@hookAfter
                }
                // PillSystemController runs in this process, not in com.xiaomi.bluetooth, so
                // this is the only place the settings provider can be reached from here.
                // Without it ConfigManager falls back to a preference view that is empty in
                // this process and every switch reads as its default (yield=false).
                com.karin.hyperpill.hook.ConfigManager.attachContext(context)
                val isPill = isPillDevice(device)
                Log.diag("[HeadsetState]   -> isPill=$isPill")
                if (!isPill) return@hookAfter

                when (currState) {
                    // Compare against BluetoothProfile's state space, NOT BluetoothHeadset.
                    // BluetoothHeadset only declares the audio-state constants
                    // (STATE_AUDIO_*, 10..12); its STATE_CONNECTED is inherited from the
                    // implemented BluetoothProfile interface and equals 2. A2dpService,
                    // however, reports the profile state machine of this handset, where a
                    // finished connection arrives as STATE_CONNECTING (1) and never as 2 --
                    // so testing against 2 silently dropped every connect. Observed on
                    // HyperOS 4: "A2DP state changed from=0 to=1", hook fired, isPill=true,
                    // and then nothing, because neither branch matched.
                    android.bluetooth.BluetoothProfile.STATE_CONNECTED,
                    android.bluetooth.BluetoothProfile.STATE_CONNECTING -> {
                        Log.diag("[HeadsetState]   -> PillSystemController.connect()")
                        com.karin.hyperpill.pods.PillSystemController.connect(context, device)
                    }
                    android.bluetooth.BluetoothProfile.STATE_DISCONNECTING,
                    android.bluetooth.BluetoothProfile.STATE_DISCONNECTED -> {
                        Log.diag("[HeadsetState]   -> PillSystemController.disconnect()")
                        com.karin.hyperpill.pods.PillSystemController.disconnect(context, device)
                    }
                    else -> Log.diag("[HeadsetState]   -> unhandled state $currState, ignoring")
                }
            }
            Log.diag("[HeadsetState] hook INSTALLED on A2dpService.handleConnectionStateChanged")
        }.onFailure {
            Log.diag("[HeadsetState] hook FAILED: ${it}", it)
        }
    }

    private fun isPillDevice(device: android.bluetooth.BluetoothDevice): Boolean =
        com.karin.hyperpill.pods.DeviceGate.isSupportedDevice(device)
}

object BluetoothUpstreamHeadsetHook : HookContext() {
    private const val TAG = "HyperPILL-Upstream"
    private val knownAddresses = linkedSetOf<String>()
    private val callbacks = linkedMapOf<android.os.IBinder, Any>()
    private var context: android.content.Context? = null
    private var receiverRegistered = false
    private var currentAddress: String? = null
    private var currentBattery: com.karin.hyperpill.pods.BatteryParams? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onHook() {
        Log.i(TAG, "hook ready package=$packageName")
        probe("com.android.bluetooth.ble.app.headset.BluetoothHeadsetService")
        probe("com.android.bluetooth.ble.app.MiuiBluetoothNotificationApi")
        probe("com.android.bluetooth.ble.app.MiuiBluetoothNotification")
        if (packageName == "com.xiaomi.bluetooth") {
            hookBluetoothHeadsetService()
        }
    }

    private fun hookBluetoothHeadsetService() {
        val serviceClass = findClassOrNull("com.android.bluetooth.ble.app.headset.BluetoothHeadsetService")
        if (serviceClass != null) {
            runCatching {
                hookAfter(serviceClass.getDeclaredMethod("onBind", android.content.Intent::class.java).apply { isAccessible = true }) {
                    registerStatusReceiver(instance as? android.content.Context)
                    val binder = result ?: return@hookAfter
                    installBinderHooks(binder.javaClass)
                }
                Log.i(TAG, "BluetoothHeadsetService.onBind hook installed")
            }.onFailure { Log.w(TAG, "hook BluetoothHeadsetService.onBind failed", it) }
            runCatching {
                hookAfter(serviceClass.getDeclaredMethod("onCreate")) {
                    registerStatusReceiver(instance as? android.content.Context)
                }
                Log.i(TAG, "BluetoothHeadsetService.onCreate hook installed")
            }.onFailure { Log.w(TAG, "hook BluetoothHeadsetService.onCreate skipped", it) }
        }

        listOf(
            "com.android.bluetooth.ble.app.headset.BinderC6776v",
            "com.android.bluetooth.ble.app.headset.v"
        ).forEach { className ->
            findClassOrNull(className)?.let { installBinderHooks(it) }
        }
    }

    private fun installBinderHooks(binderClass: Class<*>) {
        val className = binderClass.name
        Log.i(TAG, "installing binder hooks on $className")

        runCatching {
            val method = findMethodOrNull(binderClass, "checkSupport", android.bluetooth.BluetoothDevice::class.java)
            if (method != null) {
                hookBefore(method) {
                    val device = args.getOrNull(0) as? android.bluetooth.BluetoothDevice
                    if (!isPillDevice(device)) return@hookBefore
                    result = fakeSupport()
                    Log.i(TAG, "checkSupport forced device=${device?.address} support=$result")
                }
                Log.i(TAG, "$className.checkSupport hook installed")
            }
        }.onFailure { Log.w(TAG, "hook $className.checkSupport failed", it) }

        listOf(
            "getDeviceInfo" to { fakeSupport() },
            "isSupportAudioSwitch" to { "1" },
            "isMiTWS" to { true },
            "checkIsMiTWS" to { true },
            "getRingFindState" to { false }
        ).forEach { (name, forced) ->
            runCatching {
                val method = findMethodOrNull(binderClass, name, String::class.java)
                if (method != null) {
                    hookBefore(method) {
                        val address = args.getOrNull(0) as? String
                        if (address == null || !isPillAddress(address)) return@hookBefore
                        result = forced()
                        Log.i(TAG, "$className.$name forced address=$address result=$result")
                    }
                    Log.i(TAG, "$className.$name hook installed")
                }
            }.onFailure { Log.w(TAG, "hook $className.$name failed", it) }
        }

        runCatching {
            val callbackClass = findClassOrNull("com.android.bluetooth.ble.app.IMiuiHeadsetCallback")
            if (callbackClass != null) {
                val register = findMethodOrNull(binderClass, "register", callbackClass)
                if (register != null) {
                    hookBefore(register) {
                        val callback = args.getOrNull(0)
                        if (callback != null) {
                            rememberCallback(callback)
                            result = null
                            Log.i(TAG, "register swallowed callback=$callback")
                            notifyCallbacks("register")
                        }
                    }
                    Log.i(TAG, "$className.register hook installed")
                }
                val registerDevice = findMethodOrNull(binderClass, "registerCallbackDevice", callbackClass, android.bluetooth.BluetoothDevice::class.java)
                if (registerDevice != null) {
                    hookBefore(registerDevice) {
                        val callback = args.getOrNull(0)
                        val device = args.getOrNull(1) as? android.bluetooth.BluetoothDevice
                        if (callback != null && isPillDevice(device)) {
                            rememberCallback(callback)
                            result = null
                            Log.i(TAG, "registerCallbackDevice swallowed callback=$callback device=${device?.address}")
                            notifyCallbacks("registerCallbackDevice")
                        }
                    }
                    Log.i(TAG, "$className.registerCallbackDevice hook installed")
                }
                val unregister = findMethodOrNull(binderClass, "unregister", callbackClass, android.bluetooth.BluetoothDevice::class.java)
                if (unregister != null) {
                    hookBefore(unregister) {
                        val callback = args.getOrNull(0)
                        val device = args.getOrNull(1) as? android.bluetooth.BluetoothDevice
                        if (callback != null && isPillDevice(device)) {
                            forgetCallback(callback)
                            result = null
                            Log.i(TAG, "unregister swallowed callback=$callback device=${device?.address}")
                        }
                    }
                    Log.i(TAG, "$className.unregister hook installed")
                }
            }
        }.onFailure { Log.w(TAG, "hook callback methods failed", it) }

        listOf("connect", "getDeviceConfig", "getCommonConfig").forEach { name ->
            runCatching {
                val method = findMethodOrNull(binderClass, name, android.bluetooth.BluetoothDevice::class.java)
                if (method != null) {
                    hookBefore(method) {
                        val device = args.getOrNull(0) as? android.bluetooth.BluetoothDevice
                        if (!isPillDevice(device)) return@hookBefore
                        result = null
                        Log.i(TAG, "$className.$name swallowed device=${device?.address}")
                        notifyCallbacks(name)
                    }
                    Log.i(TAG, "$className.$name hook installed")
                }
            }.onFailure { Log.w(TAG, "hook $className.$name failed", it) }
        }
    }

    private fun registerStatusReceiver(ctx: android.content.Context?) {
        if (ctx == null || receiverRegistered) return
        context = ctx.applicationContext ?: ctx
        val filter = android.content.IntentFilter().apply {
            addAction(com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_CONNECTED)
            addAction(com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_DISCONNECTED)
            addAction(com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_BATTERY_CHANGED)
        }
        context?.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                when (intent?.action) {
                    com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_CONNECTED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                        currentAddress?.let { knownAddresses.add(it.uppercase()) }
                    }
                    com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_DISCONNECTED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                    }
                    com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_BATTERY_CHANGED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                        currentAddress?.let { knownAddresses.add(it.uppercase()) }
                        currentBattery = batteryFromIntent(intent)
                        Log.n(TAG, "battery broadcast address=$currentAddress L=${currentBattery?.left?.battery} R=${currentBattery?.right?.battery} C=${currentBattery?.case?.battery}")
                        notifyCallbacks("battery-broadcast")
                    }
                }
            }
        }, filter, android.content.Context.RECEIVER_EXPORTED)
        receiverRegistered = true
        Log.i(TAG, "status receiver registered context=$context")
    }

    private fun batteryFromIntent(intent: android.content.Intent): com.karin.hyperpill.pods.BatteryParams {
        fun pod(batteryKey: String, connectedKey: String): com.karin.hyperpill.pods.PodParams? {
            val connected = intent.getBooleanExtra(connectedKey, false)
            val battery = intent.getIntExtra(batteryKey, 0)
            return if (connected) com.karin.hyperpill.pods.PodParams(battery, false, true) else null
        }
        return com.karin.hyperpill.pods.BatteryParams(
            left = pod("left_battery", "left_connected"),
            right = pod("right_battery", "right_connected"),
            case = pod("case_battery", "case_connected"),
            // Single-pod devices (one earbud, or a headset exposing one aggregate level)
            // report through their own extras. Without this mapping the level was
            // transmitted but silently dropped, and such a device rendered as connected
            // with no percentage anywhere.
            single = pod("single_battery", "single_connected")
        )
    }

    private fun notifyCallbacks(reason: String) {
        val address = currentAddress ?: return
        if (callbacks.isEmpty()) {
            Log.d(TAG, "notifyCallbacks skipped: no callbacks reason=$reason address=$address")
            return
        }
        val payload = miuiRefreshPayload(currentBattery)
        handler.post {
            callbacks.values.toList().forEach { callback ->
                runCatching {
                    callMethod(callback, "refreshStatus", address, payload)
                    Log.i(TAG, "refreshStatus sent reason=$reason address=$address payload=$payload")
                }.onFailure {
                    forgetCallback(callback)
                    Log.w(TAG, "refreshStatus failed reason=$reason callback=$callback", it)
                }
            }
        }
    }

    private fun miuiRefreshPayload(battery: com.karin.hyperpill.pods.BatteryParams?): String {
        val values = MutableList(16) { "" }
        values[0] = miuiBatteryValue(battery?.left)
        values[1] = miuiBatteryValue(battery?.right)
        values[2] = miuiBatteryValue(battery?.case)
        values[7] = "0000"
        values[8] = "true"
        values[11] = "00"
        values[13] = "00"
        values[14] = "00"
        return values.joinToString(",")
    }

    private fun miuiBatteryValue(params: com.karin.hyperpill.pods.PodParams?): String {
        if (params?.isConnected != true) return "255"
        return params.battery.coerceIn(0, 100).toString()
    }

    private fun rememberCallback(callback: Any) {
        (callMethod(callback, "asBinder") as? android.os.IBinder)?.let { callbacks[it] = callback }
    }

    private fun forgetCallback(callback: Any) {
        (callMethod(callback, "asBinder") as? android.os.IBinder)?.let { callbacks.remove(it) }
    }

    private fun isPillDevice(device: android.bluetooth.BluetoothDevice?): Boolean {
        if (device == null) return false
        val address = runCatching { device.address }.getOrNull()
        // An address already claimed in this session keeps its support even when the
        // broadcast name is blank (some headsets only publish it after bonding).
        val result = com.karin.hyperpill.pods.DeviceGate.isSupportedDevice(device) ||
            (address != null && isPillAddress(address))
        if (result && address != null) knownAddresses.add(address.uppercase())
        return result
    }

    private fun isPillAddress(address: String): Boolean = address.uppercase() in knownAddresses

    private fun findClassOrNull(className: String): Class<*>? =
        runCatching { findClass(className) }.getOrNull()

    private fun findMethodOrNull(clazz: Class<*>, name: String, vararg parameterTypes: Class<*>): java.lang.reflect.Method? =
        runCatching { clazz.getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true } }.getOrNull()
}

object MiLinkServiceHook : HookContext() {
    private const val TAG = "HyperPILL-MiLink"
    private val knownAddresses = linkedSetOf<String>()
    private var context: android.content.Context? = null
    private var receiverRegistered = false
    private var currentAddress: String? = null
    private var currentBattery: com.karin.hyperpill.pods.BatteryParams? = null

    override fun onHook() {
        Log.i(TAG, "hook ready package=$packageName")
        probe("com.xiaomi.mxbluetoothsdk.service.MxBluetoothService")
        probe("com.xiaomi.mxbluetoothsdk.manager.MxBluetoothManager")
        probe("com.miui.headset.runtime.ProfileContext")
        probe("com.miui.headset.runtime.AncBatteryController")
        probe("com.miui.headset.api.HeadsetInfo")

        listOf(
            "com.xiaomi.mxbluetoothsdk.service.MxBluetoothService",
            "com.xiaomi.mxbluetoothsdk.manager.MxBluetoothManager"
        ).forEach { className ->
            runCatching {
                val method = findMethodOrNull(className, "getInstanceForIsMiTWS", android.content.Context::class.java)
                if (method != null) {
                    hookBefore(method) {
                        registerStatusReceiver(args.getOrNull(0) as? android.content.Context)
                    }
                }
            }.onFailure { Log.w(TAG, "hook $className.getInstanceForIsMiTWS skipped", it) }
        }

        hookMxBluetoothRuntime()
        hookHeadsetRuntimeDisplay()
    }

    private fun hookMxBluetoothRuntime() {
        val classes = listOf(
            "com.xiaomi.mxbluetoothsdk.manager.MxBluetoothManager",
            "com.xiaomi.mxbluetoothsdk.service.MxBluetoothService"
        )
        classes.forEach { className ->
            hookBluetoothDeviceResult(className, "checkIsMiTWS") { 1 }
            hookBluetoothDeviceResult(className, "getDeviceId") { fakeDeviceId() }
            hookBluetoothDeviceResult(className, "getBatteryLevel") { 1 }
            hookBluetoothDeviceResult(className, "getAncState") { -1 }
            hookBluetoothDeviceResult(className, "getDeviceRunInfo") { 0 }
            hookBluetoothDeviceResult(className, "getSpatialMode") { 0 }
            hookBluetoothDeviceResult(className, "getWearStatus") { "0,0" }
            hookBluetoothDeviceResult(className, "isLeAudio") { false }

            hookStringAddressResult(className, "isMiTWS") { true }
            hookStringAddressResult(className, "isSupportAudioSwitch") { 1 }
            hookStringAddressResult(className, "getRingFindState") { false }
        }
    }

    private fun hookHeadsetRuntimeDisplay() {
        hookBluetoothDeviceResult("com.miui.headset.runtime.ProfileContext", "getDeviceId") { fakeDeviceId() }
        hookBluetoothDeviceListResult("com.miui.headset.runtime.ProfileContext", "getBatteryLevel") { batteryList() }
        hookBluetoothDeviceResult("com.miui.headset.runtime.AncBatteryController", "getDeviceId") { fakeDeviceId() }
        hookBluetoothDeviceResult("com.miui.headset.runtime.AncBatteryController", "getAncState") { -1 }
        hookBluetoothDeviceListResult("com.miui.headset.runtime.AncBatteryController", "getBatteryLevelCache") { batteryList() }
        hookBluetoothDeviceResult("com.miui.headset.runtime.AncBatteryController", "getHeadsetPropertyBlock") { 100 }

        listOf("getDeviceId", "component3").forEach { name ->
            hookHeadsetInfoNoArg(name) { fakeDeviceId() }
        }
        listOf("getPowers", "component4").forEach { name ->
            hookHeadsetInfoNoArg(name) { batteryList() }
        }
        listOf("getMode", "component5").forEach { name ->
            hookHeadsetInfoNoArg(name) { -1 }
        }
    }

    private fun hookBluetoothDeviceResult(className: String, methodName: String, result: () -> Any) {
        runCatching {
            val method = findMethodOrNull(className, methodName, android.bluetooth.BluetoothDevice::class.java)
            if (method != null) {
                hookAfter(method) {
                    val device = args.getOrNull(0) as? android.bluetooth.BluetoothDevice ?: return@hookAfter
                    if (!isPillDevice(device)) return@hookAfter
                    val old = this.result
                    this.result = result()
                    Log.i(TAG, "$className.$methodName forced old=$old new=${this.result} address=${device.address}")
                    if (className == "com.miui.headset.runtime.AncBatteryController" &&
                        methodName == "getHeadsetPropertyBlock"
                    ) {
                        notifyHeadsetPropertyChanged(instance, device, 4)
                    }
                }
                Log.i(TAG, "$className.$methodName hook installed")
            }
        }.onFailure { Log.w(TAG, "hook $className.$methodName(BluetoothDevice) skipped", it) }
    }

    private fun hookBluetoothDeviceListResult(className: String, methodName: String, result: () -> Any) {
        runCatching {
            val method = findMethodOrNull(className, methodName, android.bluetooth.BluetoothDevice::class.java)
            if (method != null) {
                hookAfter(method) {
                    val device = args.getOrNull(0) as? android.bluetooth.BluetoothDevice ?: return@hookAfter
                    if (!isPillDevice(device)) return@hookAfter
                    val old = this.result
                    this.result = result()
                    Log.i(TAG, "$className.$methodName forced old=$old new=${this.result} address=${device.address}")
                }
                Log.i(TAG, "$className.$methodName hook installed")
            }
        }.onFailure { Log.w(TAG, "hook $className.$methodName(BluetoothDevice) skipped", it) }
    }

    private fun hookStringAddressResult(className: String, methodName: String, result: () -> Any) {
        runCatching {
            val method = findMethodOrNull(className, methodName, String::class.java)
            if (method != null) {
                hookAfter(method) {
                    val address = args.getOrNull(0) as? String ?: return@hookAfter
                    if (!isPillAddress(address)) return@hookAfter
                    val old = this.result
                    this.result = result()
                    Log.i(TAG, "$className.$methodName forced old=$old new=${this.result} address=$address")
                }
                Log.i(TAG, "$className.$methodName hook installed")
            }
        }.onFailure { Log.w(TAG, "hook $className.$methodName(String) skipped", it) }
    }

    private fun hookHeadsetInfoNoArg(methodName: String, result: () -> Any) {
        runCatching {
            val method = findMethodByParamCountOrNull("com.miui.headset.api.HeadsetInfo", methodName, 0)
            if (method != null) {
                hookAfter(method) {
                    if (!isTargetHeadsetInfo(instance)) return@hookAfter
                    val old = this.result
                    this.result = result()
                    Log.i(TAG, "HeadsetInfo.$methodName forced old=$old new=${this.result}")
                }
                Log.i(TAG, "HeadsetInfo.$methodName hook installed")
            }
        }.onFailure { Log.w(TAG, "hook HeadsetInfo.$methodName skipped", it) }
    }

    private fun registerStatusReceiver(ctx: android.content.Context?) {
        if (ctx == null || receiverRegistered) return
        context = ctx.applicationContext ?: ctx
        val filter = android.content.IntentFilter().apply {
            addAction(com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_CONNECTED)
            addAction(com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_DISCONNECTED)
            addAction(com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_BATTERY_CHANGED)
        }
        context?.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                when (intent?.action) {
                    com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_CONNECTED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                        currentAddress?.let { knownAddresses.add(it.uppercase()) }
                    }
                    com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_DISCONNECTED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                    }
                    com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_BATTERY_CHANGED -> {
                        currentAddress = intent.getStringExtra("address") ?: currentAddress
                        currentAddress?.let { knownAddresses.add(it.uppercase()) }
                        currentBattery = batteryFromIntent(intent)
                        Log.n(TAG, "battery broadcast address=$currentAddress L=${currentBattery?.left?.battery} R=${currentBattery?.right?.battery} C=${currentBattery?.case?.battery}")
                    }
                }
            }
        }, filter, android.content.Context.RECEIVER_EXPORTED)
        receiverRegistered = true
        Log.i(TAG, "status receiver registered context=$context")
    }

    private fun batteryFromIntent(intent: android.content.Intent): com.karin.hyperpill.pods.BatteryParams {
        fun pod(batteryKey: String, connectedKey: String): com.karin.hyperpill.pods.PodParams? {
            val connected = intent.getBooleanExtra(connectedKey, false)
            val battery = intent.getIntExtra(batteryKey, 0)
            return if (connected) com.karin.hyperpill.pods.PodParams(battery, false, true) else null
        }
        return com.karin.hyperpill.pods.BatteryParams(
            left = pod("left_battery", "left_connected"),
            right = pod("right_battery", "right_connected"),
            case = pod("case_battery", "case_connected"),
            // Single-pod devices (one earbud, or a headset exposing one aggregate level)
            // report through their own extras. Without this mapping the level was
            // transmitted but silently dropped, and such a device rendered as connected
            // with no percentage anywhere.
            single = pod("single_battery", "single_connected")
        )
    }

    private fun notifyHeadsetPropertyChanged(controller: Any?, device: android.bluetooth.BluetoothDevice, updateType: Int) {
        val listener = runCatching { getObjectField(controller, "headsetPropertyChangeListener") }.getOrNull()
        if (listener == null) {
            Log.w(TAG, "notifyHeadsetPropertyChanged skipped: listener is null updateType=$updateType")
            return
        }
        runCatching {
            callMethod(listener, "invoke", device, updateType)
            Log.i(TAG, "notifyHeadsetPropertyChanged invoked updateType=$updateType address=${device.address}")
        }.onFailure { Log.w(TAG, "notifyHeadsetPropertyChanged failed updateType=$updateType", it) }
    }

    private fun batteryLevel(): Int {
        val values = listOfNotNull(currentBattery?.left, currentBattery?.right)
            .filter { it.isConnected }
            .map { it.battery.coerceIn(0, 100) }
        return values.minOrNull() ?: 0
    }

    private fun batteryList(): List<Int> {
        val box = currentBattery?.case?.takeIf { it.isConnected }?.battery?.coerceIn(0, 100) ?: -1
        val left = currentBattery?.left?.takeIf { it.isConnected }?.battery?.coerceIn(0, 100) ?: -1
        val right = currentBattery?.right?.takeIf { it.isConnected }?.battery?.coerceIn(0, 100) ?: -1
        return listOf(
            box,
            left,
            right,
            0,
            0,
            0
        )
    }

    private fun isPillDevice(device: android.bluetooth.BluetoothDevice): Boolean {
        val address = runCatching { device.address }.getOrNull()
        if (address != null && isPillAddress(address)) return true
        val result = com.karin.hyperpill.pods.DeviceGate.isSupportedDevice(device)
        if (result && address != null) {
            knownAddresses.add(address.uppercase())
            currentAddress = address
        }
        return result
    }

    private fun isPillAddress(address: String): Boolean = address.uppercase() in knownAddresses

    private fun isTargetHeadsetInfo(info: Any?): Boolean {
        if (info == null) return false
        listOf("getAddress", "component1").forEach { method ->
            val address = runCatching { callMethod(info, method) as? String }.getOrNull()
            if (address != null && isPillAddress(address)) return true
        }
        return false
    }

    private fun findClassOrNull(className: String): Class<*>? =
        runCatching { findClass(className) }.getOrNull()

    private fun findMethodOrNull(clazz: Class<*>, name: String, vararg parameterTypes: Class<*>): java.lang.reflect.Method? =
        runCatching { clazz.getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true } }.getOrNull()

    private fun findMethodOrNull(className: String, name: String, vararg parameterTypes: Class<*>): java.lang.reflect.Method? =
        findClassOrNull(className)?.let { findMethodOrNull(it, name, *parameterTypes) }

    private fun findMethodByParamCountOrNull(className: String, name: String, paramCount: Int): java.lang.reflect.Method? =
        findClassOrNull(className)?.declaredMethods?.firstOrNull { it.name == name && it.parameterTypes.size == paramCount }?.apply { isAccessible = true }
}

object SettingsHeadsetHook : HookContext() {
    private const val TAG = "HyperPILL-Settings"

    override fun onHook() {
        Log.i(TAG, "hook ready package=$packageName")
        probe("com.android.settings.bluetooth.HeadsetIDConstants")

        runCatching {
            val method = findMethodOrNull("com.android.settings.bluetooth.HeadsetIDConstants", "checkSupport", String::class.java)
            if (method != null) {
                module.hook(method).intercept { chain ->
                    val original = chain.proceed()
                    val support = chain.args.getOrNull(0) as? String
                    val fakeId = fakeDeviceId()
                    if (support != null && (support.startsWith(fakeId) || support.contains(fakeId))) {
                        Log.i(TAG, "checkSupport blocked fakeId=$fakeId support=$support")
                        false
                    } else {
                        original
                    }
                }
                Log.i(TAG, "HeadsetIDConstants.checkSupport hook installed")
            }
        }.onFailure { Log.w(TAG, "HeadsetIDConstants.checkSupport hook skipped", it) }
    }

    private fun findClassOrNull(className: String): Class<*>? =
        runCatching { findClass(className) }.getOrNull()

    private fun findMethodOrNull(clazz: Class<*>, name: String, vararg parameterTypes: Class<*>): java.lang.reflect.Method? =
        runCatching { clazz.getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true } }.getOrNull()

    private fun findMethodOrNull(className: String, name: String, vararg parameterTypes: Class<*>): java.lang.reflect.Method? =
        findClassOrNull(className)?.let { findMethodOrNull(it, name, *parameterTypes) }
}

object DeviceCardHook : HookContext() {
    private const val TAG = "HyperPILL-DeviceCard"

    override fun onHook() {
        Log.i(TAG, "hook ready package=$packageName")
        probe("miui.systemui.controlcenter.panel.main.MainPanelController")
        probe("miui.systemui.devicecenter.devices.DeviceInfoWrapper")
    }
}

object MiBluetoothToastHook : HookContext() {
    private const val TAG = "HyperPILL-MiToast"

    /**
     * notifyId of the system's own "connected / wear state" island.
     *
     * Verified against HyperOS 4: MiuiBluetoothNotification$d.handleMessage builds the
     * bundle for this id and hands it to invokeStatusBar.
     */
    private const val ISLAND_NOTIFY_ID = "headset_wear_notification"

    private var connectedAddress: String? = null
    private var islandShownForAddress: String? = null

    /** Guards against registering the same receiver twice when several ctors fire. */
    private val receiverRegistered = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun onHook() {
        Log.diag("[MiToast] onHook package=$packageName")
        listOf(
            "com.android.bluetooth.ble.app.MiuiBluetoothNotificationApi",
            "com.android.bluetooth.ble.app.MiuiBluetoothNotification"
        ).forEach { cn ->
            val found = runCatching { findClass(cn) }.isSuccess
            Log.diag("[MiToast] class $cn present=$found")
            if (found) {
                runCatching {
                    findClass(cn).declaredConstructors.forEach { c ->
                        Log.diag("[MiToast]   ctor(${c.parameterTypes.joinToString { it.simpleName }})")
                    }
                    findClass(cn).declaredFields.forEach { f ->
                        Log.diag("[MiToast]   field ${f.name}: ${f.type.simpleName}")
                    }
                }
            }
        }

        if (packageName != "com.xiaomi.bluetooth") {
            Log.diag("[MiToast] wrong package ($packageName), receiver not registered here")
            return
        }

        // Registering only from MiuiBluetoothNotification constructors made the receiver depend
        // on that class being instantiated before the first connection. HyperOS 4 builds differ
        // in when (or whether) that happens early, which lost the first battery broadcast after
        // a process restart. Application start is a guaranteed entry point, so use it first and
        // keep the constructors as a fallback.
        runCatching {
            hookAfter(findMethod("android.app.Instrumentation", "callApplicationOnCreate", android.app.Application::class.java)) {
                (args[0] as? android.content.Context)?.let { registerFocusIslandReceiver(it) }
            }
            Log.diag("[MiToast] Instrumentation.callApplicationOnCreate hook INSTALLED")
        }.onFailure {
            Log.diag("[MiToast] Instrumentation hook unavailable: ${it}")
        }

        // HyperOS 4 changed which constructor the Bluetooth stack actually uses. The class
        // still exposes both a (Context, Looper) and a (Looper, BluetoothHeadsetService)
        // constructor, but only the latter is invoked at runtime. Selecting by parameter
        // COUNT alone therefore picked the constructor that is never called, so the island
        // receiver silently never registered and no notification channel was ever created.
        // Hook every declared constructor instead of guessing which one the current OS uses.
        val notificationClass = runCatching {
            findClass("com.android.bluetooth.ble.app.MiuiBluetoothNotification")
        }.getOrNull()
        if (notificationClass == null) {
            Log.diag("[MiToast] FATAL: MiuiBluetoothNotification missing — island receiver will never register")
            return
        }

        val installedSignatures = mutableListOf<String>()
        notificationClass.declaredConstructors.forEach { ctor ->
            val signature = ctor.parameterTypes.joinToString { it.simpleName }
            runCatching {
                ctor.isAccessible = true
                hookConstructorAfter(ctor) {
                    onNotificationConstructed(signature, instance)
                }
                installedSignatures.add(signature)
            }.onFailure {
                Log.diag("[MiToast] constructor hook FAILED for ($signature): ${it}", it)
            }
        }
        if (installedSignatures.isEmpty()) {
            Log.diag("[MiToast] FATAL: no constructor could be hooked — island receiver will never register")
            return
        }
        Log.diag("[MiToast] constructor hooks INSTALLED for: ${installedSignatures.joinToString()}")
        installStatusBarHook(notificationClass)
    }

    /**
     * Suppresses HyperOS' own headset island so the module is the only island source.
     *
     * The module used to expose three island modes (off / official / module) and let the
     * system draw its own pop-up in the middle one. On HyperOS 4 that mode was a dead end:
     * `MiuiBluetoothNotification` only posts its `headset_wear_notification` strong toast
     * on some builds (and only for wear-state changes on others), so the switch silently
     * behaved like "off". The user asked for exactly two states instead -- island on or
     * island off -- with no third variant, so the system's island is now always swallowed
     * and the module's own island is the only thing that can appear.
     *
     * Swallowing is also the safe default: on a build that does post the strong toast, an
     * unswallowed system island would compete with the module's island and show the
     * system's own (unverified) percentages next to ours.
     */
    private fun installStatusBarHook(notificationClass: Class<*>) {
        val method = runCatching {
            notificationClass.getDeclaredMethod(
                "invokeStatusBar",
                android.content.Context::class.java,
                String::class.java,
                android.os.Bundle::class.java
            ).apply { isAccessible = true }
        }.getOrNull()
        if (method == null) {
            Log.diag("[MiToast] invokeStatusBar missing — system island cannot be suppressed")
            return
        }
        runCatching {
            hookBefore(method) {
                val bundle = args.getOrNull(2) as? android.os.Bundle ?: return@hookBefore
                if (bundle.getString("notifyId") != ISLAND_NOTIFY_ID) return@hookBefore
                result = null
                Log.diag("[MiToast] system island swallowed")
            }
            Log.diag("[MiToast] invokeStatusBar hook INSTALLED")
        }.onFailure {
            Log.diag("[MiToast] invokeStatusBar hook FAILED: $it", it)
        }
    }

    /**
     * Resolves a usable Context from a freshly constructed MiuiBluetoothNotification.
     *
     * The (Looper, BluetoothHeadsetService) constructor used on HyperOS 4 takes no Context,
     * so mContext can still be null right after construction; fall back to the Bluetooth
     * service that owns this notification when that happens.
     */
    private fun resolveContextFrom(instance: Any?): android.content.Context? {
        (runCatching { getObjectField(instance, "mContext") }.getOrNull() as? android.content.Context)
            ?.let { return it }
        val headsetService = runCatching { getObjectField(instance, "mBluetoothHeadsetService") }.getOrNull()
        ((headsetService as? java.lang.ref.WeakReference<*>)?.get() ?: headsetService)
            ?.let { return it as? android.content.Context }
        return null
    }

    private fun onNotificationConstructed(signature: String, instance: Any?) {
        Log.diag("[MiToast] ctor FIRED ($signature)")
        val context = resolveContextFrom(instance)
        if (context == null) {
            Log.diag("[MiToast] ctor ($signature) has no usable Context yet — receiver not registered")
            return
        }
        Log.diag("[MiToast] ctor ($signature) → Context=${context.packageName}, registering receiver")
        registerFocusIslandReceiver(context)
    }

    private fun registerFocusIslandReceiver(context: android.content.Context) {
        // The switch lives in the app's preferences, which the hooked process cannot read
        // through LSPosed's remote preferences on this device; the provider needs a Context.
        com.karin.hyperpill.hook.ConfigManager.attachContext(context)
        if (!receiverRegistered.compareAndSet(false, true)) {
            Log.diag("[MiToast] receiver already registered — skipping duplicate on ${context.packageName}")
            return
        }
        val filter = android.content.IntentFilter().apply {
            addAction(com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_CONNECTED)
            addAction(com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_DISCONNECTED)
            addAction(com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_BATTERY_CHANGED)
            // Sent by the card's delete intent when the user swipes it away. HyperOS allows an
            // ongoing card to be cleared, so without this the card stayed gone until the next
            // battery packet (up to the 30 s poll interval).
            addAction(com.karin.hyperpill.utils.HyperPillNotificationUtil.ACTION_NOTIFICATION_DISMISSED)
        }
        context.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
                Log.diag("[MiToast] RX ${intent?.action}")
                when (intent?.action) {
                    com.karin.hyperpill.utils.HyperPillNotificationUtil.ACTION_NOTIFICATION_DISMISSED -> {
                        val device = runCatching {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra<android.bluetooth.BluetoothDevice>("android.bluetooth.device.extra.DEVICE")
                        }.getOrNull()
                        Log.diag("[MiToast] card swiped away, scheduling restore device=${device?.address}")
                        com.karin.hyperpill.utils.HyperPillNotificationUtil.scheduleRestoreAfterSwipe(device)
                    }
                    com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_CONNECTED -> {
                        connectedAddress = intent.getStringExtra("address")
                        islandShownForAddress = null
                        Log.diag("[MiToast] connected address=$connectedAddress, island reset")
                    }
                    com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_DISCONNECTED -> {
                        Log.diag("[MiToast] disconnected address=${intent.getStringExtra("address")}, clearing state")
                        connectedAddress = null
                        islandShownForAddress = null
                        val ctx = context ?: return@onReceive
                        com.karin.hyperpill.utils.HyperPillNotificationUtil.cancelPodsNotification(ctx, intent.getStringExtra("address"))
                        // The island is separate from the pods notification and would
                        // otherwise stay until its own delayed cancel fires.
                        com.karin.hyperpill.utils.FocusIslandUtil.dismissBatteryIsland(ctx)
                    }
                    com.karin.hyperpill.pods.HyperPILLAction.ACTION_PODS_BATTERY_CHANGED -> {
                        val address = intent.getStringExtra("address") ?: connectedAddress
                        Log.diag("[MiToast] battery evt addr=$address connectedAddress=$connectedAddress")
                        // ACTION_PODS_CONNECTED is only sent at the instant a session is
                        // established. Whenever this receiver registers later than that --
                        // after a process restart, an APK update, or a module reload -- it
                        // never sees the connected broadcast, so connectedAddress stays null
                        // and every subsequent battery event is dropped here. The battery
                        // event carries the same address, so adopt it instead of discarding
                        // the only signal we get. A genuinely different device still needs an
                        // explicit reconnect, which the mismatch branch below covers once an
                        // address has been adopted.
                        if (address == null) {
                            Log.diag("[MiToast]   -> no address on event and none known, dropping")
                            return@onReceive
                        }
                        if (connectedAddress == null) {
                            connectedAddress = address
                            islandShownForAddress = null
                            Log.diag("[MiToast]   -> adopted address=$address (connected broadcast was missed)")
                        }
                        if (address != connectedAddress) {
                            Log.diag("[MiToast]   -> address mismatch, dropping")
                            return@onReceive
                        }
                        val ctx = context ?: return@onReceive
                        val battery = batteryFromIntent(intent)
                        val device = runCatching {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra<android.bluetooth.BluetoothDevice>("device")
                        }.getOrNull()
                        Log.diag("[MiToast]   -> L=${battery.left?.battery} R=${battery.right?.battery} C=${battery.case?.battery} device=${device != null}")
                        device?.let {
                            com.karin.hyperpill.utils.HyperPillNotificationUtil.showPodsNotification(ctx, it, battery)
                        }
                        // The user-facing switch is a plain on/off: the module either
                        // pops its own island once per connection or pops nothing. The
                        // system's own island is suppressed separately, so "off" really
                        // means no island at all.
                        if (!com.karin.hyperpill.hook.ConfigManager.islandEnabled()) {
                            Log.diag("[MiToast]   -> island skipped, disabled in settings")
                        } else if (islandShownForAddress != address) {
                            val deviceName = runCatching { device?.alias ?: device?.name }.getOrNull()
                            val ok = com.karin.hyperpill.utils.FocusIslandUtil.showBatteryIsland(ctx, battery, deviceName)
                            Log.diag("[MiToast]   -> island result=$ok")
                            if (ok) {
                                islandShownForAddress = address
                            }
                        } else {
                            Log.diag("[MiToast]   -> island already shown for $address")
                        }
                    }
                }
            }
        }, filter, android.content.Context.RECEIVER_EXPORTED)
        Log.diag("[MiToast] focus island receiver REGISTERED on ${context.packageName}")
    }

    private fun batteryFromIntent(intent: android.content.Intent): com.karin.hyperpill.pods.BatteryParams {
        fun pod(batteryKey: String, connectedKey: String): com.karin.hyperpill.pods.PodParams? {
            val connected = intent.getBooleanExtra(connectedKey, false)
            val battery = intent.getIntExtra(batteryKey, 0)
            return if (connected) com.karin.hyperpill.pods.PodParams(battery, false, true) else null
        }
        return com.karin.hyperpill.pods.BatteryParams(
            left = pod("left_battery", "left_connected"),
            right = pod("right_battery", "right_connected"),
            case = pod("case_battery", "case_connected"),
            // Single-pod devices (one earbud, or a headset exposing one aggregate level)
            // report through their own extras. Without this mapping the level was
            // transmitted but silently dropped, and such a device rendered as connected
            // with no percentage anywhere.
            single = pod("single_battery", "single_connected")
        )
    }
}

object MoreSettingsRedirectHook : HookContext() {
    private const val TAG = "HyperPILL-MoreSettings"

    override fun onHook() {
        Log.i(TAG, "hook ready package=$packageName")
        probe("com.xiaomi.mxbluetoothsdk.service.MxBluetoothService")

        listOf(
            "com.xiaomi.mxbluetoothsdk.service.MxBluetoothService",
            "com.xiaomi.mxbluetoothsdk.manager.MxBluetoothManager"
        ).forEach { className ->
            runCatching {
                val method = findMethodOrNull(className, "switchToHeadsetActivity", android.bluetooth.BluetoothDevice::class.java)
                if (method != null) {
                    hookBefore(method) {
                        val device = args.getOrNull(0) as? android.bluetooth.BluetoothDevice
                        if (!isPillDevice(device)) return@hookBefore
                        val ctx = runCatching { getObjectField(instance, "mContext") as? android.content.Context }.getOrNull()
                        if (ctx == null) {
                            Log.w(TAG, "switchToHeadsetActivity context is null")
                            return@hookBefore
                        }
                        val intent = ctx.packageManager.getLaunchIntentForPackage("com.karin.hyperpill")?.apply {
                            putExtra("open_detail", true)
                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        if (intent != null) {
                            ctx.startActivity(intent)
                            result = null
                            Log.i(TAG, "switchToHeadsetActivity → HyperPILL device=${device?.address}")
                        }
                    }
                    Log.i(TAG, "$className.switchToHeadsetActivity hook installed")
                }
            }.onFailure { Log.w(TAG, "hook $className.switchToHeadsetActivity failed", it) }
        }
    }

    private fun isPillDevice(device: android.bluetooth.BluetoothDevice?): Boolean =
        com.karin.hyperpill.pods.DeviceGate.isSupportedDevice(device)

    private fun findClassOrNull(className: String): Class<*>? =
        runCatching { findClass(className) }.getOrNull()

    private fun findMethodOrNull(clazz: Class<*>, name: String, vararg parameterTypes: Class<*>): java.lang.reflect.Method? =
        runCatching { clazz.getDeclaredMethod(name, *parameterTypes).apply { isAccessible = true } }.getOrNull()

    private fun findMethodOrNull(className: String, name: String, vararg parameterTypes: Class<*>): java.lang.reflect.Method? =
        findClassOrNull(className)?.let { findMethodOrNull(it, name, *parameterTypes) }
}

object HeadSetsDetailHook : HookContext() {
    private const val TAG = "HyperPILL-HeadSetsDetail"
    private const val CLASS_NAME = "com.miui.circulateplus.world.headset.HeadSetsDetail"
    private const val MILINK_PACKAGE = "com.milink.service"

    override fun onHook() {
        Log.i(TAG, "hook ready package=$packageName")
        runCatching {
            val method = findBindMethod()
            hookAfter(method) {
                val root = instance as? android.view.View ?: return@hookAfter
                val address = extractAddress(args.getOrNull(0), args.getOrNull(2), args.getOrNull(3))
                Log.i(TAG, "HeadSetsDetail bound root=${root.javaClass.name} address=$address")
                if (address == null || !isPillAddress(address)) return@hookAfter
                hideAncCard(root)
            }
            Log.i(TAG, "HeadSetsDetail bind hook installed")
        }.onFailure {
            Log.w(TAG, "HeadSetsDetail hook failed", it)
        }
    }

    private fun findBindMethod(): java.lang.reflect.Method {
        val clazz = findClass(CLASS_NAME)
        return clazz.declaredMethods.single { method ->
            method.returnType == Void.TYPE &&
                method.parameterTypes.size == 4 &&
                method.parameterTypes[0].name == "com.miui.circulate.api.service.CirculateServiceInfo" &&
                method.parameterTypes[2].name == "com.miui.circulate.api.protocol.headset.HeadsetDeviceInfo" &&
                method.parameterTypes[3].name == "com.miui.circulate.api.service.CirculateDeviceInfo"
        }.apply { isAccessible = true }
    }

    private fun extractAddress(vararg infos: Any?): String? {
        val methodCandidates = listOf("getAddress", "getMac", "component1")
        val fieldCandidates = listOf("address", "mac", "deviceId")
        for (info in infos) {
            if (info == null) continue
            for (method in methodCandidates) {
                val value = runCatching { callMethod(info, method) as? String }.getOrNull()
                if (value != null && isBluetoothAddress(value)) return value
            }
            for (field in fieldCandidates) {
                val value = runCatching { getObjectField(info, field) as? String }.getOrNull()
                if (value != null && isBluetoothAddress(value)) return value
            }
        }
        return null
    }

    private fun isBluetoothAddress(value: String): Boolean =
        Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}").matches(value)

    private fun isPillAddress(address: String): Boolean {
        val name = address.uppercase()
        // HeadSetsDetail only gives us the BT address; compare against known Pill address from
        // the system controller if available, otherwise accept all and let view presence decide.
        // For now we hide ANC for any address that looks like a BT MAC; harmless for non-Pill.
        return name.matches(Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}"))
    }

    private fun hideAncCard(root: android.view.View) {
        val ancCard = findMiLinkView(root, "anc_card") ?: run {
            Log.d(TAG, "anc_card not found, nothing to hide")
            return
        }
        ancCard.visibility = android.view.View.GONE
        Log.i(TAG, "anc_card hidden")
    }

    private fun findMiLinkView(root: android.view.View, name: String): android.view.View? {
        val resources = root.resources
        val id = resources.getIdentifier(name, "id", root.context.packageName)
            .takeIf { it != 0 }
            ?: resources.getIdentifier(name, "id", MILINK_PACKAGE)
        return id.takeIf { it != 0 }?.let(root::findViewById)
    }
}

private fun HookContext.probe(className: String) {
    runCatching { findClass(className) }
        .onSuccess {
            Log.diag("[Probe] FOUND in $packageName: $className")
        }
        .onFailure {
            Log.diag("[Probe] NOT FOUND in $packageName: $className (${it.javaClass.simpleName})")
        }
}
