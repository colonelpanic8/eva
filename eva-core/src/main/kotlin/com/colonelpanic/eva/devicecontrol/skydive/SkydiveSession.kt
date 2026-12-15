package com.colonelpanic.eva.devicecontrol.skydive

import com.colonelpanic.eva.devicecontrol.portal.PortalCommand
import kotlinx.coroutines.channels.ReceiveChannel

/** One fixed mapping for a session. Rotation or folding requires a new offer and cursor. */
data class SkydiveDisplay(
    val width: Int,
    val height: Int,
    val screenWidth: Int,
    val screenHeight: Int,
) {
    init {
        require(width > 0 && height > 0 && screenWidth > 0 && screenHeight > 0)
    }
}

fun interface SkydiveSignaler {
    suspend fun answer(
        offer: String,
        goal: String,
        display: SkydiveDisplay,
    ): String
}

/** A live screen session. No assistant conversation or access to EVA's other capabilities. */
interface SkydiveSession {
    val backend: String
    val events: ReceiveChannel<String>

    /** Why the user cannot be heard, or null while the microphone is streaming. */
    val microphoneProblem: String? get() = "This session has no microphone."

    /** A locally observed problem delivering the screen or microphone to the service. */
    val streamProblem: String? get() = null

    /** Null pauses commands until the target app is visible and has supplied a frame. */
    val visibleSinceMillis: Long? get() = 0L

    /** Text can still be delivered in EVA when the overlay is unavailable. */
    val overlayProblem: String? get() = "EVA is open".takeIf { visibleSinceMillis == null }

    /** Service labels are independent of positioned ink and never go in the journal. */
    suspend fun showLabel(text: String?) {}

    /** A local stop notice must outlive the drawing window. */
    suspend fun showStopReason(reason: String) {}

    /** A pointer action needs an image captured after the previous input was delivered. */
    val frameAfterInput: Boolean get() = true

    /** Returns why nothing was drawn, or null once the mark is on screen. */
    suspend fun draw(ink: SkydiveInk): String? = "Drawing is unavailable."

    suspend fun connect(goal: String): SkydiveDisplay

    suspend fun stream()

    fun send(event: String): Boolean

    fun moveCursor(
        x: Int,
        y: Int,
    )

    suspend fun perform(command: PortalCommand)

    suspend fun close()
}

/** Only locally authored, displayable explanations cross the receipt boundary. */
open class SkydiveFailure(
    message: String,
) : Exception(message)

/** Refuses one command. The locally authored [reason] is shown in the receipt. */
class SkydiveRejected(
    val reason: String,
) : IllegalArgumentException(reason)

class SkydiveDisconnected : SkydiveFailure("Skydive disconnected before reporting a result.")
