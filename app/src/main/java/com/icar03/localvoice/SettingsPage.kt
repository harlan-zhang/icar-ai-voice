package com.icar03.localvoice

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.media.MediaRecorder.AudioSource
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import com.icar03.localvoice.car.VoiceKeyAccessibilityService
import com.icar03.localvoice.model.VehicleCapabilities
import com.icar03.localvoice.model.VehicleTrimPreset
import com.icar03.localvoice.overlay.FloatingMicService
import com.icar03.localvoice.ui.*

internal enum class Setting(val title: String, val icon: Int) {
    VOICE("语音对话", R.drawable.ic_mic),
    WAKE("唤醒方式", R.drawable.ic_wheel),
    SAFETY("控车安全", R.drawable.ic_shield),
    CAR("车辆硬件", R.drawable.ic_car),
    SERVICE("连接与调试", R.drawable.ic_link),
    ABOUT("关于与支持", R.drawable.ic_info),
}

internal class SettingsPage(private val host: MainActivity) {
    private val keyInfo = host.note("")
    private val overlay = host.button("") { toggleMic() }
    private val accessibility = host.button("") { openSystem(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    private val content = host.column()
    private val scroll = host.scroll(content)

    fun build() = with(host) {
        twoPane(
            Setting.values().toList(), setting,
            entry = { section, selected ->
                val tone = if (selected) Ink.mint else Ink.primary
                label(section.title, if (compact) 16 else 18, tone, selected).apply {
                    leading(section.icon, if (selected) Ink.mint else Ink.muted, if (compact) 20 else 24)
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
        val offset = scroll.scrollY
        content.removeAllViews()
        when (setting) {
            Setting.VOICE -> voice()
            Setting.WAKE -> wake()
            Setting.SAFETY -> safety()
            Setting.CAR -> hardware()
            Setting.SERVICE -> service()
            Setting.ABOUT -> about()
        }
        if (offset > 0) scroll.post { scroll.scrollTo(0, offset) }
    }

    private fun section(title: String, subtitle: String = "") = with(host) {
        if (content.childCount > 0) content.rule(inset)
        content.put(label(title, bodySp + 3, bold = true), gap = if (content.childCount == 0) 0 else inset)
        if (subtitle.isNotBlank()) content.put(note(subtitle), gap = 8)
    }

    private fun <T> options(current: T, choices: List<Pair<T, String>>, choose: (T) -> Unit) = with(host) {
        val horizontal = wide && screenWidth / resources.configuration.fontScale >= 700
        val group = if (horizontal) row() else column()
        choices.forEachIndexed { i, (key, title) ->
            val active = key == current
            val control = button(title, if (active) Ink.mint else Ink.key) {
                if (!active) {
                    choose(key)
                    fill()
                }
            }.apply { isSelected = active }
            val gap = if (i == 0) 0 else 8
            if (horizontal) group.flex(control, gap) else group.put(control, gap = gap)
        }
        content.put(group, gap = 12)
    }

    private fun voice() = with(host) {
        val mode = prefs.conversationMode
        section("对话模式", mode.desc)
        options(mode, ConversationMode.values().map { it to it.label.substringBefore("（") }, runtime::updateConversationMode)
        if (mode == ConversationMode.CONTINUOUS_AUTO_LEAVE) {
            section("静默结束时间", "小智播报后继续聆听，超过这段时间无人说话就结束对话。若服务端较快提示离开，可调短至 5 秒。")
            options(prefs.autoLeaveSeconds, listOf(5, 8, 12).map { it to "$it 秒" }, runtime::updateAutoLeaveSeconds)
        }
        section("麦克风来源")
        options(prefs.audioSource, listOf(
            AudioSource.VOICE_RECOGNITION to "语音识别",
            AudioSource.MIC to "普通麦克风",
            AudioSource.UNPROCESSED to "原始音频",
        ), runtime::updateAudioSource)
        if (!hasMic) content.put(button("授予麦克风权限", click = ::askMic), gap = 12)
    }

    private fun wake() = with(host) {
        section("方向盘语音键", "单击使用原车语音，双击或长按 0.65 秒唤醒小智。")
        content.put(toggle("接管双击和长按", prefs.steeringTakeoverEnabled, runtime::updateSteeringTakeover), gap = 10)
        content.put(keyInfo)
        content.put(row().apply {
            flex(button("录制按键") {
                runtime.steeringKeyDetector.startLearning()
                keyInfo.text = "等待录制，请按一下方向盘语音键"
            })
            flex(accessibility, 10)
        }, gap = 14)
        section("全局悬浮麦", "在导航等应用上方显示可拖动的语音入口。")
        content.put(overlay, gap = 12)
        refreshKeys()
    }

    fun refreshKeys() = with(host) {
        val key = prefs.learnedSteeringKeyCode
        keyInfo.text = if (key > 0) "已录制键值 $key" else "当前使用默认语音键（231 / 219 / 84）"
        accessibility.text = if (VoiceKeyAccessibilityService.instance == null) "开启无障碍防抢麦" else "无障碍已开启"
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
        content.put(label(if (prefs.xiaozhiBound) "已绑定" else "尚未绑定", color = Ink.mint), gap = 10)
        content.put(button("绑定教程与重新绑定", click = ::bindDevice), gap = 12)
        section("OTA 服务", id.otaUrl)
        content.put(button("自定义 OTA 地址") { editOta() }, gap = 12)
        section("高德地址搜索（Web 服务）", prefs.amapStatus)
        content.put(button("配置高德 Key") { editAmapKey { fill() } }, gap = 12)
        section("诊断", "日志可能包含设备和对话信息，请谨慎分享。")
        content.put(button("查看调试日志") { logs() }, gap = 12)
    }

    private fun about() = with(host) {
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        section("iCAR 小智语音  $version", "本软件免费使用。AI 可能误解指令，出现异常时请及时手动接管。")
        content.put(button("免责声明与行车安全须知") { disclaimer() }, gap = 14)
        section("支持作者", "微信赞赏完全自愿，不影响功能使用。点按二维码可放大。")
        content.put(icon(R.drawable.sponsor_qr).apply {
            clearColorFilter()
            contentDescription = "放大微信赞赏码"
        }.tappable(Color.WHITE) { sponsor() }.pad(6), 168, 168, 14)
    }
}
