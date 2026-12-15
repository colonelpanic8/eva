package com.colonelpanic.eva.devicecontrol.skydive

import android.graphics.Bitmap
import androidx.core.graphics.scale
import java.io.Closeable
import kotlin.math.sqrt

internal class ScreenFrame(
    val bitmap: Bitmap,
    screenWidth: Int,
    screenHeight: Int,
) : Closeable {
    val display = SkydiveDisplay(bitmap.width, bitmap.height, screenWidth, screenHeight)

    override fun close() = bitmap.recycle()

    companion object {
        /** Fit the H.264 baseline level 3.1 frame budget, including unfolded displays. Takes ownership of [source]. */
        fun scaled(source: Bitmap): ScreenFrame {
            val w = source.width
            val h = source.height
            val bar = SkydiveDisplay.BAR_HEIGHT
            val budget = 1280.0 * 720
            // w * scale * (h * scale + bar) <= budget
            val scale =
                minOf(
                    1.0,
                    1280.0 / w,
                    (1280.0 - bar) / h,
                    (sqrt(bar.toDouble() * bar + 4.0 * h * budget / w) - bar) / (2 * h),
                )

            fun aligned(size: Int) = (size * scale / 16).toInt().coerceAtLeast(1) * 16
            var resized = source.scale(aligned(w), aligned(h))
            if (resized !== source) source.recycle()
            if (android.os.Build.VERSION.SDK_INT >= 26 && resized.config == Bitmap.Config.HARDWARE) {
                val hardware = resized
                resized = hardware.copy(Bitmap.Config.ARGB_8888, false)
                hardware.recycle()
            }
            return ScreenFrame(resized, w, h)
        }
    }
}
