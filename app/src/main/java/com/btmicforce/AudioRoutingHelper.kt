package com.btmicforce

import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.util.Log

/**
 * كل التعامل مع AudioManager في مكان واحد: قراءة الأجهزة، وتوجيه المسار، ومراقبة التغييرات.
 *
 * تنبيه: قد يحجز setCommunicationDevice الخيط المستدعي مدة تصل إلى ثوانٍ أثناء فتح قناة SCO،
 * لذلك تُستدعى دوال التوجيه (apply / hold / release) من خيط الخدمة لا من خيط الواجهة.
 */
class AudioRoutingHelper(context: Context) {

    private val bluetooth =
        context.applicationContext.getSystemService(BluetoothManager::class.java)?.adapter
    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)
    private var silentTrack: AudioTrack? = null

    private var deviceCallback: AudioDeviceCallback? = null
    private var communicationListener: AudioManager.OnCommunicationDeviceChangedListener? = null
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null

    // ---------------------------------------------------------------- قراءة الحالة

    /** سماعات البلوتوث التي يقبلها النظام جهازَ اتصال. تُقدَّم BLE لأن جودتها أعلى من SCO. */
    fun bluetoothDevices(): List<AudioRoute> =
        audio.availableCommunicationDevices
            .map { it.toRoute() }
            .filter { it.profile.isBluetooth }
            .distinctBy { it.key }
            .map { it.copy(isHeadset = isHeadset(it)) }
            .sortedBy { if (it.profile == Profile.BLE) 0 else 1 }

    /**
     * يعتمد على الفئة التي يعلنها الجهاز. نشترط الفئة الصوتية بدل استبعاد فئة الساعات،
     * لأن بعض الساعات (مثل Kieslect) تعرّف نفسها جهازاً غير مصنّف.
     */
    private fun isHeadset(route: AudioRoute): Boolean = try {
        val major = bluetooth?.bondedDevices.orEmpty()
            .firstOrNull { route.key.endsWith("|${it.address}") || it.name == route.productName }
            ?.bluetoothClass?.majorDeviceClass
        major == null || major == BluetoothClass.Device.Major.AUDIO_VIDEO
    } catch (e: SecurityException) {
        true // لم يُمنح إذن الأجهزة المجاورة بعد
    }

    fun currentRoute(): AudioRoute? = audio.communicationDevice?.toRoute()

    /** التسجيلات الجارية من الميكروفون في كل التطبيقات، دون مستمع «Hey Google» الدائم ونحوه. */
    fun micRecordings(): List<AudioRecordingConfiguration> =
        audio.activeRecordingConfigurations.filter { it.clientAudioSource in MIC_SOURCES }

    /** ينشر الحالة الحالية إلى الواجهة. */
    fun publish() {
        AppState.devices.value = bluetoothDevices()
        AppState.current.value = currentRoute()
    }

    // ---------------------------------------------------------------- التوجيه

    /**
     * يطلب من النظام جعل [target] جهاز الاتصال.
     * القيمة true تعني قبول الطلب فقط؛ أما نجاحه فيُعرف من [currentRoute] لأن SCO يتصل لاحقاً.
     * @param reset يلغي الطلب السابق أولاً، ويفيد عندما لا تستجيب قناة SCO.
     */
    fun apply(target: AudioRoute, reset: Boolean = false): Boolean = try {
        hold()
        if (reset) audio.clearCommunicationDevice()
        val device = audio.availableCommunicationDevices.firstOrNull { it.toRoute().key == target.key }
        device != null && audio.setCommunicationDevice(device)
    } catch (e: RuntimeException) {
        // قد تختفي السماعة بين قراءة القائمة وإرسال الطلب
        Log.w(TAG, "setCommunicationDevice failed", e)
        false
    }

    /**
     * يُبقي طلبنا سارياً: قد يتجاهل أندرويد طلب تطبيق لا يشغّل صوتاً ولا يسجّله،
     * لذلك نشغّل مقطع اتصال صامتاً مكرراً.
     *
     * لا تغيّر audio.mode هنا: إن لم يكن MODE_NORMAL ظنّ واتساب وغيره أن هناك مكالمة جارية،
     * ورفض تسجيل الرسائل الصوتية ("Can't record voice messages during a phone call").
     */
    fun hold() {
        if (silentTrack?.playState != AudioTrack.PLAYSTATE_PLAYING) {
            silentTrack?.release()
            silentTrack = createSilentTrack()
        }
    }

    /** يعيد كل شيء إلى سلوك النظام الافتراضي. */
    fun release() {
        silentTrack?.release()
        silentTrack = null
        audio.clearCommunicationDevice()
    }

    private fun createSilentTrack(): AudioTrack? = try {
        val frames = SILENCE_RATE // ثانية واحدة من الأصفار
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SILENCE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(frames * 2)
            .build()
            .apply {
                write(ShortArray(frames), 0, frames)
                setLoopPoints(0, frames, -1)
                play()
            }
    } catch (e: RuntimeException) {
        Log.w(TAG, "silent track failed", e)
        null
    }

    // ---------------------------------------------------------------- المراقبة

    /**
     * يستدعي [onChange] على خيط [handler] عند اتصال جهاز أو انفصاله أو تغيّر جهاز الاتصال.
     * ومع [watchRecordings] يستدعيه أيضاً عند بدء أي تسجيل في الجهاز أو انتهائه.
     */
    fun startObserving(
        handler: Handler,
        watchRecordings: Boolean = false,
        onChange: () -> Unit,
    ) {
        stopObserving()
        deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = onChange()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = onChange()
        }.also { audio.registerAudioDeviceCallback(it, handler) }

        communicationListener = AudioManager.OnCommunicationDeviceChangedListener { onChange() }
            .also { audio.addOnCommunicationDeviceChangedListener({ r -> handler.post(r) }, it) }

        if (watchRecordings) {
            recordingCallback = object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) =
                    onChange()
            }.also { audio.registerAudioRecordingCallback(it, handler) }
        }
    }

    fun stopObserving() {
        deviceCallback?.let(audio::unregisterAudioDeviceCallback)
        communicationListener?.let(audio::removeOnCommunicationDeviceChangedListener)
        recordingCallback?.let(audio::unregisterAudioRecordingCallback)
        deviceCallback = null
        communicationListener = null
        recordingCallback = null
    }

    companion object {
        private const val TAG = "AudioRoutingHelper"
        private const val SILENCE_RATE = 16_000
        private val MIC_SOURCES = setOf(
            MediaRecorder.AudioSource.DEFAULT,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.CAMCORDER,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.UNPROCESSED,
            MediaRecorder.AudioSource.VOICE_PERFORMANCE,
        )
    }
}

/** يحوّل جهاز النظام إلى نموذج العرض. */
fun AudioDeviceInfo.toRoute(): AudioRoute {
    val profile = when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> Profile.SCO
        AudioDeviceInfo.TYPE_BLE_HEADSET -> Profile.BLE
        AudioDeviceInfo.TYPE_BUILTIN_MIC,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> Profile.BUILT_IN
        else -> Profile.OTHER
    }
    val nameRes = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> R.string.device_phone_mic
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> R.string.device_earpiece
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> R.string.device_speaker
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> R.string.device_wired
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE -> R.string.device_usb
        else -> if (profile.isBluetooth) R.string.device_bluetooth else R.string.device_unknown
    }
    val product =
        if (profile.isBluetooth) productName?.toString()?.takeIf { it.isNotBlank() } else null
    return AudioRoute("$type|${address.ifBlank { product.orEmpty() }}", product, nameRes, profile)
}
