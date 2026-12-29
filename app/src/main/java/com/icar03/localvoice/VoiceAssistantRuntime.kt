package com.icar03.localvoice

import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.KeyEvent
import com.icar03.localvoice.car.AmapNavigator
import com.icar03.localvoice.car.BinderOemSpeechSuppressor
import com.icar03.localvoice.car.BinderVirtualCarTransport
import com.icar03.localvoice.car.CapabilityAutoDetectResult
import com.icar03.localvoice.car.HwKeyEdge
import com.icar03.localvoice.car.HwKeyState
import com.icar03.localvoice.car.KeyTimerScheduler
import com.icar03.localvoice.car.SteeringKeySource
import com.icar03.localvoice.car.SteeringTriggerMode
import com.icar03.localvoice.car.SteeringTriggerReason
import com.icar03.localvoice.car.SteeringWheelKeyDetector
import com.icar03.localvoice.car.VehicleCapabilityAutoDetector
import com.icar03.localvoice.car.VoiceKeyAccessibilityService
import com.icar03.localvoice.car.VoiceVehicleExecutor
import com.icar03.localvoice.car.resolveForNavigation
import com.icar03.localvoice.map.PlaceContextProvider
import com.icar03.localvoice.map.RuntimeLocation
import com.icar03.localvoice.map.RuntimePlaceContext
import com.icar03.localvoice.model.ActionExecutionResult
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.model.ShortcutManager
import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.model.VoiceAction
import com.icar03.localvoice.model.VoiceShortcut
import com.icar03.localvoice.nlu.PoiMatcher
import com.icar03.localvoice.nlu.VoiceActionParser
import com.icar03.localvoice.nlu.navigationParams
import com.icar03.localvoice.xiaozhi.ConnectionSnapshot
import com.icar03.localvoice.xiaozhi.ConnectionSupervisor
import com.icar03.localvoice.xiaozhi.XiaozhiClient
import com.icar03.localvoice.xiaozhi.XiaozhiEventListener
import com.icar03.localvoice.xiaozhi.XiaozhiMcpServer
import com.icar03.localvoice.xiaozhi.XiaozhiOtaClient
import com.icar03.localvoice.xiaozhi.XiaozhiState
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** The rule parser has already corrected aliases, but its action only carries the saved name and coordinates. */
internal fun VoiceAction.resolveLocalNavigation(matcher: PoiMatcher, provider: PlaceContextProvider?): VoiceAction {
    if (type != "navigate" || params["lat"] != null || params["lon"] != null) return this
    val destination = (params["destination"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return this
    val places = matcher.getPlaces()
    val saved = places.getOrNull(PoiMatcher.indexOfName(places, destination))
    val resolved = (saved ?: PoiPlace(destination)).resolveForNavigation(provider)
    val query = params["rawQuery"] as? String ?: destination
    return copy(params = params + resolved.navigationParams(query))
}

internal data class Conversation(
    val user: String = "",
    val reply: String = "",
    val results: List<ActionExecutionResult> = emptyList(),
    val fromScene: Boolean = false,
)

interface RuntimeUiObserver {
    fun onOverlayChanged() {}
    fun onFloatingMicSizeChanged(sizeDp: Int) {}
    fun onVehicleConnectionChanged() {}
    fun onConnectionSnapshot(snapshot: ConnectionSnapshot) {}
    fun onSttText(text: String) {}
    fun onTtsText(text: String) {}
    fun onAudioLevel(rms: Float) {}
    fun onExecutionsUpdated(results: List<ActionExecutionResult>) {}
    fun onLogAdded(line: String) {}
    fun onSteeringKeyLearned(keyCode: Int) {}
    fun onPlacesUpdated() {}
    fun onShortcutsUpdated() {}
    fun onFollowUpHint(hint: String) {}
}

/**
 * Unified singleton runtime for v1.0.0:
 * - Automatic Xiaozhi cloud connection & reconnect (ConnectionSupervisor)
 * - Device-side MCP car control + OEM native Amap navigation + driving safety guard
 * - Steering wheel takeover (HW_KEY_INPUT #551, accessibility and foreground dispatch)
 * - Automatic offline multi-command rule fallback when disconnected
 */
class VoiceAssistantRuntime private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "VoiceRuntime"
        private const val ROOT_DIR_NAME = "icar-voice"
        private const val MAX_LOG_LINES = 150

        @Volatile
        private var instance: VoiceAssistantRuntime? = null

        fun get(context: Context): VoiceAssistantRuntime =
            instance ?: synchronized(this) {
                instance ?: VoiceAssistantRuntime(context.applicationContext).also { instance = it }
            }
    }

    val prefs = AppPrefs(appContext)
    val poiMatcher = PoiMatcher()
    val shortcutManager = ShortcutManager()
    private val amapNavigator = AmapNavigator(appContext)

    @Volatile
    var lastAutoDetectResult: CapabilityAutoDetectResult? = null
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    val workerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "icar-voice-worker").apply { isDaemon = true }
    }

    private val observers = CopyOnWriteArrayList<RuntimeUiObserver>()
    private val logHistory = ArrayDeque<String>(MAX_LOG_LINES)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.CHINA)

    // Publish each visible turn together, on the same thread as its observers.
    internal var conversation = Conversation()
        private set

    @Volatile
    var followUpHint = ""
        private set

    private val handlerScheduler = object : KeyTimerScheduler {
        override fun schedule(delayMs: Long, task: Runnable): Any {
            mainHandler.postDelayed(task, delayMs)
            return task
        }

        override fun cancel(token: Any) {
            if (token is Runnable) mainHandler.removeCallbacks(token)
        }
    }

    val steeringKeyDetector = SteeringWheelKeyDetector(
        scheduler = handlerScheduler,
        onTakeover = { reason, keyCode -> handleSteeringTakeover(reason, keyCode) },
        onKeyLearned = { keyCode ->
            prefs.learnedSteeringKeyCode = keyCode
            addLog("已录制方向盘语音键 $keyCode")
            mainHandler.post { observers.forEach { it.onSteeringKeyLearned(keyCode) } }
        },
    ).apply {
        enabled = prefs.steeringTakeoverEnabled
        triggerMode = prefs.steeringTriggerMode
        learnedKeyCode = prefs.learnedSteeringKeyCode
    }

    internal val oemSpeechSuppressor = BinderOemSpeechSuppressor(appContext, ::addLog)

    val virtualCar = BinderVirtualCarTransport(appContext, onConnectionChanged = {
        observers.forEach { it.onVehicleConnectionChanged() }
    }) { edge ->
        mainHandler.post { handleSteeringInput(edge, SteeringKeySource.CAN) }
    }

    internal fun dispatchSteeringKey(event: KeyEvent, source: SteeringKeySource): Boolean {
        // Do not re-arm a press after CAN has already classified it as a long hold.
        if (event.repeatCount > 0 && event.action == KeyEvent.ACTION_DOWN &&
            steeringKeyDetector.triggerMode == SteeringTriggerMode.SHORT_TAKEOVER &&
            !steeringKeyDetector.isLearning()) return false
        val state = when (event.action) {
            KeyEvent.ACTION_DOWN -> HwKeyState.PRESS
            KeyEvent.ACTION_UP -> HwKeyState.RELEASE
            else -> return false
        }
        return handleSteeringInput(HwKeyEdge(event.keyCode, state), source)
    }

    private fun handleSteeringInput(edge: HwKeyEdge, source: SteeringKeySource): Boolean {
        val detector = steeringKeyDetector
        if (edge.keyCode <= 0 || (!detector.isLearning() && !detector.matchesTargetKey(edge.keyCode))) return false
        // Use the same monotonic clock for Binder and both Android dispatch paths.
        val handled = detector.onInput(edge, source, SystemClock.uptimeMillis())
        addLog("source=${source.label} keyCode=${edge.keyCode} state=${edge.state} handled=$handled")
        return handled
    }

    val executor = VoiceVehicleExecutor(
        transport = virtualCar,
        navigator = amapNavigator,
        safetyGuardProvider = { prefs.safetyGuardEnabled },
        capabilitiesProvider = { prefs.vehicleCapabilities },
    )

    val xiaozhiOta = XiaozhiOtaClient(appContext)

    internal val locations = RuntimeLocation(appContext)
    private val placeContext = RuntimePlaceContext(locations, prefs)
    val xiaozhiMcp: XiaozhiMcpServer = XiaozhiMcpServer(
        placeContext = placeContext,
        executor = executor,
        poiMatcher = poiMatcher,
        isDryRunProvider = { isEffectiveDryRun() },
        capabilitiesProvider = { prefs.vehicleCapabilities },
        sensitiveConfirmEnabledProvider = { prefs.sensitiveConfirmEnabled },
        shortcutManager = shortcutManager,
        onSavePlaces = { updated -> savePoisToDisk(updated) },
        onToolExecuted = { toolName, results ->
            val summary = buildString {
                append("[MCP $toolName] 共 ${results.size} 条：")
                append(results.joinToString(" | ") { (if (it.ok) "✓" else "✗") + it.message })
            }
            addLog(summary)
            mainHandler.post {
                conversation = conversation.copy(results = results)
                observers.forEach { it.onExecutionsUpdated(results) }
            }
        },
        onPendingConfirmation = { pendingSummary ->
            xiaozhiClient.requestFollowUpOnceForConfirmation(pendingSummary)
        },
    )

    val xiaozhiClient: XiaozhiClient = XiaozhiClient(appContext, xiaozhiOta, xiaozhiMcp).apply {
        audioSource = prefs.audioSource
        conversationMode = prefs.conversationMode
        autoLeaveSeconds = prefs.autoLeaveSeconds
    }

    val supervisor = ConnectionSupervisor(
        context = appContext,
        prefs = prefs,
        otaClient = xiaozhiOta,
        client = xiaozhiClient,
        onLog = { addLog(it) },
        onSnapshotChanged = { snap ->
            observers.forEach { it.onConnectionSnapshot(snap) }
        },
    )

    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false

    init {
        virtualCar.bind()
        oemSpeechSuppressor.bind()
        loadPoisFromDisk()
        loadShortcutsFromDisk()
        initTts()
        probeVehicleCapabilities(applyIfDetected = !prefs.vehicleConfigManualOverride)

        xiaozhiClient.listener = object : XiaozhiEventListener {
            override fun onStateChanged(state: XiaozhiState) {
                supervisor.onClientStateChanged(state)
            }

            override fun onLog(message: String) {
                if (message.contains("[MCP] 已响应服务端")) {
                    supervisor.markMcpReady()
                }
                addLog(message)
            }

            override fun onSttText(text: String) {
                beginTurn(text)
            }

            override fun onTtsText(text: String) {
                mainHandler.post {
                    conversation = conversation.copy(reply = text)
                    observers.forEach { it.onTtsText(text) }
                }
            }

            override fun onAudioLevel(rms: Float) {
                mainHandler.post { observers.forEach { it.onAudioLevel(rms) } }
            }

            override fun onFollowUpHint(hint: String) {
                followUpHint = hint
                mainHandler.post { observers.forEach { it.onFollowUpHint(hint) } }
            }
        }

        supervisor.startMonitoringNetwork()
        supervisor.refreshReadyState()
    }

    fun addObserver(observer: RuntimeUiObserver) {
        if (!observers.contains(observer)) observers.add(observer)
    }

    fun removeObserver(observer: RuntimeUiObserver) {
        observers.remove(observer)
    }

    internal fun notifyOverlayChanged() = observers.forEach { it.onOverlayChanged() }

    internal fun updateFloatingMicSize(sizeDp: Int) {
        prefs.floatingMicSizeDp = sizeDp
        fun notifySize() {
            val saved = prefs.floatingMicSizeDp
            observers.forEach { it.onFloatingMicSizeChanged(saved) }
        }
        if (Looper.myLooper() == mainHandler.looper) notifySize() else mainHandler.post { notifySize() }
    }

    fun unbindXiaozhi() {
        supervisor.cancelActivationPolling()
        xiaozhiClient.disconnect()
        xiaozhiOta.resetBinding()
        prefs.xiaozhiBound = false
        addLog("已解除小智绑定，已清除本机语音凭据并重置设备身份，保留自定义 OTA 地址")
        supervisor.refreshReadyState()
    }

    fun getRecentLogs(): String = synchronized(logHistory) {
        logHistory.joinToString("\n")
    }

    fun clearLogs() = synchronized(logHistory) {
        logHistory.clear()
    }

    fun addLog(message: String) {
        val line = "[${timeFmt.format(Date())}] $message"
        synchronized(logHistory) {
            if (logHistory.size >= MAX_LOG_LINES) logHistory.removeFirst()
            logHistory.addLast(line)
        }
        Log.i(TAG, message)
        mainHandler.post { observers.forEach { it.onLogAdded(line) } }
    }

    /**
     * Auto mode: real CAN control on iCAR 03 when VirtualCarService is connected;
     * automatic dry-run demo mode on phone where VirtualCarService doesn't exist.
     */
    fun isEffectiveDryRun(): Boolean = when (prefs.dryRunMode) {
        0 -> false
        1 -> true
        else -> !virtualCar.isConnected()
    }

    fun updateAudioSource(src: Int) {
        prefs.audioSource = src
        xiaozhiClient.audioSource = src
    }

    fun updateConversationMode(mode: ConversationMode) {
        prefs.conversationMode = mode
        xiaozhiClient.conversationMode = mode
        addLog("已切换对话模式：${mode.label}")
    }

    fun updateAutoLeaveSeconds(seconds: Int) {
        prefs.autoLeaveSeconds = seconds
        xiaozhiClient.autoLeaveSeconds = seconds
        addLog("连续对话静默退场时长已设为 ${seconds} 秒")
    }

    fun updateSteeringTakeover(enabled: Boolean) {
        prefs.steeringTakeoverEnabled = enabled
        steeringKeyDetector.enabled = enabled
    }

    fun updateSteeringMode(mode: SteeringTriggerMode) {
        prefs.steeringTriggerMode = mode
        steeringKeyDetector.triggerMode = mode
    }

    fun restoreSteeringKeys() {
        steeringKeyDetector.restoreDefaults()
        prefs.learnedSteeringKeyCode = steeringKeyDetector.learnedKeyCode
        addLog("已恢复默认方向盘语音键")
    }

    fun updateVehicleCapabilities(caps: VehicleCapabilities, manualOverride: Boolean = true) {
        prefs.vehicleCapabilities = caps
        prefs.vehicleConfigManualOverride = manualOverride
        addLog("已更新车辆硬件配置（支持 ${caps.supportedActionTypes().size} 项，下次对话秒连自动同步给小智）")
    }

    fun probeVehicleCapabilities(applyIfDetected: Boolean = true): CapabilityAutoDetectResult {
        val result = VehicleCapabilityAutoDetector.probe(appContext, prefs.vehicleCapabilities)
        lastAutoDetectResult = result
        if (result.detectedAny && applyIfDetected) {
            prefs.vehicleCapabilities = result.capabilities
            prefs.vehicleConfigManualOverride = false
            addLog(result.summary)
        }
        return result
    }

    private fun navigationProvider() = placeContext.takeIf { supervisor.isNetworkAvailable() }

    internal fun navigateToPlace(place: PoiPlace, complete: (Result<String>) -> Unit) {
        workerExecutor.execute {
            val target = place.resolveForNavigation(navigationProvider())
            val result = amapNavigator.launchNavigation(target)
            mainHandler.post { complete(result) }
        }
    }

    fun executeShortcutDirectly(shortcut: VoiceShortcut) {
        workerExecutor.execute {
            val t0 = System.currentTimeMillis()
            val execs = executor.executeBatch(shortcut.actions, dryRun = isEffectiveDryRun())
            val totalMs = System.currentTimeMillis() - t0
            val okCount = execs.count { it.ok }
            val reply = "已执行快捷组合「${shortcut.name}」（成功 $okCount/${execs.size} 项）"
            addLog("[快捷组合 ${totalMs}ms] ${shortcut.name} -> $okCount/${execs.size}")
            execs.forEach { ex -> addLog("  ${if (ex.ok) "✓" else "✗"} ${ex.message}") }
            mainHandler.post {
                conversation = Conversation(shortcut.name, reply, execs, fromScene = true)
                observers.forEach {
                    it.onSttText("快捷组合：${shortcut.name}")
                    it.onTtsText(reply)
                    it.onExecutionsUpdated(execs)
                }
            }
        }
    }

    fun triggerVoiceTalk() {
        if (xiaozhiClient.state != XiaozhiState.DISCONNECTED) {
            xiaozhiClient.toggleTalk()
        } else if (prefs.xiaozhiBound && supervisor.isNetworkAvailable()) {
            supervisor.openSessionForVoice()
        } else if (!prefs.xiaozhiBound) {
            addLog("尚未绑定小智，请先完成 1 分钟绑定向导")
        } else {
            addLog("当前无网络，语音需联网；可使用离线快捷控车或文字指令")
        }
    }

    private fun beginTurn(text: String) {
        mainHandler.post {
            conversation = Conversation(user = text)
            observers.forEach { it.onSttText(text) }
        }
    }

    fun submitTextCommand(utterance: String) {
        val clean = utterance.trim()
        if (clean.isEmpty()) return
        beginTurn(clean)

        if (xiaozhiClient.isConnected()) {
            xiaozhiClient.sendTextUtterance(clean)
            return
        }
        if (prefs.xiaozhiBound && supervisor.isNetworkAvailable()) {
            supervisor.openSessionForText(clean)
            return
        }

        // Offline fallback: check custom shortcuts first, then instant local multi-command rule parser
        workerExecutor.execute {
            val t0 = System.currentTimeMillis()
            val matchedShortcut = shortcutManager.match(clean)
            if (matchedShortcut != null) {
                val execs = executor.executeBatch(matchedShortcut.actions, dryRun = isEffectiveDryRun())
                val totalMs = System.currentTimeMillis() - t0
                val reply = "已离线执行快捷组合「${matchedShortcut.name}」"
                addLog("[离线快捷组合 ${totalMs}ms] 「$clean」 -> ${matchedShortcut.name}")
                speakLocal(reply)
                mainHandler.post {
                    conversation = Conversation(clean, reply, execs)
                    observers.forEach {
                        it.onTtsText(reply)
                        it.onExecutionsUpdated(execs)
                    }
                }
                return@execute
            }

            val parsed = VoiceActionParser.parseWithRules(clean, poiMatcher)
            val dryRun = isEffectiveDryRun()
            val actions = if (dryRun || parsed.actions.none { it.type == "navigate" }) parsed.actions else {
                val provider = navigationProvider()
                parsed.actions.map { it.resolveLocalNavigation(poiMatcher, provider) }
            }
            val execs = executor.executeBatch(actions, dryRun = dryRun)
            val totalMs = System.currentTimeMillis() - t0
            addLog("[离线规则 ${totalMs}ms] 「$clean」 -> ${parsed.reply}")
            execs.forEach { ex -> addLog("  ${if (ex.ok) "✓" else "✗"} ${ex.message}") }
            speakLocal(parsed.reply)
            mainHandler.post {
                conversation = Conversation(clean, parsed.reply, execs)
                observers.forEach {
                    it.onTtsText(parsed.reply)
                    it.onExecutionsUpdated(execs)
                }
            }
        }
    }

    private fun handleSteeringTakeover(reason: SteeringTriggerReason, keyCode: Int) {
        addLog("⚡ 触发${reason.label} (keyCode=$keyCode)，接管唤醒小智！")
        val state = xiaozhiClient.state
        val stoppedOem = oemSpeechSuppressor.suppressBriefly()
        val interrupt = state == XiaozhiState.SPEAKING || state == XiaozhiState.LISTENING
        if (interrupt) triggerVoiceTalk()
        val dismissed = (!stoppedOem || !oemSpeechSuppressor.isConnected()) &&
            VoiceKeyAccessibilityService.dismissOemVoiceIfVisible()
        if (interrupt) return
        if ((stoppedOem || dismissed) && (state == XiaozhiState.DISCONNECTED || state == XiaozhiState.IDLE)) {
            mainHandler.postDelayed({ if (xiaozhiClient.state == state) triggerVoiceTalk() }, 160L)
        } else {
            triggerVoiceTalk()
        }
    }

    private fun initTts() {
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale.SIMPLIFIED_CHINESE)
                ttsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    private fun speakLocal(text: String) {
        if (!ttsReady || text.isBlank()) return
        runCatching {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "icar-offline-${System.currentTimeMillis()}")
        }
    }

    fun getPoiFile(): File {
        // Prefer /sdcard/icar-voice/pois.json on car when writable; gracefully fall back to app-external dir on Android 11+ phones
        val sdDir = File(Environment.getExternalStorageDirectory(), ROOT_DIR_NAME)
        val sdFile = File(sdDir, "pois.json")
        if (sdFile.isFile && sdFile.canRead()) return sdFile
        val appDir = File(appContext.getExternalFilesDir(null), ROOT_DIR_NAME).apply { mkdirs() }
        return File(appDir, "pois.json")
    }

    fun loadPoisFromDisk() {
        val f = getPoiFile()
        if (f.isFile) {
            runCatching {
                val parsed = PoiMatcher.fromJson(f.readText(Charsets.UTF_8))
                poiMatcher.setPlaces(parsed)
            }.onFailure { Log.w(TAG, "Failed reading pois.json: ${it.message}") }
        } else {
            savePoisToDisk(poiMatcher.getPlaces())
        }
    }

    fun savePoisToDisk(places: List<PoiPlace>) {
        poiMatcher.setPlaces(places)
        runCatching {
            val f = getPoiFile()
            f.parentFile?.mkdirs()
            f.writeText(PoiMatcher.toJson(places), Charsets.UTF_8)
        }.onFailure { Log.w(TAG, "Failed writing pois.json: ${it.message}") }
        mainHandler.post { observers.forEach { it.onPlacesUpdated() } }
    }

    fun getShortcutsFile(): File {
        val sdDir = File(Environment.getExternalStorageDirectory(), ROOT_DIR_NAME)
        val sdFile = File(sdDir, "shortcuts.json")
        if (sdFile.isFile && sdFile.canRead()) return sdFile
        val appDir = File(appContext.getExternalFilesDir(null), ROOT_DIR_NAME).apply { mkdirs() }
        return File(appDir, "shortcuts.json")
    }

    fun loadShortcutsFromDisk() {
        val f = getShortcutsFile()
        if (f.isFile) {
            runCatching {
                val parsed = ShortcutManager.fromJson(f.readText(Charsets.UTF_8))
                shortcutManager.setAll(parsed)
            }.onFailure { Log.w(TAG, "Failed reading shortcuts.json: ${it.message}") }
        } else {
            saveShortcutsToDisk(shortcutManager.getAll())
        }
    }

    fun saveShortcutsToDisk(shortcuts: List<VoiceShortcut>) {
        shortcutManager.setAll(shortcuts)
        runCatching {
            val f = getShortcutsFile()
            f.parentFile?.mkdirs()
            f.writeText(ShortcutManager.toJson(shortcuts), Charsets.UTF_8)
        }.onFailure { Log.w(TAG, "Failed writing shortcuts.json: ${it.message}") }
        mainHandler.post { observers.forEach { it.onShortcutsUpdated() } }
    }
}
