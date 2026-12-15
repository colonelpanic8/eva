package com.colonelpanic.eva.audio.webrtc

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import com.colonelpanic.eva.audio.AndroidAudioRoute
import com.colonelpanic.eva.audio.MicrophonePermission
import com.colonelpanic.eva.audio.PeerLinkFactory
import com.colonelpanic.eva.audio.RealtimeMediaConfig
import com.colonelpanic.eva.audio.RealtimeMediaController
import com.colonelpanic.eva.audio.RealtimeMediaSession
import com.colonelpanic.eva.audio.ToneVoiceCues
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.webrtc.PeerConnectionFactory
import org.webrtc.ScreenEncoderFactory
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.locks.LockSupport

/**
 * Creates native realtime media sessions. Hold one instance per process: WebRTC global
 * initialization and the audio device module are created lazily on first use.
 */
class WebRtcMediaSessionFactory(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /** Rewrites what a listening screen session captured, so a test can speak without a microphone. */
    private val screenSpeech: JavaAudioDeviceModule.AudioBufferCallback? = null,
) {
    private val appContext = context.applicationContext
    private val cues = ToneVoiceCues()

    private val initialized by lazy {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions
                .builder(appContext)
                .createInitializationOptions(),
        )
    }

    internal val screenFactory: PeerConnectionFactory by lazy {
        initialized
        // Drive the Opus clock with zeroes. Disabling a track alone still opens Android's AudioRecord.
        // Without the blocking AudioRecord.read, WebRTC needs a clock for its 10 ms buffers.
        var nextBuffer = 0L
        val silence =
            JavaAudioDeviceModule
                .builder(appContext)
                .setSampleRate(48_000)
                .setAudioBufferCallback { _, _, _, _, _, _ ->
                    val now = System.nanoTime()
                    nextBuffer = maxOf(now, nextBuffer + 10_000_000L)
                    LockSupport.parkNanos(nextBuffer - now)
                    nextBuffer
                }.createAudioDeviceModule()
        silence.setAudioRecordEnabled(false)
        silence.setMicrophoneMute(true)
        silence.setSpeakerMute(true)
        try {
            PeerConnectionFactory
                .builder()
                .setAudioDeviceModule(silence)
                .setVideoEncoderFactory(ScreenEncoderFactory())
                .createPeerConnectionFactory()
        } finally {
            silence.release()
        }
    }

    internal val screenLevel = MicrophoneLevel()

    /** Sends the microphone with the screen. Skydive returns no audio, so nothing is played. */
    internal val listeningScreenFactory: PeerConnectionFactory by lazy {
        initialized
        val microphone =
            JavaAudioDeviceModule
                .builder(appContext)
                .setInputSampleRate(48_000)
                .setAudioBufferCallback { buffer, format, channels, rate, bytes, timestamp ->
                    val time = screenSpeech?.onBuffer(buffer, format, channels, rate, bytes, timestamp) ?: timestamp
                    if (format == AudioFormat.ENCODING_PCM_16BIT) screenLevel.observePcm16(buffer, bytes)
                    time
                }.setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .setAudioRecordErrorCallback(
                    object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                        override fun onWebRtcAudioRecordInitError(message: String?) = microphoneFailed()

                        override fun onWebRtcAudioRecordStartError(
                            code: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                            message: String?,
                        ) = microphoneFailed()

                        override fun onWebRtcAudioRecordError(message: String?) = microphoneFailed()
                    },
                ).setAudioRecordStateCallback(
                    object : JavaAudioDeviceModule.AudioRecordStateCallback {
                        override fun onWebRtcAudioRecordStart() {
                            screenLevel.reset()
                            screenMicrophoneFailed = false
                        }

                        override fun onWebRtcAudioRecordStop() = screenLevel.reset()
                    },
                ).createAudioDeviceModule()
        microphone.setSpeakerMute(true)
        try {
            PeerConnectionFactory
                .builder()
                .setAudioDeviceModule(microphone)
                .setVideoEncoderFactory(ScreenEncoderFactory())
                .createPeerConnectionFactory()
        } finally {
            microphone.release()
        }
    }

    @Volatile internal var screenMicrophoneFailed = false
        private set

    private fun microphoneFailed() {
        screenMicrophoneFailed = true
    }

    private val peerConnectionFactory: PeerConnectionFactory by lazy {
        initialized
        val audioDeviceModule =
            JavaAudioDeviceModule
                .builder(appContext)
                .setUseHardwareAcousticEchoCanceler(true)
                .setUseHardwareNoiseSuppressor(true)
                .createAudioDeviceModule()
        try {
            PeerConnectionFactory
                .builder()
                .setAudioDeviceModule(audioDeviceModule)
                .createPeerConnectionFactory()
        } finally {
            audioDeviceModule.release()
        }
    }

    fun create(config: RealtimeMediaConfig): RealtimeMediaSession {
        val audioManager = checkNotNull(appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
        return RealtimeMediaController(
            config = config,
            peerFactory = PeerLinkFactory { WebRtcPeerLink(peerConnectionFactory) },
            route = AndroidAudioRoute(audioManager),
            microphoneGranted = { MicrophonePermission.isGranted(appContext) },
            parentScope = scope,
            cues = cues,
        )
    }
}
