package com.colonelpanic.eva.devicecontrol.skydive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withTranslation
import kotlin.math.ceil

internal fun skydiveInkAvailable(context: Context) = Build.VERSION.SDK_INT >= 26 && Settings.canDrawOverlays(context)

/** Owned by one Skydive session. All access is on the main thread. */
@RequiresApi(26)
internal class SkydiveInkOverlay(
    context: Context,
    private val display: SkydiveDisplay,
) {
    private val windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private val windowContext =
        if (Build.VERSION.SDK_INT >= 30) {
            val manager = checkNotNull(context.getSystemService(DisplayManager::class.java))
            val screen = checkNotNull(manager.getDisplay(Display.DEFAULT_DISPLAY))
            context.createDisplayContext(screen).createWindowContext(windowType, null)
        } else {
            context
        }
    private val manager = checkNotNull(windowContext.getSystemService(WindowManager::class.java))
    private var view: InkView? = null

    fun apply(command: SkydiveInk): Boolean {
        if (command == SkydiveInk.Clear) {
            clear()
            return true
        }
        if (!skydiveInkAvailable(windowContext)) return false
        val layer = view ?: open() ?: return false
        layer.apply(command as SkydiveInk.Mark)
        return true
    }

    private fun open(): InkView? {
        val layer = InkView(windowContext).also { it.display = display }
        val params =
            WindowManager
                .LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    // A single sufficiently translucent window lets Android S and later deliver touches below it.
                    alpha = 0.8f
                    if (Build.VERSION.SDK_INT >= 30) {
                        fitInsetsTypes = 0
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    }
                }
        try {
            manager.addView(layer, params)
        } catch (_: WindowManager.BadTokenException) {
            layer.dispose()
            return null
        } catch (_: SecurityException) {
            layer.dispose()
            return null
        }
        view = layer
        return layer
    }

    fun clear() {
        val layer = view ?: return
        view = null
        manager.removeViewImmediate(layer)
        layer.dispose()
    }
}

private class InkView(
    context: Context,
) : View(context) {
    lateinit var display: SkydiveDisplay
    private val image by lazy { createBitmap(display.width, display.height) }
    private val ink by lazy { Canvas(image) }
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val position = IntArray(2)

    override fun onDraw(canvas: Canvas) {
        getLocationOnScreen(position)
        canvas.withTranslation(-position[0].toFloat(), -position[1].toFloat()) {
            scale(display.screenWidth.toFloat() / display.width, display.screenHeight.toFloat() / display.height)
            drawBitmap(image, 0f, 0f, null)
        }
    }

    fun apply(mark: SkydiveInk.Mark) {
        val label = mark.label
        val first = mark.points.first()
        val color = color(mark.color)
        if (label != null) {
            renderLabel(label, first, mark.size, color)
        } else {
            val path =
                Path().apply {
                    moveTo(first.x, first.y)
                    for (point in mark.points.drop(1)) lineTo(point.x, point.y)
                }
            paint.color = color
            paint.xfermode = if (mark.erase) PorterDuffXfermode(PorterDuff.Mode.CLEAR) else null
            if (mark.points.size == 1) {
                paint.style = Paint.Style.FILL
                ink.drawCircle(first.x, first.y, mark.size / 2, paint)
            } else {
                paint.strokeWidth = mark.size
                paint.style = Paint.Style.STROKE
                ink.drawPath(path, paint)
            }
            paint.xfermode = null
        }
        invalidate()
    }

    private fun renderLabel(
        text: String,
        at: InkPoint,
        size: Float,
        color: Int,
    ) {
        val padding = (size / 4).coerceIn(4f, 16f)
        val letters =
            TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                textSize = size.coerceAtMost(display.width / 5f)
            }
        val maxWidth = (display.width - 2 * padding).toInt().coerceAtLeast(1)
        val width = ceil(Layout.getDesiredWidth(text, letters)).toInt().coerceIn(1, maxWidth)
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, letters, width).build()
        val boxWidth = width + padding * 2
        val boxHeight = layout.height + padding * 2
        val x = at.x.coerceIn(0f, (display.width - boxWidth).coerceAtLeast(0f))
        val y = at.y.coerceIn(0f, (display.height - boxHeight).coerceAtLeast(0f))
        paint.color =
            if (ColorUtils.calculateLuminance(color) < 0.18) Color.WHITE else Color.rgb(10, 18, 29)
        paint.style = Paint.Style.FILL
        ink.drawRoundRect(x, y, x + boxWidth, y + boxHeight, padding, padding, paint)
        ink.withTranslation(x + padding, y + padding) { layout.draw(this) }
    }

    fun dispose() = image.recycle()

    private fun color(name: String): Int {
        val value = name.trim().lowercase()
        return palette[value] ?: if (value.matches(hex)) value.take(7).toColorInt() else palette.getValue("primary")
    }

    private companion object {
        val hex = Regex("#[0-9a-f]{6}([0-9a-f]{2})?")
        val palette =
            mapOf(
                "primary" to 0xff40bfff.toInt(),
                "cyan" to Color.CYAN,
                "blue" to 0xff4094ff.toInt(),
                "green" to 0xff33d973.toInt(),
                "red" to 0xffff4040.toInt(),
                "yellow" to 0xffffd926.toInt(),
                "orange" to 0xffff8c26.toInt(),
                "purple" to 0xffb859ff.toInt(),
                "pink" to 0xffff6bb8.toInt(),
                "magenta" to Color.MAGENTA,
                "white" to Color.WHITE,
                "black" to Color.BLACK,
                "gray" to Color.GRAY,
            )
    }
}
