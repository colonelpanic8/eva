package com.colonelpanic.eva.devicecontrol.skydive

import com.colonelpanic.eva.devicecontrol.portal.PortalCommand
import com.colonelpanic.eva.devicecontrol.portal.PrimitivePlanner
import com.colonelpanic.eva.devicecontrol.proto.Point
import com.colonelpanic.eva.providers.openai.obj
import com.colonelpanic.eva.providers.openai.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

internal sealed interface ScreenCommand {
    data class Draw(
        val ink: SkydiveInk,
    ) : ScreenCommand

    data class Input(
        val command: PortalCommand,
        val detail: String,
        val count: Int = 1,
    ) : ScreenCommand

    data class Wait(
        val millis: Long,
    ) : ScreenCommand

    data object Move : ScreenCommand

    data object Stop : ScreenCommand

    data object Done : ScreenCommand

    data object Blocked : ScreenCommand

    data object Inspect : ScreenCommand
}

/**
 * Translate the desktop cursor in transmitted pixels, without launching apps or evaluating shell text.
 * An [IllegalArgumentException] rejects one command and leaves the task running.
 */
internal class SkydiveCommands(
    private val display: SkydiveDisplay,
) {
    private val ink = SkydiveInkDecoder(display)
    private var cursor = Point(display.width / 2, display.height / 2)
    private var dragStart: Point? = null
    private val held = linkedSetOf<String>()
    val x get() = cursor.x
    val y get() = cursor.y

    /** Android has no chords, so input is refused while a modifier is down instead of arriving as a bare key. */
    val heldModifiers: List<String> get() = held.toList()

    fun discardDrag() {
        dragStart = null
    }

    fun parse(command: JsonObject): ScreenCommand =
        with(command) {
            if ("modifiers" in this) require((this["modifiers"] as? JsonArray)?.isEmpty() == true)
            val type = str("type")
            require(held.isEmpty() || type !in CHORDED)
            when (type) {
                "computer.ink" -> {
                    ScreenCommand.Draw(ink.decode(this))
                }

                "annotations.clear", "computer.annotations.clear" -> {
                    clearInk()
                }

                "computer.move" -> {
                    require("x" in this || "y" in this)
                    cursor = point(this, cursor)
                    ScreenCommand.Move
                }

                "computer.click" -> {
                    cursor = optionalPoint(this, cursor)
                    val count = (this["count"] ?: this["clicks"])?.let { (it as? JsonPrimitive)?.intOrNull ?: invalid() } ?: 1
                    val button = if ("button" in this) str("button") ?: invalid() else "left"
                    if (cursor.y >= display.height) {
                        require(count == 1 && button == "left")
                        val inset = SkydiveDisplay.BUTTON_INSET
                        require(y in display.height + inset until display.videoHeight - inset)
                        return when (x) {
                            in inset until display.width / 2 - inset -> ScreenCommand.Done
                            in display.width / 2 + inset until display.width - inset -> ScreenCommand.Blocked
                            else -> invalid()
                        }
                    }
                    require(held.isEmpty())
                    val point = screen(cursor)
                    when (button) {
                        "left" -> {
                            require(count in 1..3)
                            ScreenCommand.Input(PrimitivePlanner.tap(point), "Tap (${point.x}, ${point.y})", count)
                        }

                        "right" -> {
                            require(count == 1)
                            ScreenCommand.Input(PrimitivePlanner.swipe(point, point, PrimitivePlanner.LONG_PRESS_MS), "Long press")
                        }

                        else -> {
                            invalid()
                        }
                    }
                }

                "computer.drag" -> {
                    require("button" !in this || str("button") == "left")
                    val start = if ("from" in this) explicitPoint(obj("from") ?: invalid(), cursor) else cursor
                    if ("to" !in this && "x" !in this && "y" !in this) {
                        screen(start)
                        dragStart = start
                        cursor = start
                        ScreenCommand.Move
                    } else {
                        discardDrag()
                        val end = explicitPoint(if ("to" in this) obj("to") ?: invalid() else this, start)
                        drag(start, end)
                    }
                }

                "computer.hold" -> {
                    val key = (str("key") ?: str("button") ?: invalid()).lowercase()
                    require(key.isNotBlank() && key !in OTHER_BUTTONS)
                    if (key == "left") {
                        screen(cursor)
                        dragStart = cursor
                    } else {
                        held += key
                    }
                    ScreenCommand.Move
                }

                "computer.release" -> {
                    val key = (str("key") ?: str("button"))?.lowercase()
                    if (key == null) held.clear() else held -= key
                    val start = dragStart?.takeIf { key == null || key == "left" } ?: return ScreenCommand.Move
                    discardDrag()
                    if (start == cursor) ScreenCommand.Move else drag(start, cursor)
                }

                "computer.scroll" -> {
                    require(y < display.height)
                    val dx = (this["dx"] ?: this["delta_x"])?.number() ?: 0.0
                    val dy = (this["dy"] ?: this["delta_y"] ?: this["y"])?.number() ?: 0.0
                    require(dx != 0.0 || dy != 0.0)
                    val (sx, ex) = scroll(x, dx, display.width)
                    val (sy, ey) = scroll(y, dy, display.height)
                    ScreenCommand.Input(PrimitivePlanner.swipe(screen(Point(sx, sy)), screen(Point(ex, ey)), 300), "Scroll")
                }

                "computer.text" -> {
                    text(str("text") ?: invalid())
                }

                "computer.press" -> {
                    val character = str("character")
                    if (!character.isNullOrEmpty()) text(character) else key(str("key") ?: invalid())
                }

                "computer.hotkey" -> {
                    val keys = this["keys"] as? JsonArray
                    val name = str("name") ?: (keys?.singleOrNull() as? JsonPrimitive)?.content ?: invalid()
                    key(name)
                }

                "computer.sleep", "computer.wait" -> {
                    val duration = this["ms"]?.number() ?: (this["duration"] ?: this["seconds"])?.number()?.times(1000) ?: 250.0
                    require(duration >= 0.0 && duration.isFinite())
                    ScreenCommand.Wait(duration.toLong())
                }

                "computer.inspect" -> {
                    ScreenCommand.Inspect
                }

                "computer.confirm.cancel" -> {
                    ScreenCommand.Move
                }

                "computer.stop", "computer.hangup" -> {
                    ScreenCommand.Stop
                }

                "computer.confirm" -> {
                    throw SkydiveFailure(
                        "Skydive asked for confirmation before continuing. EVA cannot relay that yet, so the task stopped. " +
                            "Check the phone.",
                    )
                }

                else -> {
                    invalid()
                }
            }
        }

    private fun text(value: String): ScreenCommand.Input {
        require(value.isNotEmpty())
        return ScreenCommand.Input(PrimitivePlanner.inputCommand(value, clear = false), "Type text")
    }

    fun clearInk() = ScreenCommand.Draw(ink.clear())

    private fun drag(
        start: Point,
        end: Point,
    ): ScreenCommand.Input {
        val swipe = PrimitivePlanner.swipe(screen(start), screen(end), 350)
        cursor = end
        return ScreenCommand.Input(swipe, "Drag")
    }

    private fun key(name: String): ScreenCommand.Input {
        val (action, detail) =
            when (name.lowercase()) {
                "return", "enter" -> PrimitivePlanner.key(PrimitivePlanner.KEYCODE_ENTER) to "Enter"
                "escape", "esc", "back" -> PrimitivePlanner.global(PrimitivePlanner.GLOBAL_BACK) to "Back"
                "show_desktop", "home", "spotlight", "spotlight_window" -> PrimitivePlanner.global(PrimitivePlanner.GLOBAL_HOME) to "Home"
                "space" -> return text(" ")
                "delete", "backspace" -> PrimitivePlanner.key(67) to "Backspace"
                "tab" -> PrimitivePlanner.key(61) to "Tab"
                "up", "arrowup" -> PrimitivePlanner.key(19) to "Up"
                "down", "arrowdown" -> PrimitivePlanner.key(20) to "Down"
                "left", "arrowleft" -> PrimitivePlanner.key(21) to "Left"
                "right", "arrowright" -> PrimitivePlanner.key(22) to "Right"
                else -> if (name.length == 1) return text(name) else invalid()
            }
        return ScreenCommand.Input(action, detail)
    }

    private fun screen(point: Point): Point {
        require(point.y < display.height)
        return Point(
            (point.x.toLong() * display.screenWidth / display.width).toInt(),
            (point.y.toLong() * display.screenHeight / display.height).toInt(),
        )
    }

    private fun scroll(
        at: Int,
        delta: Double,
        size: Int,
    ): Pair<Int, Int> {
        if (delta == 0.0) return at to at
        val distance = abs(delta).coerceIn(size * 0.1, size * 0.65).roundToInt()
        val low = (at - distance / 2).coerceIn(size / 10, size - size / 10 - distance)
        // Skydive follows the desktop wheel: a negative delta moves down the page, so the finger travels up.
        return if (delta < 0) low + distance to low else low to low + distance
    }

    private fun optionalPoint(
        command: JsonObject,
        base: Point,
    ): Point = if ("x" in command || "y" in command) explicitPoint(command, base) else base

    private fun explicitPoint(
        command: JsonObject,
        base: Point,
    ): Point {
        require("x" in command && "y" in command)
        return point(command, base)
    }

    private fun point(
        command: JsonObject,
        base: Point,
    ) = Point(
        axis(command["x"], base.x, display.width),
        axis(command["y"], base.y, display.videoHeight),
    )

    private fun axis(
        value: JsonElement?,
        previous: Int,
        size: Int,
    ): Int {
        if (value == null) return previous
        val number =
            if (value is JsonObject) {
                require(("absolute" in value) != ("relative" in value))
                value["absolute"]?.number() ?: (previous + value.getValue("relative").number()).coerceIn(0.0, size - 1.0)
            } else {
                value.number()
            }
        require(number >= 0 && number < size)
        return number.roundToInt().coerceAtMost(size - 1)
    }

    private fun JsonElement.number(): Double = (this as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() } ?: invalid()

    private fun invalid(): Nothing = throw IllegalArgumentException("Unsupported or incomplete Skydive gesture")

    private companion object {
        val OTHER_BUTTONS = setOf("right", "middle")

        // The video-only report buttons stay reachable; a phone tap checks for itself.
        val CHORDED = setOf("computer.drag", "computer.scroll", "computer.text", "computer.press", "computer.hotkey")
    }
}
