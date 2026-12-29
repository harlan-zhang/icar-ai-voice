package com.icar03.localvoice.xiaozhi

object OpusNative {
    @Volatile
    var isLoaded: Boolean = false
        private set

    @Volatile
    var loadError: String = ""
        private set

    init {
        try {
            System.loadLibrary("icar_opus")
            isLoaded = true
        } catch (t: Throwable) {
            isLoaded = false
            loadError = t.message ?: t.javaClass.simpleName
        }
    }

    external fun nativeCreateEncoder(sampleRate: Int, channels: Int, bitrate: Int): Long
    external fun nativeEncode(handle: Long, pcm: ShortArray, frameSamples: Int): ByteArray?
    external fun nativeDestroyEncoder(handle: Long)

    external fun nativeCreateDecoder(sampleRate: Int, channels: Int): Long
    external fun nativeDecode(handle: Long, opusBytes: ByteArray, maxFrameSamples: Int): ShortArray?
    external fun nativeDestroyDecoder(handle: Long)
}
