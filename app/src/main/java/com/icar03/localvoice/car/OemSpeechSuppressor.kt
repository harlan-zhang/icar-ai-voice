package com.icar03.localvoice.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log

private const val SUPPRESSION_MS = 1600L

/** Only a steering takeover opens a window. An ordinary OEM wake just updates the ID. */
internal class OemSpeechSuppressor {
    @Volatile var activeDialogId: String? = null
        private set
    @Volatile var suppressUntilMs = -1L
        private set

    @Synchronized
    fun armSuppression(nowMs: Long, windowMs: Long = SUPPRESSION_MS, isAwake: Boolean = false): String? {
        suppressUntilMs = maxOf(suppressUntilMs, nowMs + windowMs)
        return activeDialogId ?: if (isAwake) "" else null
    }

    fun isSuppressing(nowMs: Long) = nowMs <= suppressUntilMs

    @Synchronized
    fun onDialogStart(dialogId: String, nowMs: Long): Boolean {
        activeDialogId = dialogId
        return isSuppressing(nowMs)
    }

    @Synchronized
    fun onDialogEnd(dialogId: String) {
        if (dialogId.isEmpty() || activeDialogId == dialogId) activeDialogId = null
    }
}

/** Minimal client for the stock MB_SpeechService. Only the three public speech calls are needed. */
internal class BinderOemSpeechSuppressor(
    private val context: Context,
    private val onLog: (String) -> Unit,
) {
    private companion object {
        const val TAG = "OemSpeech"
        const val SERVER = "com.mengbo.mbspeechaidl.MBSpeechServerInterface"
        const val LISTENER = "com.mengbo.mbspeechaidl.IDialogListener"
        const val IS_AWAKE = 8
        const val STOP_DIALOG = 10
        const val REGISTER_LISTENER = 11
        const val DIALOG_START = 1
        const val DIALOG_END = 2
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val state = OemSpeechSuppressor()
    private var bound = false
    private var service: IBinder? = null
    private var listener: DialogListener? = null
    private val retry = Runnable {
        if (state.isSuppressing(SystemClock.uptimeMillis()) && isOemSpeechAwake()) {
            stopDialogSafely(state.activeDialogId.orEmpty())
        }
    }

    private inner class DialogListener : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            when (code) {
                IBinder.INTERFACE_TRANSACTION -> {
                    reply?.writeString(LISTENER)
                    return true
                }
                DIALOG_START, DIALOG_END -> data.enforceInterface(LISTENER)
                else -> return super.onTransact(code, data, reply, flags)
            }
            val id = data.readString().orEmpty()
            if (code == DIALOG_START) {
                data.readInt() // startType
                data.readInt() // doa
                data.readString() // extraInfo
            }
            synchronized(state) {
                if (listener === this) {
                    if (code == DIALOG_END) {
                        state.onDialogEnd(id)
                    } else if (state.onDialogStart(id, SystemClock.uptimeMillis())) {
                        // Never call back into the speech server from its Binder callback.
                        mainHandler.post {
                            if (listener === this && state.activeDialogId == id &&
                                state.isSuppressing(SystemClock.uptimeMillis())) stopDialogSafely(id)
                        }
                    }
                }
            }
            reply?.writeNoException()
            return true
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (!bound) return
            service = binder
            val callback = DialogListener()
            synchronized(state) { listener = callback }
            transact(REGISTER_LISTENER) { it.writeStrongBinder(callback) }
        }

        override fun onServiceDisconnected(name: ComponentName) = clearService()
    }

    fun bind() {
        if (bound) return
        val intent = Intent().setComponent(ComponentName(
            "com.mengbo.mbspeechserver", "com.mengbo.mbspeechserver.service.MBSpeechService",
        ))
        bound = try {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (_: SecurityException) {
            false // Optional on other firmware and phones.
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun isConnected() = service?.isBinderAlive == true

    fun isOemSpeechAwake() = transact(IS_AWAKE)

    fun suppressBriefly(windowMs: Long = SUPPRESSION_MS): Boolean {
        // Keep remote calls outside the state monitor: the service may synchronously notify us.
        val awake = state.activeDialogId == null && isOemSpeechAwake()
        val target = state.armSuppression(SystemClock.uptimeMillis(), windowMs, awake)
        mainHandler.removeCallbacks(retry)
        mainHandler.postDelayed(retry, 250L)
        return target != null && stopDialogSafely(target)
    }

    private fun stopDialogSafely(id: String): Boolean {
        if (!transact(STOP_DIALOG) { it.writeString(id) }) return false
        onLog("已通过原厂语音服务关闭原车语音弹窗 ($id)")
        return true
    }

    private fun transact(code: Int, write: (Parcel) -> Unit = {}): Boolean {
        val remote = service?.takeIf { it.isBinderAlive } ?: return false
        val request = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            request.writeInterfaceToken(SERVER)
            write(request)
            if (!remote.transact(code, request, reply, 0)) return false
            reply.readException()
            code != IS_AWAKE || reply.readInt() != 0
        } catch (e: RemoteException) {
            Log.w(TAG, "Speech service unavailable ($code)", e)
            false
        } catch (e: RuntimeException) {
            Log.w(TAG, "Incompatible speech service ($code)", e)
            false
        } finally {
            reply.recycle()
            request.recycle()
        }
    }

    private fun clearService() {
        service = null
        synchronized(state) {
            listener = null
            state.onDialogEnd("")
        }
    }

    fun close() {
        clearService()
        mainHandler.removeCallbacksAndMessages(null)
        if (bound) {
            bound = false
            context.unbindService(connection)
        }
    }
}
