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
import androidx.core.graphics.createBitmap
import com.colonelpanic.eva.audio.webrtc.WebRtcMediaSessionFactory
import com.colonelpanic.eva.conversation.prompt.Wording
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
    private val wording: Wording = Wording.bundled,
    private val backgroundSince: StateFlow<Long?> = MutableStateFlow(0L),
    private val unavailable: () -> String?,
) : SkydiveSession {
    private val keyguard = checkNotNull(context.getSystemService(KeyguardManager::class.java))
    private val power = checkNotNull(context.getSystemService(PowerManager::class.java))
    private val app = context.applicationContext
    private var overlay: SkydiveInkOverlay? = null
    private lateinit var route: ScreenRoute
    private lateinit var display: SkydiveDisplay
    private lateinit var peer: SkydivePeer
    override val backend get() = route.name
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
            peer = SkydivePeer(factory.screenFactory)
            peer.connect(signaler, goal, display)
            display
        }

    override suspend fun stream(): Unit =
        withContext(Dispatchers.Default) {
            val video = ScreenVideo(display, wording)
            try {
                while (isActive) {
                    val background =
                        backgroundSince.value ?: run {
                            withContext(Dispatchers.Main.immediate) { clearInk() }
                            backgroundSince.filterNotNull().first()
                        }
                    val generation = inputGeneration
                    val started = SystemClock.elapsedRealtime()
                    checkScreen()
                    val frame =
                        try {
                            route.capture()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: CaptureRejected) {
                            throw SkydiveFailure(
                                if (error.secure) "This app protects its screen from capture." else "Portal refused screen capture.",
                            )
                        } catch (_: Exception) {
                            route.report("Screen capture failed.")
                            throw SkydiveFailure("${route.name} stopped providing screen frames.")
                        }
                    frame.use {
                        currentCoroutineContext().ensureActive()
                        checkScreen()
                        if (it.display != display) throw SkydiveFailure("The display size changed. Start a new Skydive task.")
                        // WebRTC timestamps the submitted frame. A slow capture spanning a tap can still show the old screen.
                        if (backgroundSince.value == background && inputGeneration == generation) {
                            video.send(it.bitmap, cursor, peer)
                            sentGeneration = generation
                            frameFor = background
                        }
                    }
                    // AccessibilityService screenshots are rate limited. The shell helper can run at video cadence.
                    val period = if (backend == "portal") 400L else 100L
                    delay(period - (SystemClock.elapsedRealtime() - started))
                }
            } finally {
                video.close()
            }
        }

    override fun send(event: String) = peer.send(event)

    override suspend fun draw(ink: SkydiveInk): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (ink == SkydiveInk.Clear) {
                clearInk()
                return@withContext true
            }
            if (Build.VERSION.SDK_INT < 26 || visibleSinceMillis == null || !skydiveInkAvailable(app)) return@withContext false
            checkScreen()
            val layer = overlay ?: SkydiveInkOverlay(app, display).also { overlay = it }
            layer.apply(ink)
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
    private val display: SkydiveDisplay,
    private val wording: Wording,
) {
    private val image = createBitmap(display.width, display.videoHeight)
    private val canvas = Canvas(image)
    private val rgba = ByteBuffer.allocateDirect(image.byteCount)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val label =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }

    private fun button(
        start: Int,
        color: Int,
        text: String,
    ) {
        val inset = SkydiveDisplay.BUTTON_INSET.toFloat()
        val half = image.width / 2f
        label.color = color
        canvas.drawRoundRect(start + inset, display.height + inset, start + half - inset, image.height - inset, 16f, 16f, label)
        label.color = Color.WHITE
        label.textSize = 36f
        val available = half - inset * 4
        if (label.measureText(text) > available) label.textSize *= available / label.measureText(text)
        val baseline = display.height + SkydiveDisplay.BAR_HEIGHT / 2f - (label.ascent() + label.descent()) / 2
        canvas.drawText(text, start + half / 2, baseline, label)
    }

    fun send(
        bitmap: Bitmap,
        pointer: Point?,
        peer: SkydivePeer,
    ) {
        canvas.drawColor(Color.rgb(20, 25, 35))
        canvas.drawBitmap(bitmap, null, android.graphics.Rect(0, 0, image.width, display.height), null)
        button(0, Color.rgb(0, 126, 70), wording.message("skydive.done"))
        button(image.width / 2, Color.rgb(150, 50, 38), wording.message("skydive.blocked"))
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
