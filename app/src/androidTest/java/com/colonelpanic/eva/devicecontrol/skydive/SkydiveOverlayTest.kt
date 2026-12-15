package com.colonelpanic.eva.devicecontrol.skydive

import android.app.KeyguardManager
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

/** Read only the pixels of a private, app-owned display. No MediaProjection, live screen or account. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 30)
class SkydiveOverlayTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val mapping = SkydiveDisplay(928, 976, 2076, 2152)

    @Test
    fun labelsAndStatusReachSeparatePartsOfTheDisplay() =
        onDisplay { layer, reader ->
            instrumentation.runOnMainSync {
                assertTrue(layer.status("Reading the screen", null))
                assertTrue(layer.apply(SkydiveInk.Mark(listOf(InkPoint(0f, 0f)), 1f, "cyan", "Top")))
                assertTrue(layer.apply(SkydiveInk.Mark(listOf(InkPoint(928f, 976f)), 60f, "cyan", "Lower right")))
            }
            val visible = reader.until { it.covered > 150 && it.bottom > 300 && it.status > 300 }
            instrumentation.runOnMainSync {
                val eraser = SkydiveInk.Mark(listOf(InkPoint(-80f, 28f), InkPoint(340f, 28f)), 48f, "primary", erase = true)
                assertTrue(layer.apply(eraser))
            }
            val erased = reader.until { it.top == 0 && it.bottom > 300 && it.status > 300 }
            instrumentation.runOnMainSync { assertTrue(layer.apply(SkydiveInk.Clear)) }
            val cleared = reader.until { it.top == 0 && it.bottom == 0 && it.status > 300 }
            instrumentation.sendStatus(
                0,
                Bundle().apply { putString("skydive", "Overlay pixels $visible, after eraser $erased, after clearing $cleared") },
            )
        }

    @Test
    fun textMovesOffDetailAndStaysPutWhenTheFrameChanges() {
        // Contrast across the first 120 display pixels, with a clear area immediately below it.
        val luma = ByteArray(mapping.width * mapping.height)
        for (i in 0 until mapping.width * 52) {
            if (i / 8 % 2 == 0) luma[i] = 220.toByte()
        }
        var detail: ScreenDetail? = ScreenDetail(mapping, ByteBuffer.wrap(luma), mapping.width)
        onDisplay({ detail }) { layer, reader ->
            instrumentation.runOnMainSync {
                assertTrue(layer.apply(SkydiveInk.Mark(listOf(InkPoint(0f, 0f)), 1f, "cyan", "Top")))
            }
            reader.until { it.top > 150 && it.covered == 0 }
            instrumentation.runOnMainSync {
                detail = null
                assertTrue(layer.apply(SkydiveInk.Mark(listOf(InkPoint(928f, 976f)), 60f, "cyan", "Lower right")))
            }
            reader.until { it.top > 150 && it.covered == 0 && it.bottom > 300 }
        }
    }

    private fun onDisplay(
        detail: () -> ScreenDetail? = { null },
        verify: (SkydiveInkOverlay, ImageReader) -> Unit,
    ) {
        val app = instrumentation.targetContext
        assumeTrue("Allow the test build to draw over other apps.", skydiveInkAvailable(app))
        assumeTrue(
            "Wake and unlock the device.",
            app.getSystemService(PowerManager::class.java).isInteractive &&
                !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked,
        )
        val screens = checkNotNull(app.getSystemService(DisplayManager::class.java))
        ImageReader.newInstance(mapping.screenWidth, mapping.screenHeight, PixelFormat.RGBA_8888, 3).use { reader ->
            val isolated =
                checkNotNull(
                    screens.createVirtualDisplay(
                        "Skydive overlay test",
                        reader.width,
                        reader.height,
                        390,
                        reader.surface,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                    ),
                )
            var layer: SkydiveInkOverlay? = null
            try {
                instrumentation.runOnMainSync { layer = SkydiveInkOverlay(app, mapping, isolated.display.displayId, detail) }
                verify(checkNotNull(layer), reader)
            } finally {
                instrumentation.runOnMainSync { layer?.close() }
                isolated.release()
            }
        }
    }

    private data class Pixels(
        val top: Int,
        val bottom: Int,
        val status: Int,
        val covered: Int,
    )

    private fun ImageReader.until(ready: (Pixels) -> Boolean): Pixels {
        val end = SystemClock.elapsedRealtime() + 8_000
        var last: Pixels? = null
        while (SystemClock.elapsedRealtime() < end) {
            acquireLatestImage()?.use { image ->
                val pixels = image.countLetters()
                if (ready(pixels)) return pixels
                last = pixels
            }
            SystemClock.sleep(32)
        }
        error("Expected visible glyphs on private display. Last frame $last")
    }

    private fun Image.countLetters(): Pixels {
        val plane = planes.first()
        val data = plane.buffer

        fun count(
            left: Int,
            right: Int,
            top: Int,
            bottom: Int,
            cyan: Boolean,
        ): Int {
            var total = 0
            for (y in top until bottom) {
                var i = y * plane.rowStride + left * plane.pixelStride
                for (x in left until right) {
                    val red = data.get(i).toInt() and 255
                    val green = data.get(i + 1).toInt() and 255
                    val blue = data.get(i + 2).toInt() and 255
                    if (green > 140 && blue > 140 && (if (cyan) red < 100 else red > 140)) total++
                    i += plane.pixelStride
                }
            }
            return total
        }
        return Pixels(
            count(0, width / 4, 0, 250, cyan = true),
            count(width / 2, width, height - 300, height, cyan = true),
            count(width / 4, 3 * width / 4, 0, 250, cyan = false),
            count(0, width / 4, 0, 120, cyan = true),
        )
    }
}
