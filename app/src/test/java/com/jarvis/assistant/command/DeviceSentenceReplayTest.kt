package com.jarvis.assistant.command

import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Replays a sentence that failed on the vivo device, with the device's own clock and zone
 * (23:17 Asia/Calcutta). Kept as an executable regression check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceSentenceReplayTest {
    @Test
    fun `sentence typed at 23-17 on the device creates a reminder`() {
        val zone = ZoneId.of("Asia/Calcutta")
        val now = LocalDateTime.of(2026, 12, 12, 23, 17).atZone(zone).toInstant().toEpochMilli()
        val parser = CommandParser(clock = { now }, timeZone = { TimeZone.getTimeZone(zone) })
        val result = parser.parse("remind me at 11:55 PM about TCS exam")
        assertTrue("REPLAY_RESULT: $result", result is CommandParseResult.Action)
    }
}
