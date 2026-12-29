package com.icar03.localvoice.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import com.chery.canmanager.interfaces.ICanFuncLister
import com.chery.canmanager.interfaces.IVirturalCarProperty

enum class HwKeyState { PRESS, RELEASE, SHORT_PRESS, LONG_PRESS }

data class HwKeyEdge(val keyCode: Int, val state: HwKeyState)

/** Chery reports [code, state], while AAOS reports [action, code]. */
internal fun parseHwKeyInput(values: List<Any?>): HwKeyEdge? {
    fun intAt(index: Int): Int? {
        val number = values.getOrNull(index) as? Number ?: return null
        return number.toInt().takeIf { it.toDouble() == number.toDouble() }
    }
    val first = intAt(0) ?: return null
    val second = intAt(1) ?: return null
    if (first in 0..1 && second > 1) {
        return HwKeyEdge(second, if (first == 0) HwKeyState.PRESS else HwKeyState.RELEASE)
    }
    if (first <= 1) return null
    return HwKeyEdge(first, when (second) {
        1 -> HwKeyState.PRESS
        0 -> HwKeyState.RELEASE
        2 -> HwKeyState.SHORT_PRESS
        3 -> HwKeyState.LONG_PRESS
        else -> return null
    })
}

interface VirtualCarTransport {
    fun isConnected(): Boolean
    fun getInt(signalId: Int, area: Int): Int
    fun getFloat(signalId: Int, area: Int): Float
    fun sendInt(signalId: Int, area: Int, value: Int)
    fun sendFloat(signalId: Int, area: Int, value: Float)
    fun close() {}
}

/**
 * AIDL client to iCAR 03 com.chery.virtualcarservice/.virtualcar.VirtualCarService.
 * Supports both direct control read/write AND subscribing to HW_KEY_INPUT (#551)
 * for steering wheel voice key events.
 */
class BinderVirtualCarTransport(
    private val context: Context,
    private val onConnectionChanged: () -> Unit,
    private val onHwKeyEvent: (HwKeyEdge) -> Unit = {},
) : VirtualCarTransport {

    companion object {
        private const val TAG = "VirtualCarBinder"
        private const val SERVICE_PKG = "com.chery.virtualcarservice"
        private const val SERVICE_CLS = "com.chery.virtualcarservice.virtualcar.VirtualCarService"
        const val SIG_HW_KEY_INPUT = 551
    }

    @Volatile
    private var service: IVirturalCarProperty? = null

    @Volatile
    private var bound = false

    private fun dispatchKey(edge: HwKeyEdge) {
        Log.i(TAG, "source=CAN#551 keyCode=${edge.keyCode} state=${edge.state}")
        onHwKeyEvent(edge)
    }

    private val hwKeyListener = object : ICanFuncLister.Stub() {
        override fun onFuncChange(signalId: Int, area: Int, value: String?) {}

        override fun onFuncChangeArray(signalId: Int, area: Int, value: MutableList<Any?>?) {
            if (signalId != SIG_HW_KEY_INPUT || value == null) return
            parseHwKeyInput(value)?.let(::dispatchKey)
        }

        override fun onFuncChangeIds(signalIds: MutableList<Any?>?, area: Int, values: MutableList<Any?>?) {}
        override fun onFuncChangeInt(signalId: Int, area: Int, value: Int) {
            if (signalId == SIG_HW_KEY_INPUT && value > 0) {
                dispatchKey(HwKeyEdge(value, HwKeyState.SHORT_PRESS))
            }
        }
        override fun onFuncChangeBoolean(signalId: Int, area: Int, value: Boolean) {}
        override fun onFuncChangeFloat(signalId: Int, area: Int, value: Float) {}
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val prop = IVirturalCarProperty.Stub.asInterface(binder)
            service = prop
            onConnectionChanged()
            Log.i(TAG, "Bound to VirtualCarService")
            runCatching {
                prop.register(SIG_HW_KEY_INPUT, hwKeyListener)
                Log.i(TAG, "Subscribed to HW_KEY_INPUT (#$SIG_HW_KEY_INPUT)")
            }.onFailure {
                Log.w(TAG, "HW_KEY_INPUT register skipped: ${it.message}")
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            onConnectionChanged()
            Log.w(TAG, "VirtualCarService disconnected")
        }
    }

    fun bind() {
        if (bound && service?.asBinder()?.isBinderAlive == true) return
        val intent = Intent().setComponent(ComponentName(SERVICE_PKG, SERVICE_CLS))
        bound = runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }
            .onFailure { Log.i(TAG, "VirtualCarService unavailable on this device: ${it.message}") }
            .getOrDefault(false)
    }

    override fun isConnected(): Boolean = service?.asBinder()?.isBinderAlive == true

    override fun getInt(signalId: Int, area: Int): Int {
        val prop = service ?: throw IllegalStateException("VirtualCarService 未连接")
        return prop.getData(signalId, area)
    }

    override fun getFloat(signalId: Int, area: Int): Float {
        val prop = service ?: throw IllegalStateException("VirtualCarService 未连接")
        return prop.getDataFloat(signalId, area)
    }

    override fun sendInt(signalId: Int, area: Int, value: Int) {
        val prop = service ?: throw IllegalStateException("VirtualCarService 未连接")
        prop.sendData(signalId, area, value)
    }

    override fun sendFloat(signalId: Int, area: Int, value: Float) {
        val prop = service ?: throw IllegalStateException("VirtualCarService 未连接")
        prop.sendDataFloat(signalId, area, value)
    }

    override fun close() {
        runCatching { service?.unRegister(SIG_HW_KEY_INPUT, hwKeyListener) }
        if (bound) {
            runCatching { context.unbindService(connection) }
            bound = false
        }
        service = null
    }
}
