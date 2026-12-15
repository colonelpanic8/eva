package com.colonelpanic.eva.audio.webrtc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MicrophoneLevelTest {
    @Test
    fun `meter handles a direct Android recording buffer without consuming or rewriting audio`() {
        val meter = MicrophoneLevel()
        val audio = ByteBuffer.allocateDirect(960).order(ByteOrder.LITTLE_ENDIAN)
        repeat(240) { audio.putShort(1000).putShort(-1000) }
        audio.order(ByteOrder.BIG_ENDIAN)
        val copy = ByteBuffer.allocate(960).put(audio.duplicate().apply { rewind() }).apply { rewind() }
        meter.observePcm16(audio, 960)
        assertEquals(0.5f, meter.level, 0.001f)
        assertEquals(960, audio.position())
        assertEquals(copy, audio.apply { rewind() })
        val silence = ByteBuffer.allocate(960)
        repeat(40) { meter.observePcm16(silence, 960) }
        assertTrue(meter.level < 0.02f)
        assertTrue(meter.hasSignal)
        meter.reset()
        meter.observePcm16(silence, 960)
        assertFalse(meter.hasSignal)
        assertEquals(0f, meter.level, 0f)
    }
}
