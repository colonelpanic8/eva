package com.colonelpanic.eva.devicecontrol.skydive

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import androidx.core.graphics.createBitmap
import com.colonelpanic.eva.audio.webrtc.WebRtcMediaSessionFactory
import com.colonelpanic.eva.devicecontrol.portal.CaptureRejected
import com.colonelpanic.eva.devicecontrol.portal.PortalCommand
import com.colonelpanic.eva.devicecontrol.portal.PortalTransport
import com.colonelpanic.eva.devicecontrol.proto.Point
import com.colonelpanic.eva.diagnostics.EvaTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.webrtc.JavaI420Buffer
import org.webrtc.VideoFrame
import org.webrtc.YuvHelper
import java.nio.ByteBuffer

internal class ScreenRoute(
    val name: String,
    val transport: PortalTransport,
    val problem: suspend () -> String? = { null },
    val report: (String?) -> Unit = {},
    val capture: suspend () -> ScreenFrame = {
        val png = transport.screenshot()
        ScreenFrame.scaled(checkNotNull(BitmapFactory.decodeByteArray(png, 0, png.size)))
    },
)

internal class AndroidSkydiveSession(
    context: Context,
    private val factory: WebRtcMediaSessionFactory,
    private val signaler: SkydiveSignaler,
    private val routes: List<ScreenRoute>,
    private val backgroundSince: StateFlow<Long?> = MutableStateFlow(0L),
    /** Why the microphone cannot be sent right now, or null. */
    private val microphone: () -> String? = { "This session has no microphone." },
    private val unavailable: () -> String?,
) : SkydiveSession {
    private val keyguard = checkNotNull(context.getSystemService(KeyguardManager::class.java))
    private val power = checkNotNull(context.getSystemService(PowerManager::class.java))
    private val app = context.applicationContext
    private var overlay: SkydiveInkOverlay? = null

    @Volatile private var detail: ScreenDetail? = null
    private lateinit var route: ScreenRoute
    private lateinit var display: SkydiveDisplay
    private lateinit var peer: SkydivePeer
    private var announceListening = false
    private var serviceLabel: String? = null
    private val level = { factory.screenLevel.level }
    private var submittedFrames = 0

    @Volatile override var streamProblem: String? = null
        private set
    override val backend get() = route.name

    /** The audio module is chosen once per connection. */
    @Volatile private var silent: String? = null
    override val microphoneProblem
        get() = silent ?: microphone() ?: "The microphone could not start.".takeIf { factory.screenMicrophoneFailed }
    override val events get() = peer.events

    @Volatile private var cursor: Point? = null

    @Volatile private var frameFor: Long? = null
    override val visibleSinceMillis: Long? get() = backgroundSince.value?.takeIf { it == frameFor }
    override val overlayProblem: String?
        get() =
            when {
                backgroundSince.value == null -> "EVA is open"
                !skydiveInkAvailable(app) -> "allow EVA to display over other apps to see Skydive's drawings"
                else -> null
            }

    @Volatile private var inputGeneration = 0L

    @Volatile private var sentGeneration = -1L
    override val frameAfterInput get() = sentGeneration == inputGeneration

    private fun hideOverlay() {
        if (Build.VERSION.SDK_INT >= 26) overlay?.close()
        overlay = null
        detail = null
        serviceLabel = null
    }

    private fun checkScreen() {
        unavailable()?.let { throw SkydiveFailure(it) }
        if (keyguard.isKeyguardLocked || !power.isInteractive) throw SkydiveFailure("Unlock the phone before using Skydive.")
    }

    override suspend fun connect(goal: String): SkydiveDisplay =
        withContext(Dispatchers.Default) {
            checkScreen()
            val problems = mutableListOf<String>()
            backgroundSince.filterNotNull().first()
            for (candidate in routes) {
                val problem = candidate.problem()
                if (problem != null) {
                    problems += "${candidate.name}: $problem"
                    continue
                }
                try {
                    candidate.capture().use { display = it.display }
                    candidate.report(null)
                    route = candidate
                    break
                } catch (error: CancellationException) {
                    throw error
                } catch (error: CaptureRejected) {
                    if (error.secure) throw SkydiveFailure("The current app protects its screen from capture.")
                    problems += "${candidate.name} refused screen capture."
                } catch (_: Exception) {
                    candidate.report("Screen capture failed.")
                    problems += "${candidate.name} could not capture the screen."
                }
            }
            if (!::route.isInitialized) throw SkydiveFailure("Skydive could not read the screen. ${problems.joinToString(" ")}")
            silent = microphone()
            if (goal.isBlank()) silent?.let { throw SkydiveFailure("$it Type a request to start Skydive.") }
            peer = SkydivePeer(if (silent == null) factory.listeningScreenFactory else factory.screenFactory)
            peer.connect(signaler, goal, display)
            EvaTrace.info(
                "skydive.connected",
                "backend" to backend,
                "width" to display.width,
                "height" to display.height,
                "microphone" to (silent == null),
                "overlay" to skydiveInkAvailable(app),
            )
            announceListening = goal.isBlank()
            display
        }

    override suspend fun stream(): Unit =
        withContext(Dispatchers.Default) {
            val video = ScreenVideo(display, skydiveInkAvailable(app))
            // Mute immediately when EVA opens, even if a capture is still waiting on Portal.
            val pauses =
                launch(Dispatchers.Main.immediate) {
                    backgroundSince.collect { background ->
                        if (background == null) {
                            peer.listen(false)
                            frameFor = null
                            hideOverlay()
                        }
                    }
                }
            var missedFrame = false
            try {
                while (isActive) {
                    val background = backgroundSince.value ?: backgroundSince.filterNotNull().first()
                    val generation = inputGeneration
                    val started = SystemClock.elapsedRealtime()
                    checkScreen()
                    val frame =
                        try {
                            route.capture()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: CaptureRejected) {
                            if (error.secure) throw SkydiveFailure("This app protects its screen from capture.")
                            if (missedFrame) throw SkydiveFailure("Portal refused two consecutive screen captures.")
                            // A transition can cost one screenshot. Suspend input until a new image arrives.
                            missedFrame = true
                            frameFor = null
                            delay(400)
                            continue
                        } catch (_: Exception) {
                            route.report("Screen capture failed.")
                            throw SkydiveFailure("${route.name} stopped providing screen frames.")
                        }
                    missedFrame = false
                    frame.use {
                        currentCoroutineContext().ensureActive()
                        checkScreen()
                        if (it.display != display) throw SkydiveFailure("The display size changed. Start a new Skydive task.")
                        // WebRTC timestamps the submitted frame. A slow capture spanning a tap can still show the old screen.
                        if (backgroundSince.value == background && inputGeneration == generation) {
                            detail = video.send(it.bitmap, cursor, peer)
                            submittedFrames++
                            sentGeneration = generation
                            updateStream(background, started)
                        }
                    }
                    // AccessibilityService screenshots are rate limited. The shell helper can run at video cadence.
                    val period = if (backend == "portal") 400L else 100L
                    delay(period - (SystemClock.elapsedRealtime() - started))
                }
            } finally {
                pauses.cancel()
                video.close()
            }
        }

    override fun send(event: String) = peer.send(event)

    private var sampleAt = 0L
    private var warnAfter = 0L
    private var microphoneIssue: String? = null

    private suspend fun updateStream(
        background: Long,
        now: Long,
    ) {
        val resuming = frameFor != background
        val previousIssue = microphoneIssue
        if (resuming || now >= sampleAt) {
            sampleAt = now + 2_000
            peer.sampleMedia()
            microphoneIssue = microphoneProblem
        }
        val problem = microphoneIssue
        val changed = resuming || previousIssue != problem
        // The connection starts muted. The first WebRTC sample can predate speech.
        if (changed) warnAfter = now + 5_000
        val stats = peer.mediaStats?.takeIf { now >= warnAfter }
        val warning = stats?.problem(problem == null, factory.screenLevel.hasSignal)
        if (!changed && streamProblem == warning) return
        withContext(Dispatchers.Main.immediate) {
            if (backgroundSince.value != background) return@withContext
            frameFor = background
            streamProblem = warning
            peer.listen(problem == null)
            val shown = updateIndicator(listening = problem == null)
            if (announceListening && (!shown || problem != null)) {
                val cue = problem ?: "Skydive is listening. Read replies in EVA or its notification."
                Toast.makeText(app, cue, Toast.LENGTH_LONG).show()
            }
            announceListening = false
        }
    }

    private fun updateIndicator(listening: Boolean = microphoneProblem == null): Boolean {
        if (Build.VERSION.SDK_INT < 26 || overlayProblem != null) return false
        val layer = overlay ?: SkydiveInkOverlay(app, display) { detail }.also { overlay = it }
        return layer.status(serviceLabel ?: streamProblem, level.takeIf { listening })
    }

    override suspend fun showLabel(text: String?) {
        withContext(Dispatchers.Main.immediate) {
            if (overlayProblem != null) return@withContext
            checkScreen()
            serviceLabel = text
            updateIndicator()
        }
    }

    override suspend fun showStopReason(reason: String) {
        withContext(Dispatchers.Main.immediate) {
            if (backgroundSince.value != null) Toast.makeText(app, reason, Toast.LENGTH_LONG).show()
        }
    }

    override suspend fun draw(ink: SkydiveInk): String? =
        withContext(Dispatchers.Main.immediate) {
            if (ink == SkydiveInk.Clear) {
                if (Build.VERSION.SDK_INT >= 26) overlay?.apply(ink)
                return@withContext null
            }
            overlayProblem?.let { return@withContext it }
            if (Build.VERSION.SDK_INT < 26) return@withContext "Skydive drawings require Android 8 or later"
            checkScreen()
            val layer = overlay ?: SkydiveInkOverlay(app, display) { detail }.also { overlay = it }
            if (layer.apply(ink)) null else "Android refused the drawing overlay"
        }

    override fun moveCursor(
        x: Int,
        y: Int,
    ) {
        cursor = Point(x, y)
    }

    override suspend fun perform(command: PortalCommand) {
        checkScreen()
        if (!peer.connected) throw SkydiveDisconnected()
        route.transport.command(command)
        inputGeneration++
    }

    override suspend fun close() {
        withContext(Dispatchers.Main.immediate) { hideOverlay() }
        withContext(Dispatchers.Default) {
            if (::peer.isInitialized) {
                val stats = peer.mediaStats
                EvaTrace.info(
                    "skydive.media",
                    "framesSubmitted" to submittedFrames,
                    "framesSent" to stats?.sentFrames,
                    "audioPackets" to stats?.sentAudioPackets,
                    "audioSignal" to stats?.hasAudioSignal,
                    "microphoneFailed" to factory.screenMicrophoneFailed,
                )
                peer.close()
            }
        }
    }
}

/** Native libyuv converts RGBA directly from the reusable canvas. No frame is saved to disk. */
private class ScreenVideo(
    private val display: SkydiveDisplay,
    private val placeText: Boolean,
) {
    private val image = createBitmap(display.width, display.height)
    private val canvas = Canvas(image)
    private val rgba = ByteBuffer.allocateDirect(image.byteCount)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun send(
        bitmap: Bitmap,
        pointer: Point?,
        peer: SkydivePeer,
    ): ScreenDetail? {
        canvas.drawBitmap(bitmap, null, android.graphics.Rect(0, 0, image.width, image.height), null)
        pointer?.let {
            paint.color = Color.BLACK
            paint.strokeWidth = 4f
            canvas.drawCircle(it.x.toFloat(), it.y.toFloat(), 7f, paint)
            paint.color = Color.WHITE
            paint.strokeWidth = 2f
            canvas.drawCircle(it.x.toFloat(), it.y.toFloat(), 7f, paint)
        }
        rgba.clear()
        image.copyPixelsToBuffer(rgba)
        rgba.rewind()
        val buffer = JavaI420Buffer.allocate(image.width, image.height)
        val frame = VideoFrame(buffer, 0, System.nanoTime())
        try {
            YuvHelper.ABGRToI420(
                rgba,
                image.rowBytes,
                buffer.dataY,
                buffer.strideY,
                buffer.dataU,
                buffer.strideU,
                buffer.dataV,
                buffer.strideV,
                image.width,
                image.height,
            )
            peer.frame(frame)
            return if (placeText) ScreenDetail(display, buffer.dataY, buffer.strideY) else null
        } finally {
            frame.release()
        }
    }

    fun close() = image.recycle()
}
