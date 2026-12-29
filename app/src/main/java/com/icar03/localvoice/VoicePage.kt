package com.icar03.localvoice

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import com.icar03.localvoice.ui.*
import com.icar03.localvoice.xiaozhi.ConnectionPhase
import com.icar03.localvoice.xiaozhi.ConnectionSnapshot

internal class VoicePage(private val host: MainActivity) {
    private val runtime = host.runtime
    private val dial = VoiceDial(host)
    private val talk = host.column()
    private val prompt = host.label("", if (host.compact) 23 else 30, bold = true)
    private val hint = host.note("")
    private val history = host.column()
    private val input = host.field("输入文字指令", host.draft)
    private val short = host.wide && host.screenHeight < 420
    private val dense = host.wide && host.screenHeight < 520
    private var visibleTurn: Conversation? = null

    fun build(): View = with(host) {
        val body = column()
        val stage = voiceControl()
        val conversation = conversationPanel()
        val smallHeight = screenHeight < 310 || resources.configuration.fontScale > 1.25f
        if (wide) {
            val split = row().apply {
                flex(stage, fill = true, weight = 1.12f)
                flex(conversation, inset, fill = true)
            }
            if (smallHeight) body.put(split, height = 320) else body.flex(split)
        } else {
            body.put(stage, height = if (screenHeight > 680) 247 else 211)
            body.put(conversation, gap = 12, height = 286)
        }
        val shortcuts = runtime.shortcutManager.getAll()
        val heading = titleRow("快捷组合", button("管理组合", Color.TRANSPARENT, tint = Ink.mint) {
            open(Tab.SCENES)
        })
        if (!compact || !wide) body.put(heading, gap = if (compact) 2 else 12)
        val strip = if (wide) row() else column()
        if (shortcuts.isEmpty()) {
            body.put(button("创建第一个组合", Ink.key, R.drawable.ic_plus) { editScene(null) })
        } else {
            val shown = if (wide) shortcuts.take(if (screenWidth >= 1100) 4 else 3) else shortcuts
            val stacked = wide && screenHeight >= 620 && screenWidth >= 900
            shown.forEachIndexed { i, scene ->
                val (symbol, tone) = scene.visual
                val key = (if (stacked) column() else row()).tappable(Ink.panel, 22) { runScene(scene) }
                    .pad(if (compact) 10 else 16, if (dense) 6 else if (compact) 12 else 15)
                val size = if (stacked) 48 else if (compact) 36 else 42
                val title = label(scene.name, bodySp + 1, bold = true).limit()
                val trigger = scene.triggers.firstOrNull()?.let { "“$it”" } ?: "${scene.actions.size} 项动作"
                val subtitle = note(trigger).limit()
                key.contentDescription = "${scene.name}，$trigger，${scene.actions.size} 项动作"
                if (stacked) {
                    key.gravity = Gravity.CENTER
                    key.put(iconTray(symbol, tone, size), size, size)
                    key.put(title.apply { gravity = Gravity.CENTER }, gap = 8)
                    key.put(subtitle.apply { gravity = Gravity.CENTER }, gap = 4)
                } else {
                    key.put(iconTray(symbol, tone, size), size, size)
                    key.flex(column().apply {
                        put(title)
                        put(subtitle, gap = if (short) 2 else 4)
                    }, if (compact) 8 else 12)
                    if (!wide) key.put(icon(R.drawable.ic_play, Ink.muted), 20, 20, 6)
                }
                val gap = if (i == 0) 0 else if (compact) 8 else 14
                if (wide) strip.flex(key, gap) else strip.put(key, gap = gap)
            }
            body.put(strip, gap = if (compact) 8 else 5)
        }
        val safety = note("AI 可能识别或执行有误，请注意行车安全").apply {
            gravity = Gravity.CENTER
            leading(R.drawable.ic_shield, Ink.muted, 17)
            contentDescription = "$text，查看免责声明"
        }.tappable(Color.TRANSPARENT) { disclaimer() }
        body.put(safety, width = -2, gap = if (compact) 0 else 5)
        body.gravity = Gravity.CENTER_HORIZONTAL
        if (wide && !smallHeight) {
            body.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, _ ->
                val editing = input.hasFocus() && bottom < dp(screenHeight - 160)
                strip.visibility = if (editing) View.GONE else View.VISIBLE
                heading.visibility = strip.visibility
                safety.visibility = strip.visibility
            }
        }
        if (!wide || smallHeight) scroll(body) else body
    }

    private fun voiceControl(): View = with(host) {
        val panel = column()
        talk.gravity = Gravity.CENTER
        talk.tappable(Color.TRANSPARENT, 24, host::talk)
        talk.flex(dial)
        prompt.gravity = Gravity.CENTER
        talk.put(prompt, gap = 1)
        panel.flex(talk)
        hint.gravity = Gravity.CENTER
        hint.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        panel.put(hint, gap = 7)
        panel.pad(0, if (compact) 4 else 14)
    }

    private fun conversationPanel(): View = with(host) {
        val panel = panel()
        if (dense) panel.pad(inset, 9)
        panel.flex(scroll(history))
        val composer = row().apply {
            background = shape(0x10E3F6FF, 40, Ink.line)
            pad(5, 5)
        }
        input.background = null
        input.pad(if (compact) 9 else 15, 6)
        input.setOnFocusChangeListener { _, focused ->
            composer.background = shape(0x10E3F6FF, 40, if (focused) Ink.mint else Ink.line)
        }
        input.imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun afterTextChanged(s: Editable?) { draft = s.toString() }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        })
        fun send() {
            val command = input.text.toString().trim()
            if (command.isEmpty()) {
                input.error = "请输入指令"
                return
            }
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
            input.setText("")
            input.clearFocus()
            runtime.submitTextCommand(command)
        }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) { send(); true } else false
        }
        draftCursor?.let { cursor ->
            input.requestFocus()
            input.setSelection(cursor.coerceIn(0, input.length()))
            draftCursor = null
        }
        composer.flex(input)
        composer.put(icon(R.drawable.ic_send, Ink.onAccent).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "发送指令"
        }.tappable(Ink.mint, 32, ::send).pad(13), keySize, keySize, 4)
        panel.put(composer, gap = if (dense) 5 else 10)
        panel
    }

    fun cursor() = if (input.hasFocus()) input.selectionStart else null

    fun conversation(): Unit = with(host) {
        val current = runtime.conversation
        if (current === visibleTurn) return@with
        visibleTurn = current
        val (user, reply, results, fromScene) = current
        history.removeAllViews()
        input.hint = "输入文字指令"
        if (user.isBlank() && reply.isBlank() && results.isEmpty()) {
            if (short) input.hint = "输入指令或点选示例"
            else history.put(label("试试这样说", bodySp + 3, bold = true))
            val examples = listOf(
                R.drawable.ic_rain to "打开后雨刮和后视镜加热",
                R.drawable.ic_pin to "导航去${runtime.poiMatcher.getPlaces().firstOrNull()?.name ?: "附近的充电站"}",
                R.drawable.ic_car to "查一下电量和车内温度",
            )
            val visibleExamples = if (short) examples.take(2) else examples
            visibleExamples.forEachIndexed { i, (icon, example) ->
                if (i > 0) history.rule()
                val sample = row().tappable(Color.TRANSPARENT) {
                    input.setText(example)
                    input.setSelection(example.length)
                }.pad(2, if (compact) 9 else 16)
                sample.put(icon(icon, Ink.mint), 22, 22)
                sample.flex(label(example).limit(2), 12)
                sample.put(icon(R.drawable.ic_next, Ink.muted), 17, 17, 4)
                history.put(sample, gap = if (i == 0 && !dense) 8 else 0)
            }
        } else {
            if (results.isNotEmpty() && fromScene) {
                val succeeded = results.count { it.ok }
                val verb = if (results.all { it.dryRun }) "演练" else "执行"
                history.put(note("组合$verb · 成功 $succeeded / ${results.size} 项", if (succeeded == results.size) Ink.mint else Ink.amber))
                history.put(label(user, bodySp + 3, bold = true), gap = 6)
            } else {
                if (user.isNotBlank()) {
                    val bubble = label(user, bodySp + 1).apply {
                        contentDescription = "你说，$user"
                        val round = dp(18).toFloat()
                        val tip = dp(3).toFloat()
                        background = shape(Ink.active, 18, Ink.mint.withAlpha(88)).apply {
                            cornerRadii = floatArrayOf(round, round, round, round, tip, tip, round, round)
                        }
                        pad(16, 11)
                    }
                    history.put(row().apply {
                        gravity = Gravity.END
                        setPaddingRelative(dp(12), 0, 0, 0)
                        put(bubble)
                    })
                }
                if (reply.isNotBlank()) {
                    history.put(row().apply {
                        put(View(host).apply { background = shape(Ink.mint, 2) }, 3, -1)
                        flex(label(reply, bodySp + 1).apply { contentDescription = "小智，$reply" }.pad(0, 3), 12)
                    }, gap = if (user.isBlank()) 0 else 18)
                }
            }
            if (results.isNotEmpty()) {
                val badges = BadgeFlow(host)
                results.forEach { result ->
                    val tone = if (result.ok) Ink.mint else Ink.rose
                    val brief = result.message.substringBefore(" [sig=")
                    badges.addView(label(brief, noteSp - 1, tone).apply {
                        leading(if (result.ok) R.drawable.ic_check else R.drawable.ic_close, tone, 16)
                        contentDescription = (if (result.ok) "成功，" else "失败，") + brief
                        background = shape(tone.withAlpha(17), 12, tone.withAlpha(50))
                        pad(10, 7)
                    })
                }
                history.put(badges, gap = 16)
            }
        }
        (history.parent as? View)?.scrollTo(0, 0)
    }

    fun level(rms: Float) = dial.setLevel(rms)

    fun refresh(snapshot: ConnectionSnapshot) = with(host) {
        val mode = when (prefs.conversationMode) {
            ConversationMode.SINGLE_TURN -> "单轮快控"
            ConversationMode.CONTINUOUS_AUTO_LEAVE -> "连续对话 · 静默 ${prefs.autoLeaveSeconds} 秒后结束"
            ConversationMode.UNLIMITED_CHAT -> "畅聊模式 · 不限时"
        }
        val state = snapshot.dialState
        val (action, detail) = when (snapshot.phase) {
            ConnectionPhase.UNBOUND, ConnectionPhase.ACTIVATING ->
                "绑定小智" to "绑定后可说话，文字和快捷组合仍可用"
            ConnectionPhase.CONNECTING -> "正在连接" to snapshot.detail
            ConnectionPhase.OFFLINE_FALLBACK -> "重新检查网络" to "当前离线，可使用文字和快捷组合"
            else -> when (state) {
                DialState.LISTENING -> "正在聆听" to runtime.followUpHint.ifBlank { "说完后稍作停顿，或点按结束" }
                DialState.SPEAKING -> "点按打断" to "小智正在播报"
                else -> if (hasMic) "点按说话" to mode else "开启麦克风" to "授权后即可使用语音"
            }
        }
        this@VoicePage.talk.isEnabled = snapshot.phase != ConnectionPhase.CONNECTING
        this@VoicePage.talk.contentDescription = action
        dial.setState(state)
        prompt.setTextColor(if (state == DialState.UNBOUND) Ink.mint else Ink.primary)
        prompt.text = action
        hint.text = detail
    }
}
