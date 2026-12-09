package com.colonelpanic.eva.audio.gemini

import android.content.Context
import android.media.AudioManager
import com.colonelpanic.eva.audio.AndroidAudioRoute
import com.colonelpanic.eva.audio.MicrophonePermission
import com.colonelpanic.eva.audio.PeerLinkFactory
import com.colonelpanic.eva.audio.RealtimeMediaConfig
import com.colonelpanic.eva.audio.RealtimeMediaController
import com.colonelpanic.eva.audio.RealtimeMediaSession
import com.colonelpanic.eva.audio.ToneVoiceCues
import com.colonelpanic.eva.providers.gemini.GeminiAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Media sessions for Gemini Live: the same controller as WebRTC voice, over a WebSocket link. */
class GeminiLiveMediaFactory(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val appContext = context.applicationContext
    private val cues = ToneVoiceCues()
    private val client =
        OkHttpClient
            .Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

    fun create(
        config: RealtimeMediaConfig,
        access: GeminiAccess,
    ): RealtimeMediaSession {
        val audioManager = checkNotNull(appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)
        return RealtimeMediaController(
            config = config,
            peerFactory = PeerLinkFactory { GeminiLivePeerLink(client, access::liveRequest, AndroidPcmCapture(), AndroidPcmPlayer()) },
            route = AndroidAudioRoute(audioManager),
            microphoneGranted = { MicrophonePermission.isGranted(appContext) },
            parentScope = scope,
            cues = cues,
        )
    }
}
