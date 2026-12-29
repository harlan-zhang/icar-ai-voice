package com.icar03.localvoice

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.icar03.localvoice.car.VoiceVehicleExecutor
import com.icar03.localvoice.map.DeviceLocation
import com.icar03.localvoice.model.ActionExecutionResult
import com.icar03.localvoice.model.PoiPlace
import com.icar03.localvoice.model.VoiceShortcut
import com.icar03.localvoice.ui.*
import com.icar03.localvoice.xiaozhi.ConnectionPhase
import com.icar03.localvoice.xiaozhi.ConnectionSnapshot

internal enum class Tab(val title: String, val symbol: Int) {
    VOICE("语音助手", R.drawable.ic_voice),
    SCENES("快捷组合", R.drawable.ic_scenes),
    PLACES("常用地点", R.drawable.ic_pin),
    SETTINGS("设置", R.drawable.ic_settings),
}

class MainActivity : Activity(), RuntimeUiObserver {
    internal val runtime by lazy { VoiceAssistantRuntime.get(this) }
    internal val prefs get() = runtime.prefs
    internal val hasMic get() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    internal val hasLocation get() = runtime.locations.permitted
    private companion object {
        var locationPromptedOnce = false
    }

    internal fun promptLocationOnce() {
        if (hasLocation || locationPromptedOnce) return
        locationPromptedOnce = true
        deviceLocation.request()
    }
    internal val deviceLocation by lazy { DeviceLocation(this) }
    private var locationResult: ((Boolean) -> Unit)? = null
    internal var setting = Setting.VOICE
    internal var selectedScene: String? = null
    internal var selectedPlace: PoiPlace? = null
    internal var draft = ""
    internal var draftCursor: Int? = null
    internal var accepted = false
    internal var setupStep = 0
        private set
    private lateinit var root: FrameLayout
    private var tab = Tab.VOICE
    private var setup: SetupPage? = null
    private var voice: VoicePage? = null
    private var settings: SettingsPage? = null
    private var connection: TextView? = null
    private var environment: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ink.canvas
        window.navigationBarColor = Ink.rail
        root = FrameLayout(this).apply { background = GlacierBackground() }
        setContentView(root)
        accepted = prefs.disclaimerAccepted
        if (!accepted) setupStep = 1
        else if (!prefs.onboardingDone) setupStep = 2
        render()
        if (setupStep == 2) fetchCode()
    }

    override fun onStart() {
        super.onStart()
        deviceLocation.refresh()
        runtime.addObserver(this)
        if (setupStep == 0 && !runtime.xiaozhiClient.isConnected() &&
            runtime.supervisor.snapshot.phase != ConnectionPhase.CONNECTING
        ) runtime.supervisor.refreshReadyState()
        if (setupStep == 2 && prefs.xiaozhiBound && runtime.supervisor.snapshot.phase == ConnectionPhase.READY) {
            leaveBinding()
        }
        refreshStatus(runtime.supervisor.snapshot)
        voice?.conversation()
        settings?.refreshKeys()
    }

    override fun onStop() {
        deviceLocation.pause()
        runtime.removeObserver(this)
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        draftCursor = voice?.cursor()
        super.onConfigurationChanged(newConfig)
        render()
    }

    internal fun askMic() = requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2001)

    internal fun askLocation(onResult: (Boolean) -> Unit) {
        if (hasLocation) return onResult(true)
        if (locationResult != null) return
        locationResult = onResult
        requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION), 2002)
    }

    internal fun cancelLocationResult() {
        locationResult = null
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2001) render()
        if (requestCode == 2002) {
            val result = locationResult
            locationResult = null
            result?.invoke(hasLocation)
        }
    }

    internal fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    internal fun copy(label: String, value: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
        toast("已复制$label")
    }

    internal fun bindDevice() {
        setupStep = 2
        render()
        fetchCode()
    }

    internal fun fetchCode() {
        runtime.supervisor.fetchActivationOrConnect {
            if (!isDestroyed && !isFinishing && setupStep == 2) {
                toast("小智已绑定")
                leaveBinding()
            }
        }
    }

    internal fun leaveBinding() {
        runtime.supervisor.cancelActivationPolling()
        setupStep = if (prefs.onboardingDone) 0 else 3
        if (setupStep == 0) runtime.supervisor.refreshReadyState()
        render()
    }

    internal fun finishSetup() {
        prefs.onboardingDone = true
        setupStep = 0
        runtime.supervisor.refreshReadyState()
        open(Tab.VOICE)
    }

    internal fun open(next: Tab) {
        tab = next
        render()
    }

    internal fun render() {
        setup = null
        voice = null
        settings = null
        connection = null
        environment = null
        root.removeAllViews()
        val content = if (setupStep == 0) shell() else SetupPage(this).also { setup = it }.build()
        root.addView(content, MATCH_PARENT, MATCH_PARENT)
        refreshStatus(runtime.supervisor.snapshot)
        voice?.conversation()
    }

    private fun shell(): View {
        val page = column().pad(inset, if (compact) 6 else 12)
        val title = if (tab == Tab.VOICE) "小智语音" else tab.title
        val header = row()
        val narrow = !wide && screenWidth / resources.configuration.fontScale < 365
        val heading = label(title, if (compact) 21 else 27, bold = true)
        if (narrow) page.put(heading) else header.flex(heading)
        connection = label("", noteSp).tappable(Color.TRANSPARENT) {
            when (runtime.supervisor.snapshot.phase) {
                ConnectionPhase.UNBOUND, ConnectionPhase.ACTIVATING -> bindDevice()
                ConnectionPhase.OFFLINE_FALLBACK -> runtime.supervisor.refreshReadyState()
                else -> toast(runtime.supervisor.snapshot.detail)
            }
        }.apply { gravity = Gravity.CENTER }.pad(if (compact) 6 else 14, 0)
        if (narrow) header.flex(connection!!) else header.put(connection!!)
        environment = label("", noteSp, bold = true).pad(if (compact) 8 else 14, 7)
        header.put(environment!!, gap = 6)
        page.put(header)
        val body = when (tab) {
            Tab.VOICE -> VoicePage(this).also { voice = it }.build()
            Tab.SCENES -> scenesPage()
            Tab.PLACES -> placesPage()
            Tab.SETTINGS -> SettingsPage(this).also { settings = it }.build()
        }
        page.flex(body, gap = if (compact) 4 else 14)
        val nav = navigation()
        return if (wide) row().apply {
            setPadding(dp(inset), 0, 0, 0)
            val railWidth = when {
                screenWidth >= 1050 -> (screenWidth / 7).coerceIn(154, 196)
                screenHeight < 400 -> 122
                else -> if (compact) 96 else 122
            }
            put(scroll(nav).apply { isFillViewport = false; isVerticalScrollBarEnabled = false }, railWidth)
            flex(page, fill = true)
        } else column().apply {
            flex(page)
            rule()
            put(nav)
        }
    }

    private fun navigation(): LinearLayout {
        val horizontalKeys = wide && (screenWidth >= 1050 || screenHeight < 400)
        val bar = (if (wide) column() else row()).apply {
            gravity = Gravity.CENTER
            background = shape(Ink.rail, if (wide) 28 else 0, if (wide) Ink.glassEdge else Color.TRANSPARENT)
            pad(if (wide) 8 else 4, if (compact) 6 else 12)
        }
        if (wide) {
            val logo = row().apply {
                gravity = Gravity.CENTER
                val size = if (compact) 26 else 36
                put(icon(R.drawable.ic_brand_mark), size, size)
                put(label("iCAR", if (compact) 16 else 22, bold = true).apply { letterSpacing = .04f }, gap = 5)
            }
            bar.put(logo.pad(0, if (compact) 6 else 10))
        }
        for (item in Tab.entries) {
            val active = item == tab
            val color = if (active) Ink.mint else Ink.muted
            val key = (if (horizontalKeys) row() else column()).apply {
                gravity = Gravity.CENTER
                contentDescription = item.title
                isSelected = active
                val size = if (compact) 22 else 27
                put(icon(item.symbol, color), size, size)
                val title = label(item.title, if (compact) 14 else if (horizontalKeys) 18 else 16, color, active)
                title.gravity = Gravity.CENTER
                put(title, gap = if (horizontalKeys) 9 else 4)
            }.tappable(if (active) Ink.active else Color.TRANSPARENT, 18) {
                if (!active) open(item)
            }
            if (wide) {
                val vertical = when {
                    screenHeight < 400 -> 6
                    compact -> 8
                    horizontalKeys -> 22
                    else -> 14
                }
                bar.put(key.pad(0, vertical), gap = if (compact) 4 else 12)
            } else bar.flex(key.pad(0, 6))
        }
        return bar
    }

    private fun refreshStatus(snap: ConnectionSnapshot) {
        val (status, tint) = when (snap.phase) {
            ConnectionPhase.READY -> "语音就绪" to Ink.mint
            ConnectionPhase.ONLINE -> (if (snap.mcpReady) "车控已就绪" else "对话中") to Ink.mint
            ConnectionPhase.CONNECTING -> "连接中" to Ink.blue
            ConnectionPhase.OFFLINE_FALLBACK -> "离线" to Ink.amber
            ConnectionPhase.UNBOUND -> "未绑定" to Ink.amber
            ConnectionPhase.ACTIVATING -> "待激活" to Ink.amber
        }
        connection?.apply {
            text = status
            setTextColor(tint)
            leading(R.drawable.ic_link, tint, 18)
        }
        val dry = runtime.isEffectiveDryRun()
        environment?.apply {
            text = when {
                dry -> "演练模式"
                runtime.virtualCar.isConnected() -> "实车控制"
                else -> "实车未连接"
            }
            background = shape(if (dry) Ink.key else Ink.active, 28)
            setTextColor(if (dry) Ink.amber else Ink.mint)
        }
        setup?.refresh(snap)
        voice?.refresh(snap)
    }

    internal fun talk() {
        when (runtime.supervisor.snapshot.phase) {
            ConnectionPhase.UNBOUND, ConnectionPhase.ACTIVATING -> bindDevice()
            ConnectionPhase.OFFLINE_FALLBACK -> runtime.supervisor.refreshReadyState()
            ConnectionPhase.CONNECTING -> return
            else -> if (hasMic) runtime.triggerVoiceTalk() else askMic()
        }
    }

    internal fun runScene(scene: VoiceShortcut) {
        val caps = prefs.vehicleCapabilities
        val reasons = if (prefs.sensitiveConfirmEnabled) scene.actions.mapNotNull {
            if (caps.isActionSupported(it).first) VoiceVehicleExecutor.needsConfirmation(it) else null
        } else emptyList()
        fun execute() {
            runtime.executeShortcutDirectly(scene)
            if (tab != Tab.VOICE) open(Tab.VOICE)
        }
        if (reasons.isEmpty()) execute()
        else confirm(
            "关键操作二次确认",
            "「${scene.name}」包含以下操作，请确认周围环境安全。\n\n" + reasons.joinToString("\n"),
            "确认执行", ::execute,
        )
    }

    override fun onConnectionSnapshot(snapshot: ConnectionSnapshot) = refreshStatus(snapshot)
    override fun onOverlayChanged() { settings?.refreshKeys() }
    override fun onVehicleConnectionChanged() {
        refreshStatus(runtime.supervisor.snapshot)
        setup?.refreshVehicle()
        if (setupStep == 0 && tab == Tab.SCENES) render()
    }

    override fun onSttText(text: String) { voice?.conversation() }
    override fun onTtsText(text: String) { voice?.conversation() }
    override fun onExecutionsUpdated(results: List<ActionExecutionResult>) { voice?.conversation() }
    override fun onAudioLevel(rms: Float) { voice?.level(rms) }
    override fun onFollowUpHint(hint: String) { voice?.refresh(runtime.supervisor.snapshot) }

    override fun onSteeringKeyLearned(keyCode: Int) {
        settings?.refreshKeys()
        toast("已录制方向盘语音键 $keyCode")
    }

    override fun onPlacesUpdated() {
        if (setupStep == 3 || (setupStep == 0 && tab == Tab.PLACES)) render()
    }

    override fun onShortcutsUpdated() {
        if (setupStep == 0 && (tab == Tab.SCENES || tab == Tab.VOICE)) render()
    }
}
