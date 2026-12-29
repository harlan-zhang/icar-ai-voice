package com.icar03.localvoice

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.icar03.localvoice.ui.*
import com.icar03.localvoice.xiaozhi.ConnectionPhase
import com.icar03.localvoice.xiaozhi.ConnectionSnapshot

internal const val FULL_DISCLAIMER_TEXT =
    "1. AI 随机性与出错风险：本软件的语音理解、意图判断与控车指令均由您自行绑定的大语言模型（AI）生成。AI 具有一定随机性与不确定性，存在听错、误解、漏执行或误触发的风险，控车结果可能与您的预期不符。\n\n" +
    "2. 行车安全第一原则：本软件虽内置了车型硬件能力过滤、关键操作二次确认与非 P 挡安全护栏，但仍仅作辅助便利工具，绝不能替代驾驶员判断。行车途中请始终专注路况、双手掌控车辆；如发现任何异常或误操作，请立即手动接管。\n\n" +
    "3. 责任自负声明：本软件为车友公益免费开源/分享工具，作者不对因 AI 识别偏差、误控车、网络波动、车辆固件差异或不当使用导致的任何直接或间接损失承担责任，使用即视为您已知晓并自愿承担全部使用风险。\n\n" +
    "4. 语音交互直连您绑定的小智服务。详细地址输入满 2 字后自动联网联想。配置高德 Web 服务 Key 时使用高德，否则使用 Photon。所选服务会收到搜索词、参考区域或坐标和查址标记。授权后，前台编辑或选点可请求系统定位，小智查询时可读取最近位置。未授权或定位不可用时，已配置 Key 会请求高德按 IP 识别城市。配置 Key 后，语音搜地点、常用地点和文字导航可向高德发送位置和目的地名称或地址以查找坐标。未配置 Key 的主动搜索使用 Photon。查实时路况会向高德发送起终点坐标。车况、位置、地点和路况查询结果会传给小智播报。OpenStreetMap 会收到所查看区域的地图请求。"

private const val CONSOLE = "https://xiaozhi.me"

internal class SetupPage(private val host: MainActivity) {
    private val step = host.setupStep
    private val split = host.wide && host.screenHeight >= 400 && host.resources.configuration.fontScale <= 1.25f
    private val vehicle = host.note("")
    private val code = host.label("", if (host.compact) 35 else 49, Ink.action, true)
    private val status = host.note("")
    private val copy = host.button("复制激活码", Ink.action) {
        val value = host.runtime.supervisor.snapshot.activationCode
        if (value.isNotBlank()) host.copy("激活码", value)
    }
    private val refresh = host.button("刷新状态") { host.fetchCode() }
    private val proceed = host.button("继续", Ink.action) { host.leaveBinding() }

    fun build(): View = with(host) {
        val root = column().pad(if (compact) 16 else 36, if (compact) 10 else 24)
        val header = row()
        val markSize = if (compact) 30 else 42
        header.put(icon(R.drawable.ic_brand_mark), markSize, markSize)
        header.flex(label("iCAR 智语", if (compact) 18 else 24, bold = true), 8)
        if (!prefs.onboardingDone) {
            header.put(note("第 $step / 3 步", Ink.action))
            val progress = row()
            repeat(3) { index ->
                progress.put(View(host).apply {
                    background = shape(if (index < step) Ink.action else Ink.secondary, 3)
                }, if (wide) 42 else 17, 5, gap = 5)
            }
            if (screenWidth / resources.configuration.fontScale >= 365) header.put(progress, gap = 8)
        }
        root.put(header)
        val intro = introPanel()
        val body = when (step) {
            1 -> safety()
            2 -> activation()
            else -> places()
        }
        if (split) {
            root.flex(row().apply {
                flex(scroll(intro), weight = 0.8f, fill = true)
                flex(body, inset, fill = true)
            }, inset)
            root
        } else {
            root.put(intro, gap = 10)
            root.put(body, gap = 12)
            scroll(root)
        }
    }

    private fun introPanel() = with(host) {
        val intro = column().apply { gravity = Gravity.CENTER_VERTICAL }
        val (symbol, title, sub) = when (step) {
            1 -> Triple(R.drawable.ic_brand_mark, "你好，我是小智", "一句话控制多项车内功能，或说出常用地名，让高德为你导航。")
            2 -> Triple(R.drawable.ic_link, "绑定小智", "手机扫码登录，在控制台选择「智能体 → 添加设备」，输入六位激活码。")
            else -> Triple(R.drawable.ic_pin, "常去哪里？", "为地点添加别名，方便用语音导航。也可以稍后在「常用地点」中添加。")
        }
        if (step == 1) {
            val size = if (compact) 70 else 112
            intro.put(iconTray(symbol, Ink.action, size).pad(size / 9), size, size)
        } else if (wide && !compact) intro.put(icon(symbol), 50, 50)
        intro.put(label(title, if (compact) 27 else 38, bold = true), gap = if (compact) 8 else 20)
        intro.put(label(sub, bodySp, Ink.muted), gap = 12)
        when (step) {
            1 -> {
                intro.rule(inset)
                intro.put(vehicle, gap = 14)
                refreshVehicle()
                if (!hasMic) intro.put(button("授予麦克风权限", Ink.secondary, R.drawable.ic_mic, click = ::askMic), gap = 14)
                else intro.put(note("已授予麦克风权限", Ink.action), gap = 12)
            }
            2 -> {
                val size = if (compact) 112 else 158
                val link = ImageView(host).apply {
                    contentDescription = "扫码登录小智控制台"
                    setImageBitmap(QrGenerator.generate(CONSOLE, dp(size)))
                }
                intro.put(link, size, size, inset)
                intro.put(button("打开 xiaozhi.me", Color.TRANSPARENT, tint = Ink.action) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CONSOLE)))
                    } catch (_: ActivityNotFoundException) {
                        toast("未找到浏览器，请用手机扫码")
                    }
                }, width = -2)
            }
            else -> {
                intro.put(note("例如，把「单位」设为公司的别名。"), gap = 12)
            }
        }
        intro
    }

    fun refreshVehicle() = with(host) {
        vehicle.text = when {
            !runtime.virtualCar.isConnected() -> "未连接车控服务"
            runtime.isEffectiveDryRun() -> "车控服务已连接 · 演练模式"
            else -> "车控服务已连接 · 实车控制"
        }
    }

    private fun safety() = with(host) {
        val box = panel()
        box.put(label("免责声明与行车安全须知", bodySp + 3, Ink.ink, true).apply {
            leading(R.drawable.ic_shield, Ink.sun, 24)
        })
        val terms = label(FULL_DISCLAIMER_TEXT, bodySp, Ink.ink).apply {
            setLineSpacing(0f, 1.18f)
            pad(8, 0)
        }
        box.content(terms)
        box.rule(12)
        val agree = check("我已阅读并同意，知晓 AI 可能出错，愿意承担使用风险。", accepted)
        agree.setOnCheckedChangeListener { _, checked -> accepted = checked }
        box.put(agree, gap = 4)
        box.put(button("同意并继续", Ink.action) {
            if (agree.isChecked) {
                prefs.disclaimerAccepted = true
                bindDevice()
            } else toast("请先阅读并勾选行车安全须知")
        }, gap = 8)
        box
    }

    private fun activation() = with(host) {
        val box = panel()
        val details = column().apply { gravity = Gravity.CENTER_VERTICAL }
        details.put(label("设备激活码", bodySp + 3, bold = true))
        code.typeface = Typeface.MONOSPACE
        code.letterSpacing = 0.09f
        details.put(code, gap = 10)
        details.put(status, gap = 10)
        details.put(row().apply {
            flex(copy)
            flex(refresh, 10)
            flex(proceed, 10)
        }, gap = inset)
        details.put(note("建议在智能体设置中开启设备 MCP，允许小智调用车控工具。"), gap = 18)
        details.put(note("设备 ID  ${runtime.xiaozhiOta.getIdentity().deviceId}"), gap = 8)
        box.content(details)
        box.rule(12)
        box.put(row().apply {
            flex(button("自定义 OTA", Color.TRANSPARENT, tint = Ink.muted) { editOta() })
            flex(button(if (prefs.onboardingDone) "返回" else "暂不绑定") { leaveBinding() }, 8)
        }, gap = 10)
        box
    }

    fun refresh(snapshot: ConnectionSnapshot) {
        if (step != 2) return
        val ready = snapshot.phase in listOf(ConnectionPhase.READY, ConnectionPhase.ONLINE)
        val busy = snapshot.phase == ConnectionPhase.CONNECTING
        code.text = when {
            ready -> "已绑定"
            snapshot.activationCode.isNotEmpty() -> snapshot.activationCode
            else -> "------"
        }
        status.text = when (snapshot.phase) {
            ConnectionPhase.OFFLINE_FALLBACK -> "网络未连接。联网后点「刷新状态」，或暂不绑定。"
            ConnectionPhase.UNBOUND -> "未能获取激活码，请检查网络和 OTA 地址后重试。"
            else -> snapshot.detail
        }
        copy.isEnabled = snapshot.activationCode.isNotBlank()
        copy.alpha = if (copy.isEnabled) 1f else 0.5f
        refresh.isEnabled = !busy
        refresh.alpha = if (busy) 0.5f else 1f
        proceed.visibility = if (ready) View.VISIBLE else View.GONE
        copy.visibility = if (ready) View.GONE else View.VISIBLE
    }

    private fun places() = with(host) {
        val box = panel()
        box.put(titleRow("常用地点", button("添加地点", Ink.secondary, R.drawable.ic_plus) { editPlace(null) }))
        val list = column()
        val places = runtime.poiMatcher.getPlaces()
        if (places.isEmpty()) list.put(note("暂未添加地点"))
        for (entry in places.withIndex()) {
            val place = entry.value
            val item = column().tappable(Color.TRANSPARENT) { editPlace(entry) }.pad(6, 12)
            item.put(label(place.name, bold = true))
            if (place.aliases.isNotEmpty()) item.put(note(place.aliases.joinToString("、")).limit(), gap = 4)
            val mode = if (place.hasCoordinates) "已设坐标" else "按名称导航"
            item.put(note(listOf(mode, place.address).filter { it.isNotBlank() }.joinToString(" · "), Ink.action).limit(), gap = 4)
            list.put(item)
            list.rule()
        }
        box.content(list)
        box.put(button("进入语音助手", Ink.action, click = ::finishSetup), gap = 12)
        box
    }

    private fun LinearLayout.content(child: View) {
        if (split) {
            flex(host.scroll(child), gap = 14)
        } else put(child, gap = 14)
    }
}
