package com.colonelpanic.eva.devicecontrol.skydive

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** A separate status line survives annotations.clear. The entire window passes through touches. */
internal class SkydiveIndicator(
    context: Context,
) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private val meter = LevelView(context)
    private val caption =
        TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            maxWidth = dp(480)
            gravity = Gravity.CENTER
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(8), dp(14), dp(8))
        background =
            GradientDrawable().apply {
                setColor(Color.rgb(6, 18, 30))
                cornerRadius = 18f * density
                setStroke(dp(1), Color.rgb(71, 117, 139))
            }
        addView(meter, LayoutParams(dp(20), dp(18)).apply { marginEnd = dp(8) })
        addView(caption, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun update(
        label: String?,
        level: (() -> Float)?,
    ) {
        caption.text = label ?: if (level == null) "Skydive · Mic off" else "Skydive · Listening"
        meter.level = level
        meter.invalidate()
    }

    private fun dp(value: Int) = (value * density).roundToInt()

    private class LevelView(
        context: Context,
    ) : View(context) {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val samples = FloatArray(5)
        var level: (() -> Float)? = null

        override fun onDraw(canvas: Canvas) {
            val source = level
            if (source == null) {
                pen.color = Color.rgb(255, 198, 103)
                canvas.drawCircle(width / 2f, height / 2f, width * 0.18f, pen)
                return
            }
            samples.copyInto(samples, 0, 1, samples.size)
            samples[samples.lastIndex] = source()
            pen.strokeWidth = width * 0.115f
            pen.color = Color.rgb(93, 239, 212)
            for (i in samples.indices) {
                val x = width * (i + 0.5f) / samples.size
                val half = height * (0.05f + samples[i] * 0.37f)
                canvas.drawLine(x, height / 2f - half, x, height / 2f + half, pen)
            }
            postInvalidateDelayed(80L)
        }
    }
}
