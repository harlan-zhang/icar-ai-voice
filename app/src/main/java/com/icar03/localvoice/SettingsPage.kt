package com.icar03.localvoice

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.widget.Switch
import android.media.MediaRecorder.AudioSource
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import com.icar03.localvoice.car.SteeringTriggerMode
import com.icar03.localvoice.car.SteeringWheelKeyDetector
import com.icar03.localvoice.car.VoiceKeyAccessibilityService
import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.model.VehicleTrimPreset
import com.icar03.localvoice.overlay.FloatingMicService
import com.icar03.localvoice.ui.*

internal enum class Setting(val title: String, val icon: Int) {
    VOICE("语音对话", R.drawable.ic_voice),
    WAKE("唤醒方式", R.drawable.ic_mic),
    SAFETY("控车安全", R.drawable.ic_shield),
    CAR("车辆硬件", R.drawable.ic_car),
    SERVICE("连接与调试", R.drawable.ic_link),
    APPEARANCE("界面外观", R.drawable.ic_sun),
}

internal class SettingsPage(private val host: MainActivity) {
    private var displayedBinding = host.prefs.xiaozhiBound
    private var overlaySwitch: Switch? = null
    private val keyInfo = host.note("")
    private var recordKey: Button? = null
    private val overlay = host.button("") { toggleMic() }
    private val accessibility = host.button("") { openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    private val content = host.column()
    private val scroll = host.scroll(content)

    fun build() = with(host) {
        twoPane(
            Setting.values().toList(), setting,
            entry = { section, selected ->
                val tone = if (selected) Ink.action else Ink.ink
                label(section.title, bodySp, tone, true).apply {
                    leading(section.icon, if (selected) Ink.action else Ink.muted, if (compact) 20 else 24)
                    compoundDrawablePadding = dp(if (compact) 8 else 16)
                    gravity = Gravity.CENTER_VERTICAL
                    pad(if (compact) 12 else 18, if (compact) 14 else 20)
                }
            },
            detail = {
                fill()
                panel().apply { flex(scroll) }
            },
            select = { setting = it; render() },
        )
    }

    private fun fill(): Unit = with(host) {
        displayedBinding = prefs.xiaozhiBound
        val offset = scroll.scrollY
        content.removeAllViews()
        content.put(label(setting.title, 22, bold = true))
        when (setting) {
            Setting.VOICE -> voice()
            Setting.WAKE -> wake()
            Setting.SAFETY -> safety()
            Setting.CAR -> hardware()
            Setting.SERVICE -> service()
            Setting.APPEARANCE -> {
                section("主题模式", "自动模式按设备本地时间切换，06:30 至 18:30 使用日间主题，其余时间使用夜间主题。")
                options(prefs.themeMode, ThemeMode.entries.map { it to it.title }) {
                    prefs.themeMode = it
                    AppTheme.apply(it)
                }
            }
        }
        if (offset > 0) scroll.post { scroll.scrollTo(0, offset) }
    }

    private fun section(title: String, subtitle: String = "", icon: Int = 0) = with(host) {
        val heading = label(title, bodySp, bold = true)
        if (icon != 0) heading.leading(icon, Ink.action, 22)
        content.put(heading, gap = if (roomy && setting == Setting.VOICE) 53 else inset)
        if (subtitle.isNotBlank()) content.put(note(subtitle), gap = 8)
    }

    private fun <T> options(current: T, choices: List<Pair<T, String>>, choose: (T) -> Unit) = with(host) {
        val horizontal = choices.all { it.second.length <= 2 } ||
            (wide && screenWidth / resources.configuration.fontScale >=
                (if (choices.any { it.second.length > 6 }) 920 else 700))
        val group = (if (horizontal) row() else column()).apply {
            background = shape(Ink.secondary, 18)
            pad(6)
        }
        choices.forEachIndexed { i, (key, title) ->
            val active = key == current
            val control = label(title, 16, if (active) Ink.action else Ink.muted, true)
                .tappable(if (active) Ink.card else Color.TRANSPARENT, 14) {
                    if (!active) {
                        choose(key)
                        if (content.isAttachedToWindow) fill()
                    }
                }.apply {
                    isSelected = active
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    pad(4, 6)
                    if (active) raised()
                }
            val gap = if (i == 0) 0 else 6
            if (horizontal) group.flex(control, gap) else group.put(control, gap = gap)
        }
        content.put(group, gap = 14)
    }

    private fun voice() = with(host) {
        val mode = prefs.conversationMode
        section("对话模式")
        options(mode, ConversationMode.entries.map { it to it.label.substringBefore("（") }, runtime::updateConversationMode)
        if (mode == ConversationMode.CONTINUOUS_AUTO_LEAVE) {
            section("静默退场时间")
            options(prefs.autoLeaveSeconds, listOf(5, 8, 12).map { it to "$it 秒" }, runtime::updateAutoLeaveSeconds)
            if (prefs.autoLeaveSeconds > 5) content.put(note("若服务端较快提示离开，可调短至 5 秒。"), gap = 6)
        } else content.put(note(mode.desc), gap = 8)

        val sources = listOf(
            AudioSource.VOICE_RECOGNITION to "语音识别",
            AudioSource.MIC to "普通麦克风",
            AudioSource.UNPROCESSED to "原始音频",
        )
        fun status(symbol: Int, tone: Int, title: String, value: String, click: () -> Unit) =
            row().tappable(Ink.wash, 20, click).apply {
                pad(if (compact) 12 else 20, if (compact) 12 else 20)
                minimumHeight = dp(if (compact) 72 else 106)
                put(iconTray(symbol, tone, 46), 46, 46)
                flex(column().apply {
                    put(note(title))
                    put(label(value, bodySp, bold = true), gap = 6)
                }, 14)
                put(icon(R.drawable.ic_next, Ink.muted), 16, 16, 8)
            }
        val source = sources.firstOrNull { it.first == prefs.audioSource }?.second ?: "系统默认"
        val microphone = status(R.drawable.ic_mic, Ink.action, "收音麦源", source) {
            val choices = column()
            lateinit var dialog: android.app.Dialog
            for ((id, name) in sources) {
                choices.put(button(name, if (id == prefs.audioSource) Ink.selected else Ink.secondary) {
                    runtime.updateAudioSource(id)
                    fill()
                    dialog.dismiss()
                }, gap = 8)
            }
            dialog = sheet("麦克风来源", choices)
        }
        val binding = status(R.drawable.ic_link, if (prefs.xiaozhiBound) Ink.success else Ink.action, "小智绑定",
            if (prefs.xiaozhiBound) "已绑定" else "未绑定", ::bindingOptions)
        val pair = wide && screenWidth >= 920
        val cards = if (pair) row() else column()
        if (pair) {
            cards.flex(microphone)
            cards.flex(binding, 16)
        } else {
            cards.put(microphone)
            cards.put(binding, gap = 10)
        }
        val gap = if (roomy) 53 else inset
        content.put(cards, gap = gap)
        if (!hasMic) content.put(button("授予麦克风权限", click = ::askMic), gap = 12)
        content.put(row().tappable(Color.TRANSPARENT) { toggleMic() }.apply {
            flex(column().apply {
                put(label("语音悬浮窗", bodySp, bold = true))
                put(note("离开应用后，仍可点按悬浮窗唤起小智"), gap = 6)
            })
            val switch = toggle("", FloatingMicService.isRunning) {}.apply {
                isClickable = false
                isFocusable = false
            }
            overlaySwitch = switch
            put(switch, gap = 12)
        }, gap = gap)
        micSizeOptions()
    }

    private fun wake() = with(host) {
        section("方向盘语音键", "默认短按方向盘语音键唤醒或打断小智，保留原车长按功能。开启无障碍后会在接管时自动关闭原车语音。", R.drawable.ic_wheel)
        content.put(toggle("启用方向盘语音键接管", prefs.steeringTakeoverEnabled, runtime::updateSteeringTakeover), gap = 10)
        options(prefs.steeringTriggerMode, SteeringTriggerMode.entries.map { it to it.label }, runtime::updateSteeringMode)
        content.put(accessibility, gap = 12)
        content.put(keyInfo, gap = 14)
        content.put(row().apply {
            flex(button("录制按键", Ink.action) {
                val detector = runtime.steeringKeyDetector
                if (detector.isLearning()) detector.stopLearning() else detector.startLearning()
                refreshKeys()
            }.also { recordKey = it })
            flex(button("恢复默认") {
                runtime.restoreSteeringKeys()
                refreshKeys()
                toast("已恢复默认方向盘语音键")
            }, 10)
        }, gap = 14)
        section("全局悬浮麦", "在导航等应用上方显示可拖动的语音入口。")
        content.put(overlay, gap = 12)
        micSizeOptions()
        refreshKeys()
    }

    private fun micSizeOptions() = with(host) {
        content.put(label("悬浮球大小", bodySp, bold = true), gap = inset)
        options(prefs.floatingMicSizeDp, listOf(
            54 to "小", AppPrefs.DEFAULT_MIC_SIZE to "中", 84 to "大", 100 to "超大",
        ), runtime::updateFloatingMicSize)
    }

    private fun bindingOptions(): Unit = with(host) {
        if (!prefs.xiaozhiBound) return@with bindDevice()
        lateinit var dialog: android.app.Dialog
        dialog = sheet("小智绑定", bindingActions("重新绑定") { dialog.dismiss() })
    }

    private fun bindingActions(rebindTitle: String, close: () -> Unit = {}) = with(host) {
        row().apply {
            flex(button(rebindTitle) {
                close()
                bindDevice()
            }, weight = if (rebindTitle.length > 5) 1.7f else 1f)
            flex(button("解除绑定", Ink.rose, tint = Ink.danger) {
                close()
                confirm("解除小智绑定",
                    "将断开小智语音并重置本机设备 ID，保留自定义 OTA 地址。再次使用时，请在 xiaozhi.me 输入新的激活码绑定。旧设备可在控制台手动删除。",
                    "解除绑定") {
                    runtime.unbindXiaozhi()
                    toast("已解除小智绑定")
                    refreshBinding()
                }
            }, gap = 10)
        }
    }

    fun refreshBinding() {
        if (displayedBinding != host.prefs.xiaozhiBound &&
            (host.setting == Setting.VOICE || host.setting == Setting.SERVICE)
        ) fill()
    }

    fun refreshKeys() = with(host) {
        overlaySwitch?.isChecked = FloatingMicService.isRunning
        val key = prefs.learnedSteeringKeyCode
        val learning = runtime.steeringKeyDetector.isLearning()
        recordKey?.text = if (learning) "取消录制" else "录制按键"
        keyInfo.text = when {
            learning -> "等待录制，请按一下方向盘语音键（支持 CAN 582 / 系统 231）"
            key > 0 -> "已录制方向盘语音键 $key"
            else -> "默认语音键（${SteeringWheelKeyDetector.DEFAULT_VOICE_KEYCODES.joinToString(" / ")}）"
        }
        accessibility.text = if (VoiceKeyAccessibilityService.instance == null) "无障碍未开启 · 点此开启" else "无障碍已开启 · 管理"
        overlay.text = if (FloatingMicService.isRunning) "关闭悬浮麦" else "开启悬浮麦"
    }

    private fun toggleMic() = with(host) {
        when {
            FloatingMicService.isRunning -> FloatingMicService.stop(host)
            !Settings.canDrawOverlays(host) -> {
                toast("授予悬浮窗权限后，请再次点按开启")
                openSystem(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            !hasMic -> askMic()
            else -> FloatingMicService.start(host)
        }
    }

    private fun openSystem(intent: Intent) {
        try {
            host.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            host.toast("当前设备没有提供此设置入口")
        }
    }

    private fun safety() = with(host) {
        section("行车保护")
        content.put(toggle("非 P 挡限制高风险操作", prefs.safetyGuardEnabled) { prefs.safetyGuardEnabled = it })
        content.put(note("限制解锁车门、操作电动尾门及洗车等模式。"))
        content.put(toggle("关键控车二次确认", prefs.sensitiveConfirmEnabled) { prefs.sensitiveConfirmEnabled = it }, gap = 10)
        content.put(note("操作天窗、尾门等功能时，语音和触屏组合会要求再次确认。"))
        section("控车模式", "自动模式在车控服务连接时启用实车控制，断开时转为演练。")
        options(prefs.dryRunMode, listOf(-1 to "自动", 1 to "仅演练", 0 to "强制实车")) {
            prefs.dryRunMode = it
            render()
        }
        content.put(button("查看免责声明与行车安全须知") { disclaimer() }, gap = inset)
    }

    private fun hardware() = with(host) {
        val caps = prefs.vehicleCapabilities
        val source = VehicleTrimPreset.fromId(caps.presetId)
        val probe = runtime.lastAutoDetectResult
        content.put(titleRow(source.label, button("识别本车") {
            val result = runtime.probeVehicleCapabilities()
            toast(result.summary)
            fill()
        }))
        content.put(note(if (probe?.detectedAny == true) probe.modelSummary else "未读取到原厂配置码，请核对预设和硬件开关。"), gap = 10)
        val presets = listOf(VehicleTrimPreset.ICAR03_BASE, VehicleTrimPreset.ICAR03_MID, VehicleTrimPreset.ICAR03_TOP)
        options(source, presets.map { it to it.label }) { preset ->
            confirm("切换至${preset.label}", "${preset.desc}。切换会替换当前的硬件配置。", "应用预设") {
                runtime.updateVehicleCapabilities(VehicleCapabilities.forPreset(preset))
                fill()
            }
        }
        val excluded = caps.unsupportedFeatureNames()
        section("本车硬件", if (excluded.isEmpty()) "已开放全部可选硬件" else "未配备并已屏蔽 · ${excluded.joinToString("、")}")
        val entries = listOf<Triple<String, Boolean, (VehicleCapabilities, Boolean) -> VehicleCapabilities>>(
            Triple("前雾灯（iCAR 03 全系默认无）", caps.frontFogLight) { c, v -> c.copy(frontFogLight = v) },
            Triple("后雾灯", caps.rearFogLight) { c, v -> c.copy(rearFogLight = v) },
            Triple("后雨刮", caps.rearWiper) { c, v -> c.copy(rearWiper = v) },
            Triple("前风挡电加热丝", caps.frontWindHeat) { c, v -> c.copy(frontWindHeat = v) },
            Triple("外后视镜加热 / 后除霜", caps.mirrorHeat) { c, v -> c.copy(mirrorHeat = v) },
            Triple("外后视镜电动折叠", caps.mirrorFold) { c, v -> c.copy(mirrorFold = v) },
            Triple("主驾座椅加热", caps.driverSeatHeat) { c, v -> c.copy(driverSeatHeat = v) },
            Triple("副驾座椅加热", caps.passengerSeatHeat) { c, v -> c.copy(passengerSeatHeat = v) },
            Triple("主驾座椅通风", caps.driverSeatVent) { c, v -> c.copy(driverSeatVent = v) },
            Triple("副驾座椅通风", caps.passengerSeatVent) { c, v -> c.copy(passengerSeatVent = v) },
            Triple("主驾座椅按摩", caps.driverSeatMassage) { c, v -> c.copy(driverSeatMassage = v) },
            Triple("副驾座椅按摩", caps.passengerSeatMassage) { c, v -> c.copy(passengerSeatMassage = v) },
            Triple("方向盘加热", caps.steeringHeat) { c, v -> c.copy(steeringHeat = v) },
            Triple("电动全景天窗", caps.sunroof) { c, v -> c.copy(sunroof = v) },
            Triple("电动遮阳帘", caps.sunshade) { c, v -> c.copy(sunshade = v) },
            Triple("电动尾门（PLG）", caps.tailgate) { c, v -> c.copy(tailgate = v) },
            Triple("手机无线充电（WPC）", caps.wirelessCharge) { c, v -> c.copy(wirelessCharge = v) },
            Triple("车内氛围灯", caps.ambientLight) { c, v -> c.copy(ambientLight = v) },
            Triple("等离子 / 负离子净化", caps.ionGenerator) { c, v -> c.copy(ionGenerator = v) },
            Triple("360° 全景影像（AVM）", caps.avm360) { c, v -> c.copy(avm360 = v) },
            Triple("原厂行车记录仪（DVR）", caps.dvr) { c, v -> c.copy(dvr = v) },
        )
        val columns = if (wide && screenWidth >= 1040) 2 else 1
        entries.chunked(columns).forEach { batch ->
            val line = row()
            batch.forEachIndexed { index, (name, checked, change) ->
                line.flex(toggle(name, checked) { on ->
                    runtime.updateVehicleCapabilities(change(caps, on).copy(presetId = VehicleTrimPreset.CUSTOM.id))
                    fill()
                }, gap = if (index == 0) 0 else 26)
            }
            if (batch.size < columns) line.flex(View(host), 26)
            content.put(line)
        }
    }

    private fun service() = with(host) {
        val id = runtime.xiaozhiOta.getIdentity()
        section("小智设备", "设备 ID  ${id.deviceId}")
        content.put(label(if (prefs.xiaozhiBound) "已绑定" else "尚未绑定", color = Ink.action), gap = 10)
        val binding = if (prefs.xiaozhiBound) bindingActions("绑定教程与重新绑定")
            else button("去绑定", Ink.action, click = ::bindDevice)
        content.put(binding, gap = 12)
        section("OTA 服务", id.otaUrl)
        content.put(button("自定义 OTA 地址") { editOta() }, gap = 12)
        section("高德地址搜索（Web 服务）", prefs.amapStatus)
        content.put(button("配置高德 Key") { editAmapKey { fill() } }, gap = 12)
        section("诊断", "日志可能包含设备和对话信息，请谨慎分享。")
        content.put(button("查看调试日志") { logs() }, gap = 12)

        val version = packageManager.getPackageInfo(packageName, 0).versionName
        section("iCAR 智语  $version", "本软件免费使用。AI 可能误解指令，出现异常时请及时手动接管。")
        content.put(button("免责声明与行车安全须知") { disclaimer() }, gap = 14)
        content.put(button("赞助支持", symbol = R.drawable.ic_sponsor) { open(Tab.SPONSOR) }, gap = 12)
        content.put(button("开源字体许可", symbol = R.drawable.ic_info) {
            val license = assets.open("fonts/OFL.txt").bufferedReader().use { it.readText() }
            sheet("Noto Sans SC · SIL OFL 1.1", note(license))
        }, gap = 12)
    }
}
