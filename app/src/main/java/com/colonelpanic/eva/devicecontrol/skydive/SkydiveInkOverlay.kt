package com.colonelpanic.eva.devicecontrol.skydive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Region
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withTranslation
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun skydiveInkAvailable(context: Context) = Build.VERSION.SDK_INT >= 26 && Settings.canDrawOverlays(context)

/** Owned by one Skydive session. All access is on the main thread. */
@RequiresApi(26)
internal class SkydiveInkOverlay(
    context: Context,
    private val display: SkydiveDisplay,
    displayId: Int = Display.DEFAULT_DISPLAY,
    private val detail: () -> ScreenDetail? = { null },
) {
    private val windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private val windowContext =
        if (Build.VERSION.SDK_INT >= 30) {
            val manager = checkNotNull(context.getSystemService(DisplayManager::class.java))
            val screen = checkNotNull(manager.getDisplay(displayId))
            context.createDisplayContext(screen).createWindowContext(windowType, null)
        } else {
            context
        }
    private val manager = checkNotNull(windowContext.getSystemService(WindowManager::class.java))
    private var view: InkView? = null

    fun status(
        text: String?,
        level: (() -> Float)?,
    ): Boolean {
        val layer = view ?: open() ?: return false
        layer.status(text, level)
        return true
    }

    fun apply(command: SkydiveInk): Boolean {
        if (command == SkydiveInk.Clear) {
            view?.clearMarks()
            return true
        }
        val layer = view ?: open() ?: return false
        layer.apply(command as SkydiveInk.Mark)
        return true
    }

    private fun open(): InkView? {
        if (!skydiveInkAvailable(windowContext)) return null
        val layer = InkView(windowContext)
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
                    title = "EVA Skydive"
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
            return null
        } catch (_: WindowManager.InvalidDisplayException) {
            return null
        } catch (_: SecurityException) {
            return null
        }
        view = layer
        return layer
    }

    fun close() {
        val layer = view ?: return
        view = null
        manager.removeViewImmediate(layer)
        layer.dispose()
    }

    private class Label(
        val anchor: InkPoint,
        val view: TextView,
    ) {
        val box = Rect()
    }

    /** Strokes use video pixels. Android lays out text at the physical display's density and font scale. */
    private inner class InkView(
        context: Context,
    ) : FrameLayout(context) {
        private val mapping = this@SkydiveInkOverlay.display
        private val scaleXpx = mapping.screenWidth.toFloat() / mapping.width
        private val scaleYpx = mapping.screenHeight.toFloat() / mapping.height
        private val image = lazy { createBitmap(mapping.width, mapping.height).apply { density = Bitmap.DENSITY_NONE } }
        private val ink by lazy { Canvas(image.value) }
        private val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
        private val position = IntArray(2)
        private val labels = mutableListOf<Label>()
        private val badge = Rect()
        private val room = Rect()
        private val indicator = SkydiveIndicator(context)
        private var safe = Insets.NONE
        private val margin = dp(8)
        private var statusText: String? = null
        private var microphone: (() -> Float)? = null

        init {
            setWillNotDraw(false)
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(indicator, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            indicator.visibility = View.GONE
            ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
                safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                requestLayout()
                insets
            }
        }

        fun status(
            text: String?,
            level: (() -> Float)?,
        ) {
            statusText = text
            microphone = level
            indicator.visibility = View.VISIBLE
            refreshStatus()
        }

        private fun refreshStatus() {
            val duplicate = labels.any { it.view.text == statusText }
            indicator.update(statusText.takeUnless { duplicate }, microphone)
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            val available = (MeasureSpec.getSize(widthMeasureSpec) - safe.left - safe.right - 2 * margin).coerceAtLeast(1)
            val textWidth = minOf(dp(480), available, maxOf(dp(280), available * 3 / 4))
            for (label in labels) if (label.view.maxWidth != textWidth) label.view.maxWidth = textWidth
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            indicator.measure(
                MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.AT_MOST),
            )
        }

        override fun onLayout(
            changed: Boolean,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
        ) {
            getLocationOnScreen(position)
            val leftEdge = safe.left + margin
            val rightEdge = width - safe.right - margin
            val topEdge = safe.top + margin
            val bottomEdge = height - safe.bottom - margin
            room.set(leftEdge, topEdge, rightEdge, bottomEdge)
            for (i in labels.indices) {
                val label = labels[i]
                val w = label.view.measuredWidth
                val h = label.view.measuredHeight
                val box = label.box
                // Later frames can contain the overlay itself. Keep a placed label still.
                if (changed || box.width() != w || box.height() != h || !room.contains(box)) {
                    val x = ((label.anchor.x * scaleXpx).roundToInt() - position[0]).coerceIn(leftEdge, maxOf(leftEdge, rightEdge - w))
                    val y = ((label.anchor.y * scaleYpx).roundToInt() - position[1]).coerceIn(topEdge, maxOf(topEdge, bottomEdge - h))
                    box.set(x, y, x + w, y + h)
                    findClearSpace(box)
                }
                avoidOverlap(box, i, topEdge, bottomEdge)
                label.view.layout(box.left, box.top, box.right, box.bottom)
            }
            if (changed || badge.width() != indicator.measuredWidth || badge.height() != indicator.measuredHeight ||
                !room.contains(badge)
            ) {
                val x = room.centerX() - indicator.measuredWidth / 2
                badge.set(x, topEdge, x + indicator.measuredWidth, topEdge + indicator.measuredHeight)
                findClearSpace(badge)
            } else {
                badge.offsetTo(badge.left, topEdge)
            }
            avoidOverlap(badge, labels.size, topEdge, bottomEdge)
            indicator.layout(badge.left, badge.top, badge.right, badge.bottom)
        }

        private fun findClearSpace(box: Rect) {
            val frame = detail() ?: return
            val w = box.width()
            val h = box.height()
            val x = box.left
            val y = box.top

            fun edges(
                left: Int,
                top: Int,
            ): Int {
                val screenX = left + position[0]
                val screenY = top + position[1]
                return frame.count(screenX, screenY, screenX + w, screenY + h)
            }
            val initial = edges(x, y)
            if (initial == 0) return
            // Keep annotations near their anchor and the listening indicator along the top.
            val distance = if (box === badge) room.width() / 2 else dp(80)
            val step = dp(4).coerceAtLeast(1)
            var best = initial.toFloat()

            fun consider(
                left: Int,
                top: Int,
                penalty: Float,
            ) {
                if (!room.contains(left, top, left + w, top + h)) return
                val score = edges(left, top) + penalty
                if (score < best) {
                    best = score
                    box.offsetTo(left, top)
                }
            }
            for (d in step..distance step step) {
                // At maximum displacement the overlap must drop by at least half.
                val penalty = initial * 0.5f * d / distance
                if (best <= penalty) break
                consider(maxOf(room.left, x - d), y, penalty)
                consider(minOf(room.right - w, x + d), y, penalty)
                if (box !== badge) {
                    consider(x, y - d, penalty)
                    consider(x, y + d, penalty)
                }
            }
        }

        private fun avoidOverlap(
            box: Rect,
            placed: Int,
            top: Int,
            bottom: Int,
        ) {
            fun overlaps() = (0 until placed).any { Rect.intersects(labels[it].box, box) }
            if (!overlaps()) return
            val preferred = box.top
            var nearest = preferred
            var distance = Int.MAX_VALUE
            for (i in 0 until placed) {
                val other = labels[i].box
                for (side in 0..1) {
                    val y = if (side == 0) other.bottom + margin else other.top - margin - box.height()
                    if (y < top || y + box.height() > bottom || abs(y - preferred) >= distance) continue
                    box.offsetTo(box.left, y)
                    if (!overlaps()) {
                        nearest = y
                        distance = abs(y - preferred)
                    }
                }
            }
            box.offsetTo(box.left, nearest)
        }

        override fun onDraw(canvas: Canvas) {
            if (!image.isInitialized()) return
            canvas.withTranslation(-position[0].toFloat(), -position[1].toFloat()) {
                scale(scaleXpx, scaleYpx)
                drawBitmap(image.value, 0f, 0f, null)
            }
        }

        fun apply(mark: SkydiveInk.Mark) {
            val first = mark.points.first()
            val color = color(mark.color)
            if (mark.label != null) {
                renderLabel(checkNotNull(mark.label), first, mark.size, color)
                return
            }
            val path = Path()
            paint.color = color
            paint.xfermode = if (mark.erase) PorterDuffXfermode(PorterDuff.Mode.CLEAR) else null
            if (mark.points.size == 1) {
                paint.style = Paint.Style.FILL
                path.addCircle(first.x, first.y, mark.size / 2, Path.Direction.CW)
            } else {
                paint.strokeWidth = mark.size
                paint.style = Paint.Style.STROKE
                path.moveTo(first.x, first.y)
                for (i in 1 until mark.points.size) path.lineTo(mark.points[i].x, mark.points[i].y)
            }
            ink.drawPath(path, paint)
            if (mark.erase && labels.isNotEmpty()) eraseLabels(path)
            paint.xfermode = null
            invalidate()
        }

        /** Use the swept stroke, including the space between its sampled points. */
        private fun eraseLabels(path: Path) {
            val swept = Path()
            paint.getFillPath(path, swept)
            swept.transform(
                Matrix().apply {
                    setScale(scaleXpx, scaleYpx)
                    postTranslate(-position[0].toFloat(), -position[1].toFloat())
                },
            )
            val overlap = Region()
            labels.removeAll { label ->
                val hit = overlap.setPath(swept, Region(label.box))
                if (hit) removeView(label.view)
                hit
            }
            refreshStatus()
        }

        private fun renderLabel(
            text: String,
            at: InkPoint,
            size: Float,
            color: Int,
        ) {
            val label =
                labels.firstOrNull { it.anchor == at }?.view
                    ?: TextView(context).also {
                        it.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        it.includeFontPadding = false
                        it.setPadding(dp(12), margin, dp(12), margin)
                        labels.add(Label(at, it))
                        addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
                    }
            label.text = text
            val metrics = resources.displayMetrics
            val min = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, metrics)
            val max = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 26f, metrics)
            label.setTextSize(TypedValue.COMPLEX_UNIT_PX, (size * scaleYpx).coerceIn(min, max))
            val dark = Color.rgb(5, 17, 29)
            val light = Color.rgb(250, 252, 255)
            val bright = ColorUtils.calculateLuminance(color) >= 0.22
            label.setTextColor(ColorUtils.blendARGB(color, if (bright) Color.WHITE else Color.BLACK, 0.24f))
            label.background =
                GradientDrawable().apply {
                    setColor(if (bright) dark else light)
                    setStroke(dp(1), if (bright) Color.rgb(84, 117, 139) else Color.rgb(65, 81, 99))
                    cornerRadius = dp(12).toFloat()
                }
            refreshStatus()
        }

        fun clearMarks() {
            labels.forEach { removeView(it.view) }
            labels.clear()
            if (image.isInitialized()) image.value.eraseColor(Color.TRANSPARENT)
            refreshStatus()
            invalidate()
        }

        fun dispose() {
            if (image.isInitialized()) image.value.recycle()
        }

        private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

        private fun color(name: String): Int {
            val value = name.trim().lowercase()
            return palette[value] ?: if (value.matches(hex)) value.take(7).toColorInt() else palette.getValue("primary")
        }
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
