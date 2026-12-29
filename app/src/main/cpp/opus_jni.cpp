#include <jni.h>
#include <android/log.h>
#include <opus.h>
#include <vector>

#define LOG_TAG "IcarOpusJni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_icar03_localvoice_xiaozhi_OpusNative_nativeCreateEncoder(
    JNIEnv * /* env */,
    jobject /* thiz */,
    jint sampleRate,
    jint channels,
    jint bitrate
) {
    int err = 0;
    OpusEncoder * enc = opus_encoder_create(sampleRate, channels, OPUS_APPLICATION_VOIP, &err);
    if (err != OPUS_OK || !enc) {
        LOGE("opus_encoder_create failed: err=%d sr=%d ch=%d", err, sampleRate, channels);
        return 0;
    }
    if (bitrate > 0) {
        opus_encoder_ctl(enc, OPUS_SET_BITRATE(bitrate));
    }
    opus_encoder_ctl(enc, OPUS_SET_COMPLEXITY(5));
    opus_encoder_ctl(enc, OPUS_SET_SIGNAL(OPUS_SIGNAL_VOICE));
    return reinterpret_cast<jlong>(enc);
}

JNIEXPORT jbyteArray JNICALL
Java_com_icar03_localvoice_xiaozhi_OpusNative_nativeEncode(
    JNIEnv * env,
    jobject /* thiz */,
    jlong handle,
    jshortArray jPcm,
    jint frameSamples
) {
    auto * enc = reinterpret_cast<OpusEncoder *>(handle);
    if (!enc || !jPcm || frameSamples <= 0) return nullptr;

    jshort * pcm = env->GetShortArrayElements(jPcm, nullptr);
    if (!pcm) return nullptr;

    unsigned char outBuf[4096];
    int nBytes = opus_encode(enc, pcm, frameSamples, outBuf, sizeof(outBuf));
    env->ReleaseShortArrayElements(jPcm, pcm, JNI_ABORT);

    if (nBytes <= 0) {
        LOGE("opus_encode failed: %d", nBytes);
        return nullptr;
    }

    jbyteArray res = env->NewByteArray(nBytes);
    if (res) {
        env->SetByteArrayRegion(res, 0, nBytes, reinterpret_cast<const jbyte *>(outBuf));
    }
    return res;
}

JNIEXPORT void JNICALL
Java_com_icar03_localvoice_xiaozhi_OpusNative_nativeDestroyEncoder(
    JNIEnv * /* env */,
    jobject /* thiz */,
    jlong handle
) {
    auto * enc = reinterpret_cast<OpusEncoder *>(handle);
    if (enc) {
        opus_encoder_destroy(enc);
    }
}

JNIEXPORT jlong JNICALL
Java_com_icar03_localvoice_xiaozhi_OpusNative_nativeCreateDecoder(
    JNIEnv * /* env */,
    jobject /* thiz */,
    jint sampleRate,
    jint channels
) {
    int err = 0;
    OpusDecoder * dec = opus_decoder_create(sampleRate, channels, &err);
    if (err != OPUS_OK || !dec) {
        LOGE("opus_decoder_create failed: err=%d sr=%d ch=%d", err, sampleRate, channels);
        return 0;
    }
    return reinterpret_cast<jlong>(dec);
}

JNIEXPORT jshortArray JNICALL
Java_com_icar03_localvoice_xiaozhi_OpusNative_nativeDecode(
    JNIEnv * env,
    jobject /* thiz */,
    jlong handle,
    jbyteArray jOpus,
    jint maxFrameSamples
) {
    auto * dec = reinterpret_cast<OpusDecoder *>(handle);
    if (!dec || !jOpus || maxFrameSamples <= 0) return nullptr;

    jsize len = env->GetArrayLength(jOpus);
    jbyte * bytes = env->GetByteArrayElements(jOpus, nullptr);
    if (!bytes) return nullptr;

    std::vector<opus_int16> pcmBuf(static_cast<size_t>(maxFrameSamples));
    int decoded = opus_decode(dec, reinterpret_cast<const unsigned char *>(bytes), len, pcmBuf.data(), maxFrameSamples, 0);
    env->ReleaseByteArrayElements(jOpus, bytes, JNI_ABORT);

    if (decoded <= 0) {
        LOGE("opus_decode failed: %d", decoded);
        return nullptr;
    }

    jshortArray res = env->NewShortArray(decoded);
    if (res) {
        env->SetShortArrayRegion(res, 0, decoded, pcmBuf.data());
    }
    return res;
}

JNIEXPORT void JNICALL
Java_com_icar03_localvoice_xiaozhi_OpusNative_nativeDestroyDecoder(
    JNIEnv * /* env */,
    jobject /* thiz */,
    jlong handle
) {
    auto * dec = reinterpret_cast<OpusDecoder *>(handle);
    if (dec) {
        opus_decoder_destroy(dec);
    }
}

}  // extern "C"
