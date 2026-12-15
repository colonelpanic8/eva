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
    private lateinit var route: ScreenRoute
    private lateinit var display: SkydiveDisplay
    private lateinit var peer: SkydivePeer
    private var announceListening = false
    override val backend get() = route.name

    /** The audio module is chosen once per connection. */
    @Volatile private var silent: String? = null
    override val microphoneProblem
        get() = silent ?: microphone() ?: "The microphone could not start.".takeIf { factory.screenMicrophoneFailed }
    override val events get() = peer.events

    @Volatile private var cursor: Point? = null

    @Volatile private var frameFor: Long? = null
    override val visibleSinceMillis: Long? get() = backgroundSince.value?.takeIf { it == frameFor }

    @Volatile private var inputGeneration = 0L

    @Volatile private var sentGeneration = -1L
    override val frameAfterInput get() = sentGeneration == inputGeneration

    private fun clearInk() {
        if (Build.VERSION.SDK_INT >= 26) overlay?.clear()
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
            announceListening = goal.isBlank()
            display
        }

    override suspend fun stream(): Unit =
        withContext(Dispatchers.Default) {
            val video = ScreenVideo(display)
            // Mute immediately when EVA opens, even if a capture is still waiting on Portal.
            val pauses =
                launch(Dispatchers.Main.immediate) {
                    backgroundSince.collect { background ->
                        if (background == null) {
                            peer.listen(false)
                            frameFor = null
                            clearInk()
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
                            video.send(it.bitmap, cursor, peer)
                            sentGeneration = generation
                            if (frameFor != background) {
                                withContext(Dispatchers.Main.immediate) {
                                    if (backgroundSince.value == background) {
                                        frameFor = background
                                        val problem = microphoneProblem
                                        peer.listen(problem == null)
                                        if (announceListening) {
                                            Toast.makeText(app, problem ?: "Skydive is listening", Toast.LENGTH_SHORT).show()
                                            announceListening = false
                                        }
                                    }
                                }
                            }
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

    override suspend fun draw(ink: SkydiveInk): String? =
        withContext(Dispatchers.Main.immediate) {
            if (ink == SkydiveInk.Clear) {
                clearInk()
                return@withContext null
            }
            if (Build.VERSION.SDK_INT < 26 || !skydiveInkAvailable(app)) {
                return@withContext "allow EVA to display over other apps to see Skydive's drawings"
            }
            if (visibleSinceMillis == null) return@withContext "EVA is open"
            checkScreen()
            val layer = overlay ?: SkydiveInkOverlay(app, display).also { overlay = it }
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
        withContext(Dispatchers.Main.immediate) {
            clearInk()
            overlay = null
        }
        withContext(Dispatchers.Default) {
            if (::peer.isInitialized) peer.close()
        }
    }
}

/** Native libyuv converts RGBA directly from the reusable canvas. No frame is saved to disk. */
private class ScreenVideo(
    display: SkydiveDisplay,
) {
    private val image = createBitmap(display.width, display.height)
    private val canvas = Canvas(image)
    private val rgba = ByteBuffer.allocateDirect(image.byteCount)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun send(
        bitmap: Bitmap,
        pointer: Point?,
        peer: SkydivePeer,
    ) {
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
        } finally {
            frame.release()
        }
    }

    fun close() = image.recycle()
}
