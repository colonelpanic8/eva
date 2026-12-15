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

    val videoHeight get() = height + BAR_HEIGHT

    companion object {
        const val BAR_HEIGHT = 96
        const val BUTTON_INSET = 12
    }
}

fun interface SkydiveSignaler {
    suspend fun answer(
        offer: String,
        goal: String,
        display: SkydiveDisplay,
    ): String
}

/** No microphone, assistant conversation, or access to EVA's other capabilities. */
interface SkydiveSession {
    val backend: String
    val events: ReceiveChannel<String>

    /** Null pauses commands until the target app is visible and has supplied a frame. */
    val visibleSinceMillis: Long? get() = 0L

    /** A pointer action needs an image captured after the previous input was delivered. */
    val frameAfterInput: Boolean get() = true

    suspend fun draw(ink: SkydiveInk): Boolean = false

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

class SkydiveDisconnected : SkydiveFailure("Skydive disconnected before reporting a result.")
