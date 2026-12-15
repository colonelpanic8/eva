package com.colonelpanic.eva.devicecontrol.skydive

import com.colonelpanic.eva.devicecontrol.portal.PrimitivePlanner
import com.colonelpanic.eva.devicecontrol.proto.Point
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkydiveCommandsTest {
    private val commands = SkydiveCommands(SkydiveDisplay(640, 1152, 1080, 1920))

    private fun parse(body: String) = commands.parse(Json.parseToJsonElement(body).jsonObject)

    private fun input(body: String) = (parse(body) as ScreenCommand.Input).command

    @Test
    fun `drag and long press use the dimensions of the phone portion of the frame`() {
        parse("""{"type":"computer.move","x":{"absolute":160},"y":{"absolute":576}}""")
        assertEquals(
            PrimitivePlanner.swipe(Point(270, 960), Point(270, 960), PrimitivePlanner.LONG_PRESS_MS),
            input("""{"type":"computer.click","button":"right"}"""),
        )
        assertEquals(
            PrimitivePlanner.swipe(Point(270, 960), Point(810, 480), 350),
            input("""{"type":"computer.drag","to":{"x":{"relative":320},"y":{"absolute":288}}}"""),
        )
        assertEquals(PrimitivePlanner.tap(Point(810, 480)), input("""{"type":"computer.click"}"""))
    }

    @Test
    fun `a drag sent as mouse down and move becomes one Android swipe on release`() {
        parse("""{"type":"computer.move","x":320,"y":990}""")
        assertEquals(ScreenCommand.Move, parse("""{"type":"computer.drag"}"""))
        assertEquals(ScreenCommand.Move, parse("""{"type":"computer.move","y":210}"""))
        assertEquals(
            PrimitivePlanner.swipe(Point(540, 1650), Point(540, 350), 350),
            input("""{"type":"computer.release","button":"left"}"""),
        )
        parse("""{"type":"computer.move","y":990}""")
        assertEquals(ScreenCommand.Move, parse("""{"type":"computer.hold","button":"left"}"""))
        parse("""{"type":"computer.move","y":210}""")
        assertEquals(
            PrimitivePlanner.swipe(Point(540, 1650), Point(540, 350), 350),
            input("""{"type":"computer.release","button":"left"}"""),
        )
        parse("""{"type":"computer.drag"}""")
        commands.discardDrag()
        assertEquals(ScreenCommand.Move, parse("""{"type":"computer.release"}"""))
    }

    @Test
    fun `a negative wheel delta moves down the page with an upward swipe that stays away from the edges`() {
        parse("""{"type":"computer.move","x":320,"y":1100}""")
        assertEquals(
            PrimitivePlanner.swipe(Point(540, 1728), Point(540, 1248), 300),
            input("""{"type":"computer.scroll","dy":-288,"dx":0}"""),
        )
        assertEquals(
            PrimitivePlanner.swipe(Point(540, 1248), Point(540, 1728), 300),
            input("""{"type":"computer.scroll","dy":288,"dx":0}"""),
        )
        assertEquals(PrimitivePlanner.global(PrimitivePlanner.GLOBAL_BACK), input("""{"type":"computer.press","key":"escape"}"""))
        assertEquals(PrimitivePlanner.global(PrimitivePlanner.GLOBAL_HOME), input("""{"type":"computer.hotkey","name":"show_desktop"}"""))
        assertEquals(PrimitivePlanner.inputCommand(" + %", false), input("""{"type":"computer.text","text":" + %"}"""))
    }

    @Test
    fun `a held modifier never turns a chord into a bare key`() {
        assertEquals(ScreenCommand.Move, parse("""{"type":"computer.hold","key":"cmd"}"""))
        assertEquals(listOf("cmd"), commands.heldModifiers)
        for (chord in listOf(
            """{"type":"computer.press","key":"a"}""",
            """{"type":"computer.text","text":"a"}""",
            """{"type":"computer.click","x":100,"y":100}""",
        )) {
            assertTrue(chord, runCatching { parse(chord) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(ScreenCommand.Blocked, parse("""{"type":"computer.click","x":480,"y":1200}"""))
        assertEquals(ScreenCommand.Move, parse("""{"type":"computer.release","key":"cmd"}"""))
        assertEquals(PrimitivePlanner.inputCommand("a", false), input("""{"type":"computer.press","key":"a"}"""))
        assertTrue(runCatching { parse("""{"type":"computer.hotkey","keys":["cmd","a"]}""") }.isFailure)
        assertEquals(ScreenCommand.Move, parse("""{"type":"computer.release"}"""))
    }

    @Test
    fun `ink accepts mixed point encodings and anchors relative coordinates to the preceding point`() {
        val stroke =
            parse("""{"type":"computer.ink","tool":"pen2","points":["120,240",["+40","+80"],{"x":{"relative":20},"y":320}]}""")
                as ScreenCommand.Draw
        val mark = stroke.ink as SkydiveInk.Mark
        assertEquals(listOf(InkPoint(120f, 240f), InkPoint(160f, 320f), InkPoint(180f, 320f)), mark.points)
        assertEquals(SkydiveInk.Clear, (parse("""{"type":"annotations.clear"}""") as ScreenCommand.Draw).ink)
        assertTrue(runCatching { parse("""{"type":"computer.ink","tool":"pen2","points":["+40,+80"]}""") }.isFailure)
    }

    @Test
    fun `the video only bar is never mapped to a physical tap or drag`() {
        assertEquals(ScreenCommand.Done, parse("""{"type":"computer.click","x":160,"y":1200}"""))
        assertEquals(ScreenCommand.Blocked, parse("""{"type":"computer.click","x":480,"y":1200}"""))
        for (json in listOf(
            """{"type":"computer.drag","x":40,"y":100}""",
            """{"type":"computer.scroll","dy":75}""",
            """{"type":"computer.click","x":320,"y":1200}""",
            """{"type":"computer.click","x":641,"y":42}""",
            """{"type":"computer.click","x":2}""",
            """{"type":"computer.click","button":false}""",
            """{"type":"computer.press","key":"a","modifiers":["ctrl"]}""",
            """{"type":"computer.move","x":{"relative":15,"absolute":33}}""",
        )) {
            assertTrue(json, runCatching { parse(json) }.isFailure)
        }
    }
}
