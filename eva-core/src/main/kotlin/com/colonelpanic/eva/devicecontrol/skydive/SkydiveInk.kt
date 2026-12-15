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

internal class SkydiveInkDecoder(
    private val display: SkydiveDisplay,
) {
    private val positions = mutableMapOf<String, InkPoint>()

    fun clear(): SkydiveInk {
        positions.clear()
        return SkydiveInk.Clear
    }

    fun decode(command: JsonObject): SkydiveInk.Mark {
        val tool = command.str("tool") ?: "pen"
        require(tool in tools)
        val label = if (tool == "text1") command.str("text")?.takeIf { it.isNotBlank() } ?: invalid() else null
        val points = command["points"] as? JsonArray ?: invalid()
        require(points.isNotEmpty())
        var previous = positions[tool]
        val decoded =
            points.map { point ->
                val current = point(point, previous)
                previous = current
                current
            }
        val size = command["size"]?.let(::number) ?: if (label != null) 26f else 5f
        require(size > 0 && size <= maxOf(display.width, display.height))
        positions[tool] = decoded.last()
        return SkydiveInk.Mark(decoded, size, command.str("color") ?: "primary", label, erase = tool == "eraser")
    }

    private fun point(
        point: JsonElement,
        previous: InkPoint?,
    ): InkPoint {
        val (x, y) =
            when (point) {
                is JsonArray -> {
                    require(point.size == 2)
                    point[0] to point[1]
                }

                is JsonObject -> {
                    (point["x"] ?: invalid()) to (point["y"] ?: invalid())
                }

                is JsonPrimitive -> {
                    val pair = point.content.split(',')
                    require(pair.size == 2)
                    JsonPrimitive(pair[0].trim()) to JsonPrimitive(pair[1].trim())
                }

                else -> {
                    invalid()
                }
            }
        return InkPoint(axis(x, previous?.x), axis(y, previous?.y)).also {
            require(it.x in -display.width.toFloat()..2f * display.width)
            require(it.y in -display.height.toFloat()..2f * display.height)
        }
    }

    private fun axis(
        value: JsonElement,
        previous: Float?,
    ): Float =
        when {
            value is JsonObject && "relative" in value -> {
                (previous ?: invalid()) + number(value.getValue("relative"))
            }

            value is JsonObject -> {
                number(value["absolute"] ?: invalid())
            }

            value is JsonPrimitive && value.isString && value.content.firstOrNull() in setOf('+', '-') -> {
                (previous ?: invalid()) + number(value)
            }

            else -> {
                number(value)
            }
        }

    private fun number(value: JsonElement) = (value as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() } ?: invalid()

    private fun invalid(): Nothing = throw IllegalArgumentException("Invalid Skydive annotation")

    private companion object {
        val tools = setOf("pen", "pen2", "pen3", "pen4", "pen5", "pen6", "pen7", "text1", "eraser")
    }
}
