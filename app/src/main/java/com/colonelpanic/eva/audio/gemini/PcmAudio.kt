package com.colonelpanic.eva.audio.gemini

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.SystemClock
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Microphone audio as 16-bit little-endian mono PCM at [CAPTURE_RATE], the rate Gemini Live expects. */
internal interface PcmCapture {
    /** [onChunk] runs on the capture thread; [onError] reports a microphone that could not start. */
    fun start(
        onChunk: (ByteArray) -> Unit,
        onError: (String) -> Unit,
    )

    fun stop()
}

/** Plays Gemini's 24 kHz PCM and reports when audible speech starts and finishes draining. */
internal interface PcmPlayer {
    fun start(onSpeaking: (Boolean) -> Unit)

    fun write(pcm: ByteArray)

    /** Drops queued audio at once, for a barge-in. */
    fun flush()

    fun setMuted(muted: Boolean)

    fun close()
}

internal const val CAPTURE_RATE = 16_000
internal const val PLAYBACK_RATE = 24_000

/** 40 ms per message keeps the socket at 25 messages a second without adding noticeable delay. */
private const val CAPTURE_CHUNK_BYTES = CAPTURE_RATE / 25 * 2

/**
 * The voice-communication source is the one Android pairs with the platform echo canceller, so
 * Gemini does not hear its own voice from the speaker and interrupt itself.
 */
internal class AndroidPcmCapture : PcmCapture {
    @Volatile
    private var running = false
    private var worker: Thread? = null

    @SuppressLint("MissingPermission")
    override fun start(
        onChunk: (ByteArray) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (running) return
        running = true
        worker =
            thread(name = "eva-gemini-capture", isDaemon = true) {
                val minimum = AudioRecord.getMinBufferSize(CAPTURE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val record =
                    runCatching {
                        AudioRecord(
                            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                            CAPTURE_RATE,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            maxOf(minimum, CAPTURE_CHUNK_BYTES * 4),
                        )
                    }.getOrNull()
                if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                    record?.release()
                    running = false
                    onError("The microphone could not be opened for voice.")
                    return@thread
                }
                val effects =
                    listOfNotNull(
                        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId) else null,
                        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(record.audioSessionId) else null,
                        if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(record.audioSessionId) else null,
                    )
                effects.forEach { runCatching { it.enabled = true } }
                try {
                    record.startRecording()
                    val buffer = ByteArray(CAPTURE_CHUNK_BYTES)
                    while (running) {
                        var filled = 0
                        while (running && filled < buffer.size) {
                            val read = record.read(buffer, filled, buffer.size - filled)
                            if (read < 0) {
                                running = false
                                onError("The microphone stopped delivering audio ($read).")
                                break
                            }
                            filled += read
                        }
                        if (filled == buffer.size) onChunk(buffer.copyOf())
                    }
                } finally {
                    runCatching { record.stop() }
                    effects.forEach { runCatching { it.release() } }
                    record.release()
                }
            }
    }

    override fun stop() {
        running = false
        worker = null
    }
}

internal class AndroidPcmPlayer : PcmPlayer {
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val lock = Any()
    private var track: AudioTrack? = null

    @Volatile
    private var running = false

    @Volatile
    private var speaking = false

    /** When the audio written so far will have finished playing, by the elapsed-realtime clock. */
    @Volatile
    private var drainsAt = 0L
    private var onSpeaking: (Boolean) -> Unit = {}

    override fun start(onSpeaking: (Boolean) -> Unit) {
        if (running) return
        this.onSpeaking = onSpeaking
        val minimum = AudioTrack.getMinBufferSize(PLAYBACK_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val built =
            AudioTrack
                .Builder()
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                ).setAudioFormat(
                    AudioFormat
                        .Builder()
                        .setSampleRate(PLAYBACK_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                ).setBufferSizeInBytes(maxOf(minimum, PLAYBACK_RATE / 5 * 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        built.play()
        track = built
        running = true
        thread(name = "eva-gemini-playback", isDaemon = true) { drain() }
    }

    private fun drain() {
        while (running) {
            val chunk = queue.poll(SPEAKING_POLL_MILLIS, TimeUnit.MILLISECONDS)
            if (chunk == null) {
                if (speaking && SystemClock.elapsedRealtime() >= drainsAt + DRAIN_MARGIN_MILLIS) report(false)
                continue
            }
            if (!speaking) report(true)
            val now = SystemClock.elapsedRealtime()
            drainsAt = maxOf(drainsAt, now) + chunk.size * 1_000L / (PLAYBACK_RATE * 2)
            // Written in slices so a barge-in flush takes effect within a slice rather than a whole chunk.
            var offset = 0
            while (running && offset < chunk.size) {
                val slice = minOf(SLICE_BYTES, chunk.size - offset)
                val written = synchronized(lock) { track?.write(chunk, offset, slice) ?: -1 }
                if (written <= 0) break
                offset += written
            }
        }
    }

    private fun report(value: Boolean) {
        if (speaking == value) return
        speaking = value
        onSpeaking(value)
    }

    override fun write(pcm: ByteArray) {
        if (running && pcm.isNotEmpty()) queue.offer(pcm)
    }

    override fun flush() {
        queue.clear()
        synchronized(lock) {
            track?.let {
                runCatching {
                    it.pause()
                    it.flush()
                    it.play()
                }
            }
        }
        drainsAt = 0L
    }

    override fun setMuted(muted: Boolean) {
        synchronized(lock) { track?.setVolume(if (muted) 0f else 1f) }
    }

    override fun close() {
        running = false
        queue.clear()
        synchronized(lock) {
            track?.let {
                runCatching { it.stop() }
                it.release()
            }
            track = null
        }
        if (speaking) report(false)
    }

    private companion object {
        const val SPEAKING_POLL_MILLIS = 50L
        const val DRAIN_MARGIN_MILLIS = 150L
        const val SLICE_BYTES = PLAYBACK_RATE / 50 * 2
    }
}
