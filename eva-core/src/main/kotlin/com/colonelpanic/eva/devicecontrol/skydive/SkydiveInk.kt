package com.colonelpanic.eva.devicecontrol.skydive

import com.colonelpanic.eva.providers.openai.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull

data class InkPoint(
    val x: Float,
    val y: Float,
)

sealed interface SkydiveInk {
    data object Clear : SkydiveInk

    data class Mark(
        val points: List<InkPoint>,
        val size: Float,
        val color: String,
        val label: String? = null,
        val erase: Boolean = false,
    ) : SkydiveInk
}

/** Accepts every drawable shape the service has been seen or documented to send. Ink is harmless, so guess rather than refuse. */
internal class SkydiveInkDecoder(
    private val display: SkydiveDisplay,
) {
    private val positions = mutableMapOf<String, InkPoint>()
    private var last: InkPoint? = null

    fun clear(): SkydiveInk {
        positions.clear()
        last = null
        return SkydiveInk.Clear
    }

    fun decode(command: JsonObject): SkydiveInk.Mark {
        val text = (command.str("text") ?: command.str("label"))?.takeIf { it.isNotBlank() }
        val tool = command.str("tool")?.lowercase() ?: if (text == null) "pen" else "text1"
        val label = if (tool in LABELS || (tool !in STROKES && text != null)) text ?: reject("a label without text") else null
        val source =
            command["points"] ?: command["at"] ?: command["origin"] ?: command["point"] ?: command["position"]
                ?: command.takeIf { "x" in it && "y" in it } ?: reject("ink without points")
        var previous = positions[tool] ?: last
        val decoded =
            pairs(source).map { (x, y) ->
                InkPoint(axis(x, previous?.x), axis(y, previous?.y)).also { previous = it }
            }
        if (decoded.isEmpty()) reject("ink without points")
        val limit = 2f * maxOf(display.width, display.height)
        val size =
            (command["size"] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() && it > 0 }?.coerceAtMost(limit)
                ?: if (label != null) 26f else 5f
        positions[tool] = decoded.last()
        last = decoded.last()
        return SkydiveInk.Mark(decoded, size, command.str("color") ?: "primary", label, erase = tool == "eraser")
    }

    /** A list of points, one point, or a flat run of numbers. */
    private fun pairs(source: JsonElement): List<Pair<JsonElement, JsonElement>> {
        if (source is JsonArray && source.size >= 2 && source.size % 2 == 0 && source.all { it is JsonPrimitive && !it.isString }) {
            return source.chunked(2).map { it[0] to it[1] }
        }
        return (source as? JsonArray ?: listOf(source)).map(::pair)
    }

    private fun pair(point: JsonElement): Pair<JsonElement, JsonElement> =
        when (point) {
            is JsonArray -> {
                if (point.size != 2) reject("a point that is not an x,y pair")
                point[0] to point[1]
            }

            is JsonObject -> {
                (point["x"] ?: reject("a point without x")) to (point["y"] ?: reject("a point without y"))
            }

            is JsonPrimitive -> {
                val parts = point.content.split(',')
                if (parts.size != 2) reject("a point that is not an x,y pair")
                JsonPrimitive(parts[0].trim()) to JsonPrimitive(parts[1].trim())
            }
        }

    private fun axis(
        value: JsonElement,
        previous: Float?,
    ): Float =
        when {
            value is JsonObject && "relative" in value -> {
                relative(previous) + number(value.getValue("relative"))
            }

            value is JsonObject -> {
                number(value["absolute"] ?: reject("a coordinate without a value"))
            }

            value is JsonPrimitive && value.isString && value.content.firstOrNull() in setOf('+', '-') -> {
                relative(previous) + number(value)
            }

            else -> {
                number(value)
            }
        }

    private fun relative(previous: Float?) = previous ?: reject("a relative point with nothing drawn before it")

    private fun number(value: JsonElement) =
        (value as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() && kotlin.math.abs(it) <= 1_000_000f }
            ?: reject("a coordinate that is not a number")

    private fun reject(reason: String): Nothing = throw SkydiveRejected(reason)

    private companion object {
        val STROKES = setOf("pen", "pen2", "pen3", "pen4", "pen5", "pen6", "pen7", "eraser")
        val LABELS = setOf("text1", "text", "label")
    }
}
