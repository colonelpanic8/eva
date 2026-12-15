package com.colonelpanic.eva.audio.webrtc

import android.content.Context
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
