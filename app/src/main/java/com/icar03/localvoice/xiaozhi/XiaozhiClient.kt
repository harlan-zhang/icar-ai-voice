package com.icar03.localvoice.xiaozhi

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.icar03.localvoice.ConversationMode
import com.icar03.localvoice.xiaozhi.SilenceWatchdog.Turn
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

enum class XiaozhiState(val label: String) {
    DISCONNECTED("待命"),
    CONNECTING("连接中..."),
    IDLE("已连接"),
    LISTENING("正在聆听..."),
    SPEAKING("小智播报中..."),
}

interface XiaozhiEventListener {
    fun onStateChanged(state: XiaozhiState)
    fun onLog(message: String)
    fun onSttText(text: String)
    fun onTtsText(text: String)
    fun onAudioLevel(rms: Float)
    fun onFollowUpHint(hint: String) {}
}

/**
 * On-demand WebSocket + Opus streaming voice client for Xiaozhi AI with 3 conversation policies:
 * 1. SINGLE_TURN: silently closes WebSocket right after TTS audio finishes draining.
 * 2. CONTINUOUS_AUTO_LEAVE: re-opens mic after TTS; if silent for [autoLeaveSeconds] (5/8/12s),
 *    silently closes WebSocket with zero goodbye audio and restores car music volume.
 * 3. UNLIMITED_CHAT: re-opens mic after TTS with no local silence cutoff for long-haul chatting.
 */
class XiaozhiClient(
    private val context: Context,
    private val otaClient: XiaozhiOtaClient,
    private val mcpServer: XiaozhiMcpServer,
) {

    companion object {
        private const val TAG = "XiaozhiClient"
        private const val UPLINK_SAMPLE_RATE = 16000
        private const val FRAME_DURATION_MS = 60
        private const val UPLINK_FRAME_SAMPLES = UPLINK_SAMPLE_RATE * FRAME_DURATION_MS / 1000 // 960
        private const val UPLINK_BITRATE = 24000
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private val mcpExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "xiaozhi-mcp").apply { isDaemon = true }
    }

    @Volatile
    var listener: XiaozhiEventListener? = null

    @Volatile
    var audioSource: Int = MediaRecorder.AudioSource.VOICE_RECOGNITION

    @Volatile
    var conversationMode: ConversationMode = ConversationMode.CONTINUOUS_AUTO_LEAVE

    @Volatile
    var autoLeaveSeconds: Int = 8

    @Volatile
    var state: XiaozhiState = XiaozhiState.DISCONNECTED
        private set

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var sessionId: String = ""

    @Volatile
    private var wsProtocolVersion: Int = 1

    @Volatile
    private var serverSampleRate: Int = 24000

    @Volatile
    private var serverFrameDurationMs: Int = 60

    @Volatile
    private var autoStartListenOnReady: Boolean = false

    @Volatile
    private var pendingTextOnReady: String? = null

    private val micRunning = AtomicBoolean(false)
    private var micThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var opusEncoderHandle: Long = 0L

    private val playbackRunning = AtomicBoolean(false)
    private var playbackThread: Thread? = null
    private data class Packet(val epoch: Long, val opus: ByteArray)
    private val downlinkQueue = LinkedBlockingQueue<Packet>(200)
    private val playbackLock = Any()
    private var playbackEpoch = 0L
    private var audioTrack: AudioTrack? = null
    private var opusDecoderHandle: Long = 0L
    private var focusRequest: AudioFocusRequest? = null

    private val silenceWatchdog = SilenceWatchdog(
        now = SystemClock::uptimeMillis,
        postAt = { task, time -> mainHandler.postAtTime(task, time) },
        remove = { mainHandler.removeCallbacks(it) },
        onTimeout = {
            synchronized(this) {
                if (state == XiaozhiState.LISTENING && conversationMode != ConversationMode.UNLIMITED_CHAT) {
                    emitLog("聆听超时，未收到语音识别结果，已静默退出会话")
                    disconnect()
                }
            }
        },
    )

    private var pendingPostTtsRunnable: Runnable? = null
    private var pendingDetect: Runnable? = null

    private val interrupt = XiaozhiInterrupt(
        lock = this,
        postDelayed = { task, delay -> mainHandler.postDelayed(task, delay) },
        remove = { mainHandler.removeCallbacks(it) },
        silence = { cancelTimers(); stopPlaybackQueue() },
        sendAbort = { webSocket?.send(it) },
        enterIdle = { updateState(XiaozhiState.IDLE) },
        listen = { startListening(Turn.MANUAL) },
        disconnect = ::disconnect,
    )

    @Volatile
    private var pendingConfirmationFollowUp: String? = null

    /**
     * Called by MCP when a sensitive action (tailgate, sunroof, door unlock, etc.) requires
     * verbal confirmation. Even in SINGLE_TURN mode, keeps the mic open for one confirmation
     * reply window (silently leaving if the driver stays silent).
     */
    fun requestFollowUpOnceForConfirmation(reason: String) {
        pendingConfirmationFollowUp = reason
        emitLog("⏳ 检测到二次确认场景，本轮播报结束后将自动保持开麦等待确认回复")
    }

    private fun cancelTimers() {
        silenceWatchdog.cancel()
        clearDeferredActions()
    }

    private fun clearDeferredActions() {
        pendingDetect?.let { mainHandler.removeCallbacks(it) }
        pendingDetect = null
        pendingPostTtsRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingPostTtsRunnable = null
        listener?.onFollowUpHint("")
    }

    private fun updateState(newState: XiaozhiState) {
        state = newState
        listener?.onStateChanged(newState)
    }

    private fun emitLog(msg: String) {
        Log.i(TAG, msg)
        listener?.onLog(msg)
    }

    fun isConnected(): Boolean =
        webSocket != null && state != XiaozhiState.DISCONNECTED && state != XiaozhiState.CONNECTING

    @Synchronized
    fun connect(
        wsUrl: String,
        wsToken: String,
        protocolVersion: Int = 1,
        startListeningWhenReady: Boolean = false,
        initialTextUtterance: String? = null,
    ) {
        if (!OpusNative.isLoaded) {
            emitLog("Opus 原生库加载失败：${OpusNative.loadError}")
            return
        }
        if (wsUrl.isBlank()) {
            emitLog("WebSocket 地址为空，请先完成小智绑定")
            return
        }
        disconnect()

        val id = otaClient.getIdentity()
        wsProtocolVersion = protocolVersion.coerceIn(1, 3)
        autoStartListenOnReady = startListeningWhenReady
        pendingTextOnReady = initialTextUtterance?.takeIf { it.isNotBlank() }
        sessionId = ""
        updateState(XiaozhiState.CONNECTING)

        val reqBuilder = Request.Builder()
            .url(wsUrl)
            .header("Protocol-Version", wsProtocolVersion.toString())
            .header("Device-Id", id.deviceId)
            .header("Client-Id", id.clientId)

        if (wsToken.isNotBlank()) {
            val authVal = if (wsToken.contains(" ")) wsToken else "Bearer $wsToken"
            reqBuilder.header("Authorization", authVal)
        }

        emitLog("按需连接小智语音通道: $wsUrl")
        webSocket = http.newWebSocket(reqBuilder.build(), object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val hello = JSONObject()
                    .put("type", "hello")
                    .put("version", wsProtocolVersion)
                    .put(
                        "features",
                        JSONObject()
                            .put("mcp", true)
                            .put("mcp_20260728", true)
                    )
                    .put("transport", "websocket")
                    .put(
                        "audio_params",
                        JSONObject()
                            .put("format", "opus")
                            .put("sample_rate", UPLINK_SAMPLE_RATE)
                            .put("channels", 1)
                            .put("frame_duration", FRAME_DURATION_MS)
                    )
                ws.send(hello.toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleTextMessage(ws, text)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                handleBinaryAudio(ws, bytes)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) = synchronized(this@XiaozhiClient) {
                if (webSocket === ws) {
                    webSocket = null
                    emitLog("小智语音会话已结束 (code=$code)")
                    cleanupAudioAndState()
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) = synchronized(this@XiaozhiClient) {
                if (webSocket === ws) {
                    webSocket = null
                    val httpInfo = response?.let { " HTTP ${it.code}" } ?: ""
                    emitLog("小智连接异常$httpInfo: ${t.message}")
                    cleanupAudioAndState()
                }
            }
        })
    }

    @Synchronized
    fun disconnect() {
        val ws = webSocket
        webSocket = null
        runCatching { ws?.close(1000, "client_silent_leave") }
        cleanupAudioAndState()
    }

    @Synchronized
    fun toggleTalk() {
        when (state) {
            XiaozhiState.DISCONNECTED -> {
                val url = otaClient.getCachedWsUrl()
                val token = otaClient.getCachedWsToken()
                val ver = otaClient.getCachedWsVersion()
                if (url.isBlank()) {
                    emitLog("请先完成小智 6 位验证码绑定")
                    return
                }
                connect(url, token, ver, startListeningWhenReady = true)
            }
            XiaozhiState.CONNECTING -> {
                emitLog("正在秒连小智，请稍候...")
            }
            else -> {
                if (state == XiaozhiState.SPEAKING) emitLog("已打断小智播报，重新聆听")
                if (state == XiaozhiState.LISTENING) emitLog("已手动结束当前对话")
                interrupt.toggleConnected(state, sessionId)
            }
        }
    }

    private fun startListening(turn: Turn = Turn.MANUAL) {
        val ws = webSocket ?: return
        if (state == XiaozhiState.LISTENING || interrupt.abortingTts) return
        cancelTimers()
        stopPlaybackQueue()

        val msg = JSONObject().apply {
            if (sessionId.isNotEmpty()) put("session_id", sessionId)
            put("type", "listen")
            put("state", "start")
            put("mode", "auto")
        }
        val waitSec = silenceWatchdog.start(conversationMode, autoLeaveSeconds, turn)
        val hint = when {
            turn == Turn.CONFIRMATION && waitSec != null ->
                "等待二次确认 · 请在 ${waitSec} 秒内说「确定」或「取消」，超时自动取消"
            turn == Turn.CONFIRMATION -> "等待二次确认 · 请说「确定」或「取消」"
            waitSec == null -> "畅聊模式进行中（不限时）· 点按钮可随时结束"
            turn == Turn.FOLLOW_UP -> "继续说话吧 · ${waitSec} 秒无声将静默退出"
            else -> ""
        }
        listener?.onFollowUpHint(hint)
        ws.send(msg.toString())
        updateState(XiaozhiState.LISTENING)
        startMicStreaming()
    }

    @Synchronized
    fun sendTextUtterance(text: String) {
        val ws = webSocket
        if (ws == null || !isConnected()) {
            val url = otaClient.getCachedWsUrl()
            val token = otaClient.getCachedWsToken()
            val ver = otaClient.getCachedWsVersion()
            if (url.isNotBlank()) {
                connect(url, token, ver, startListeningWhenReady = false, initialTextUtterance = text)
            } else {
                emitLog("小智未绑定，无法发送文字指令")
            }
            return
        }
        interrupt.sendTextUtterance(state, sessionId) {
            cancelTimers()
            stopMicStreaming()
            if (state == XiaozhiState.LISTENING) updateState(XiaozhiState.IDLE)
            sendDetectTextNow(ws, text)
        }
    }

    private fun sendDetectTextNow(ws: WebSocket, text: String) {
        val msg = JSONObject().apply {
            if (sessionId.isNotEmpty()) put("session_id", sessionId)
            put("type", "listen")
            put("state", "detect")
            put("text", text)
        }
        ws.send(msg.toString())
        emitLog("▶ 已发送给小智：「$text」")
    }

    @Synchronized
    private fun handleTextMessage(ws: WebSocket, raw: String) {
        if (webSocket !== ws) return
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = obj.optString("type", "")
        when (type) {
            "hello" -> {
                sessionId = obj.optString("session_id", sessionId)
                val ap = obj.optJSONObject("audio_params")
                if (ap != null) {
                    serverSampleRate = ap.optInt("sample_rate", 24000).takeIf { it in 8000..48000 } ?: 24000
                    serverFrameDurationMs = ap.optInt("frame_duration", 60).takeIf { it in 10..120 } ?: 60
                }
                initPlaybackPipeline(serverSampleRate)
                emitLog("小智会话已建立 (session=$sessionId, ${serverSampleRate}Hz)")
                updateState(XiaozhiState.IDLE)

                val queuedText = pendingTextOnReady
                pendingTextOnReady = null
                if (!queuedText.isNullOrBlank()) {
                    // Brief 350ms wait so server completes MCP tools/list warmup before handling text
                    val task = object : Runnable {
                        override fun run() = synchronized(this@XiaozhiClient) {
                            if (pendingDetect !== this || webSocket !== ws) return@synchronized
                            pendingDetect = null
                            sendDetectTextNow(ws, queuedText)
                        }
                    }
                    pendingDetect = task
                    mainHandler.postDelayed(task, 350L)
                } else if (autoStartListenOnReady) {
                    autoStartListenOnReady = false
                    startListening()
                }
            }

            "stt" -> {
                if (interrupt.abortingTts) return
                val text = (obj.opt("text") as? String)?.trim().orEmpty()
                if (silenceWatchdog.onStt(text)) listener?.onFollowUpHint("")
                if (text.isNotEmpty()) {
                    if (state == XiaozhiState.LISTENING) {
                        stopMicStreaming()
                        updateState(XiaozhiState.IDLE)
                    }
                    emitLog("  [小智 STT] 「$text」")
                    listener?.onSttText(text)
                }
            }

            "tts" -> interrupt.onTts(
                obj.optString("state", ""), state,
                start = {
                    silenceWatchdog.onTtsStart()
                    clearDeferredActions()
                    stopMicStreaming()
                    audioTrack?.play()
                    updateState(XiaozhiState.SPEAKING)
                },
                sentence = {
                    val text = obj.optString("text", "").trim()
                    if (text.isNotEmpty()) {
                        emitLog("  [小智回复] $text")
                        listener?.onTtsText(text)
                    }
                },
                afterPlayback = { schedulePostTtsAction(ws) },
            )

            "mcp" -> {
                mcpExecutor.execute {
                    if (webSocket !== ws) return@execute
                    val reply = runCatching { mcpServer.handleMcpMessage(obj) }
                        .onFailure { e -> emitLog("MCP 处理异常: ${e.message}") }
                        .getOrNull()
                    if (reply != null && webSocket === ws) {
                        val method = obj.optJSONObject("payload")?.optString("method", "")
                        if (method == "tools/list" || method == "server/discover" || method == "initialize") {
                            emitLog("  [MCP] 已响应服务端 $method（iCAR 设备工具）")
                        }
                        ws.send(reply)
                    }
                }
            }
        }
    }

    /**
     * Waits for any remaining buffered Opus TTS packets to finish playing before either
     * silently disconnecting (SINGLE_TURN) or re-opening mic (CONTINUOUS_AUTO_LEAVE / UNLIMITED_CHAT).
     */
    private fun schedulePostTtsAction(ws: WebSocket) {
        pendingPostTtsRunnable?.let { mainHandler.removeCallbacks(it) }
        val task = object : Runnable {
            private var draining = false

            override fun run() = synchronized(this@XiaozhiClient) {
                if (pendingPostTtsRunnable !== this || webSocket !== ws ||
                    state != XiaozhiState.SPEAKING) return@synchronized
                if (downlinkQueue.isNotEmpty()) {
                    draining = false
                    mainHandler.postDelayed(this, 120L)
                } else if (!draining) {
                    draining = true
                    mainHandler.postDelayed(this, 380L) // Drain the AudioTrack buffer.
                } else {
                    pendingPostTtsRunnable = null
                    val confirm = pendingConfirmationFollowUp != null
                    pendingConfirmationFollowUp = null
                    if (!confirm && conversationMode == ConversationMode.SINGLE_TURN) {
                        emitLog("单轮播报结束，已静默退出会话")
                        disconnect()
                    } else {
                        updateState(XiaozhiState.IDLE)
                        startListening(if (confirm) Turn.CONFIRMATION else Turn.FOLLOW_UP)
                    }
                }
                Unit
            }
        }
        pendingPostTtsRunnable = task
        mainHandler.postDelayed(task, 120L)
    }

    @Synchronized
    private fun handleBinaryAudio(ws: WebSocket, bytes: ByteString) {
        if (webSocket !== ws || !interrupt.acceptsAudio(state)) return
        val opus = unwrapBinaryFrame(bytes.toByteArray()) ?: return
        if (opus.isNotEmpty()) downlinkQueue.offer(Packet(playbackEpoch, opus))
    }

    private fun wrapBinaryFrame(opus: ByteArray): ByteArray = when (wsProtocolVersion) {
        2 -> {
            ByteBuffer.allocate(16 + opus.size).order(ByteOrder.BIG_ENDIAN).apply {
                putShort(2)
                putShort(0)
                putInt(0)
                putInt((System.currentTimeMillis() and 0xFFFFFFFFL).toInt())
                putInt(opus.size)
                put(opus)
            }.array()
        }
        3 -> {
            ByteBuffer.allocate(4 + opus.size).order(ByteOrder.BIG_ENDIAN).apply {
                put(0)
                put(0)
                putShort(opus.size.toShort())
                put(opus)
            }.array()
        }
        else -> opus
    }

    private fun unwrapBinaryFrame(frame: ByteArray): ByteArray? = when (wsProtocolVersion) {
        2 -> if (frame.size > 16) frame.copyOfRange(16, frame.size) else null
        3 -> if (frame.size > 4) frame.copyOfRange(4, frame.size) else null
        else -> frame
    }

    @SuppressLint("MissingPermission")
    private fun startMicStreaming() {
        if (!micRunning.compareAndSet(false, true)) return
        requestAudioFocus()

        val minBuf = AudioRecord.getMinBufferSize(
            UPLINK_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(UPLINK_FRAME_SAMPLES * 4)

        val rec = runCatching {
            AudioRecord(
                audioSource,
                UPLINK_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
        }.getOrNull()

        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            micRunning.set(false)
            emitLog("小智麦克风启动失败 (source=$audioSource)")
            return
        }

        val enc = OpusNative.nativeCreateEncoder(UPLINK_SAMPLE_RATE, 1, UPLINK_BITRATE)
        if (enc == 0L) {
            rec.release()
            micRunning.set(false)
            emitLog("Opus 编码器创建失败")
            return
        }

        audioRecord = rec
        opusEncoderHandle = enc
        rec.startRecording()

        micThread = Thread {
            val frame = ShortArray(UPLINK_FRAME_SAMPLES)
            while (micRunning.get()) {
                var offset = 0
                while (offset < frame.size && micRunning.get()) {
                    val r = rec.read(frame, offset, frame.size - offset)
                    if (r <= 0) break
                    offset += r
                }
                if (offset < frame.size || !micRunning.get()) break

                var sumSq = 0.0
                for (s in frame) sumSq += s.toDouble() * s.toDouble()
                val rms = (sqrt(sumSq / frame.size) / 32768.0).toFloat().coerceIn(0f, 1f)
                listener?.onAudioLevel(rms)

                silenceWatchdog.onFrame(rms)

                val encoded = OpusNative.nativeEncode(enc, frame, UPLINK_FRAME_SAMPLES)
                if (encoded != null && encoded.isNotEmpty()) {
                    val ws = webSocket ?: break
                    val wire = wrapBinaryFrame(encoded)
                    ws.send(wire.toByteString(0, wire.size))
                }
            }
            listener?.onAudioLevel(0f)
        }.apply {
            name = "xiaozhi-mic-opus"
            start()
        }
    }

    private fun stopMicStreaming() {
        if (!micRunning.compareAndSet(true, false)) return
        runCatching { audioRecord?.stop() }
        runCatching { micThread?.join(500) }
        runCatching { audioRecord?.release() }
        audioRecord = null
        micThread = null
        if (opusEncoderHandle != 0L) {
            runCatching { OpusNative.nativeDestroyEncoder(opusEncoderHandle) }
            opusEncoderHandle = 0L
        }
        listener?.onAudioLevel(0f)
    }

    private fun initPlaybackPipeline(sampleRate: Int) {
        stopPlaybackPipeline()

        val dec = OpusNative.nativeCreateDecoder(sampleRate, 1)
        if (dec == 0L) {
            emitLog("Opus 解码器初始化失败 ($sampleRate Hz)")
            return
        }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(sampleRate / 4)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        opusDecoderHandle = dec
        audioTrack = track
        playbackRunning.set(true)

        val maxFrameSamples = sampleRate * 120 / 1000
        playbackThread = Thread {
            while (playbackRunning.get()) {
                val packet = runCatching { downlinkQueue.poll(150, TimeUnit.MILLISECONDS) }.getOrNull()
                    ?: continue
                if (!playbackRunning.get()) break
                val pcm = OpusNative.nativeDecode(dec, packet.opus, maxFrameSamples) ?: continue
                var offset = 0
                while (offset < pcm.size) {
                    // Serialize flush with short non-blocking writes. A decoded packet from
                    // an interrupted turn stays invalid even after a new TTS starts.
                    val count = synchronized(playbackLock) {
                        if (!playbackRunning.get() || packet.epoch != playbackEpoch ||
                            !interrupt.acceptsAudio(state)) return@synchronized -1
                        track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                    }
                    if (count < 0) break
                    if (count == 0) Thread.sleep(5) else offset += count
                }
            }
        }.apply {
            name = "xiaozhi-tts-play"
            start()
        }
    }

    private fun stopPlaybackQueue() = synchronized(playbackLock) {
        playbackEpoch++
        downlinkQueue.clear()
        audioTrack?.pause()
        audioTrack?.flush()
    }

    private fun stopPlaybackPipeline() {
        playbackRunning.set(false)
        stopPlaybackQueue()
        runCatching { playbackThread?.join(400) }
        playbackThread = null
        runCatching { audioTrack?.stop(); audioTrack?.release() }
        audioTrack = null
        if (opusDecoderHandle != 0L) {
            runCatching { OpusNative.nativeDestroyDecoder(opusDecoderHandle) }
            opusDecoderHandle = 0L
        }
    }

    private fun cleanupAudioAndState() {
        interrupt.reset()
        cancelTimers()
        pendingConfirmationFollowUp = null
        stopMicStreaming()
        stopPlaybackPipeline()
        abandonAudioFocus()
        sessionId = ""
        updateState(XiaozhiState.DISCONNECTED)
    }

    private fun requestAudioFocus() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (focusRequest == null) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            focusRequest = req
            runCatching { am.requestAudioFocus(req) }
        }
    }

    private fun abandonAudioFocus() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }
}
