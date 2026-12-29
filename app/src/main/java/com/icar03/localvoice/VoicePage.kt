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
    private val prompt = host.label("", 22, bold = true)
    private val hint = host.label("", if (host.compact) 14 else 16, Ink.muted)
    private val history = host.column()
    private val input = host.field("输入文字指令", host.draft)
    private val short = host.wide && host.screenHeight < 420
    private val dense = host.wide && host.screenHeight < 520
    private var visibleTurn: Conversation? = null

    fun build(): View = with(host) {
        val body = column().apply { clipChildren = false }
        val stage = voiceControl()
        val conversation = conversationPanel()
        val smallHeight = screenHeight < 420 || resources.configuration.fontScale > 1.25f
        if (wide) {
            val split = row().apply {
                clipChildren = false
                flex(stage, fill = true, weight = if (compact) .82f else 440f / 582f)
                flex(conversation, if (compact) 10 else 20, fill = true)
            }
            // Keep the composer outside the history viewport even in a short landscape window.
            if (smallHeight) body.put(split, height = (screenHeight - 68).coerceIn(268, 398))
            else body.flex(split)
        } else {
            body.put(stage, height = if (screenHeight > 680) 282 else 230)
            body.put(conversation, gap = 12, height = 320)
        }
        val shortcuts = runtime.shortcutManager.getAll()
        val heading = row().apply {
            flex(label("快捷组合", 20, bold = true))
            put(row().tappable(Color.TRANSPARENT) { open(Tab.SCENES) }.apply {
                minimumHeight = dp(30)
                put(note("全部"))
                put(icon(R.drawable.ic_next, Ink.muted), 16, 16, 4)
            })
        }
        if (!dense || smallHeight) body.put(heading, gap = if (roomy) 24 else 12)
        val strip = (if (wide) row() else column()).apply { clipChildren = false }
        if (shortcuts.isEmpty()) {
            strip.put(button("创建第一个组合", Ink.secondary, R.drawable.ic_plus) { editScene(null) })
        } else {
            val shown = if (wide) shortcuts.take(3) else shortcuts
            shown.forEachIndexed { i, scene ->
                val (symbol, tone) = scene.visual
                val key = row().tappable(Ink.card, 24) { runScene(scene) }.raised().apply {
                    pad(if (compact) 10 else if (roomy) 22 else 16, if (dense) 6 else 14)
                    minimumHeight = dp(if (roomy) 110 else if (dense) 64 else 84)
                }
                val size = if (roomy) 54 else if (compact) 34 else 44
                val trigger = scene.triggers.firstOrNull { it != scene.name }
                val count = "${scene.actions.size} 项动作"
                val subtitle = if (trigger.isNullOrBlank() || (wide && !roomy)) count else "$count · $trigger"
                key.contentDescription = "${scene.name}，$subtitle"
                key.put(iconTray(symbol, tone, size), size, size)
                key.flex(column().apply {
                    put(label(scene.name, if (compact) 16 else 20, bold = true).limit())
                    put(note(subtitle).limit(), gap = if (short) 2 else 4)
                }, if (compact) 8 else 16)
                if (!wide || roomy) key.put(icon(R.drawable.ic_play, Ink.muted), 21, 21, 8)
                val gap = if (i == 0) 0 else if (compact) 8 else 20
                if (wide) strip.flex(key, gap) else strip.put(key, gap = gap)
            }
        }
        body.put(strip, gap = if (dense) 8 else 14)
        if (wide && !smallHeight) {
            body.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
                val editing = bottom - top < dp(350)
                strip.visibility = if (editing) View.GONE else View.VISIBLE
                heading.visibility = strip.visibility
            }
        }
        if (!wide || smallHeight) scroll(body) else body
    }

    private fun voiceControl(): View = with(host) {
        val panel = column().apply { gravity = Gravity.CENTER }
        talk.gravity = Gravity.CENTER
        talk.tappable(Color.TRANSPARENT, 24, host::talk)
        if (roomy) talk.put(dial, 304, 304) else talk.flex(dial)
        prompt.gravity = Gravity.CENTER
        talk.put(prompt)
        if (roomy) panel.put(talk) else panel.flex(talk)
        hint.gravity = Gravity.CENTER
        hint.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        panel.put(hint, gap = if (dense) 4 else 8)
        panel
    }

    private fun conversationPanel(): View = with(host) {
        val panel = panel()
        panel.pad(if (compact) 14 else 28, if (dense) 10 else if (compact) 14 else 28)
        if (!dense) panel.put(label("当前对话", 20, bold = true))
        val viewport = scroll(history).apply {
            isScrollbarFadingEnabled = true
            clipToPadding = true
        }
        history.gravity = if (roomy) Gravity.CENTER_VERTICAL else Gravity.TOP
        panel.flex(viewport, if (dense) 0 else 10)
        val composer = row().apply {
            background = shape(Ink.secondary, 99)
            pad(if (dense) 5 else 10)
            if (!compact || !wide) put(icon(R.drawable.ic_keyboard, Ink.muted), 24, 24, 12)
        }
        input.background = null
        input.minimumHeight = dp(42)
        input.minHeight = dp(42)
        input.pad(if (compact) 9 else 12, 4)
        input.setOnFocusChangeListener { _, focused ->
            composer.background = shape(Ink.secondary, 99, if (focused) Ink.action else null)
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
        composer.put(icon(R.drawable.ic_send, Ink.onAction).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "发送指令"
        }.tappable(Ink.action, 32, ::send).pad(10), 42, 42, 4)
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
        input.hint = "输入指令或点按语音球"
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
                sample.put(icon(icon, Ink.action), 22, 22)
                sample.flex(label(example).limit(2), 12)
                sample.put(icon(R.drawable.ic_next, Ink.muted), 17, 17, 4)
                history.put(sample, gap = if (i == 0 && !dense) 8 else 0)
            }
        } else {
            if (results.isNotEmpty() && fromScene) {
                val succeeded = results.count { it.ok }
                val verb = if (results.all { it.dryRun }) "演练" else "执行"
                history.put(note("组合$verb · 成功 $succeeded / ${results.size} 项", if (succeeded == results.size) Ink.action else Ink.sun))
                history.put(label(user, bodySp + 3, bold = true), gap = 6)
            } else {
                if (user.isNotBlank()) {
                    val bubble = label(user, bodySp).apply {
                        contentDescription = "你说，$user"
                        background = shape(Ink.selected, 20)
                        pad(20, 14)
                    }
                    history.put(row().apply {
                        gravity = Gravity.END
                        setPaddingRelative(dp(12), 0, 0, 0)
                        put(bubble)
                    })
                }
                if (reply.isNotBlank()) {
                    history.put(label("小智", 16, Ink.action, true).apply {
                        leading(R.drawable.ic_brand_mark, Ink.action, 24)
                    }, gap = if (user.isBlank()) 0 else if (roomy) 48 else 18)
                    history.put(row().apply {
                        put(View(host).apply { background = shape(Ink.action, 2) }, 4, -1)
                        flex(label(reply, bodySp).apply { contentDescription = "小智，$reply" }.pad(0, 3), 12)
                    }, gap = if (compact) 6 else 16)
                }
            }
            if (results.isNotEmpty()) {
                val badges = BadgeFlow(host)
                results.forEach { result ->
                    val tone = if (result.ok) Ink.success else Ink.danger
                    val brief = result.message.substringBefore(" [sig=")
                    badges.addView(label(brief, 14, tone, true).apply {
                        leading(if (result.ok) R.drawable.ic_check else R.drawable.ic_close, tone, 16)
                        contentDescription = (if (result.ok) "成功，" else "失败，") + brief
                        background = shape(if (result.ok) Ink.mint else Ink.rose, 99)
                        pad(12, 7)
                    })
                }
                history.put(badges, gap = 16)
            }
        }
        val viewport = history.parent as? android.widget.ScrollView
        if (results.isNotEmpty()) {
            viewport?.post {
                if (visibleTurn === current) viewport.scrollTo(0, (history.height - viewport.height).coerceAtLeast(0))
            }
        } else viewport?.scrollTo(0, 0)
    }

    fun level(rms: Float) = dial.setLevel(rms)

    fun refresh(snapshot: ConnectionSnapshot) = with(host) {
        val mode = when (prefs.conversationMode) {
            ConversationMode.SINGLE_TURN -> "单轮快控"
            ConversationMode.CONTINUOUS_AUTO_LEAVE -> "连续对话 · 静默 ${prefs.autoLeaveSeconds} 秒退场"
            ConversationMode.UNLIMITED_CHAT -> "畅聊模式 · 不限时"
        }
        val state = snapshot.dialState
        val (action, detail) = when (snapshot.phase) {
            ConnectionPhase.UNBOUND, ConnectionPhase.ACTIVATING ->
                "绑定小智" to "绑定后可说话，文字和快捷组合仍可用"
            ConnectionPhase.CONNECTING -> "正在连接" to snapshot.detail
            ConnectionPhase.OFFLINE_FALLBACK -> "重新检查网络" to "当前离线，可使用文字和快捷组合"
            else -> when (state) {
                DialState.LISTENING -> "正在聆听" to runtime.followUpHint.ifBlank { "说完自动识别 · 点按随时结束" }
                DialState.SPEAKING -> "点按打断" to "小智正在播报"
                else -> if (hasMic) "点按说话" to mode else "开启麦克风" to "授权后即可使用语音"
            }
        }
        this@VoicePage.talk.isEnabled = snapshot.phase != ConnectionPhase.CONNECTING
        this@VoicePage.talk.contentDescription = action
        dial.setState(state)
        prompt.setTextColor(if (state == DialState.UNBOUND) Ink.action else Ink.ink)
        prompt.text = action
        hint.text = detail
    }
}
