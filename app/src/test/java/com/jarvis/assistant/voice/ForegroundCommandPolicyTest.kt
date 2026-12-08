package com.jarvis.assistant.voice

import com.jarvis.assistant.command.AssistantCommand
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundCommandPolicyTest {
    @Test
    fun `activity and device actions wait for a foreground screen`() {
        val actions = listOf(
            AssistantCommand.SetAlarm(7, 30),
            AssistantCommand.SetTimer(60),
            AssistantCommand.OpenApp("Maps"),
            AssistantCommand.OpenAppThen("Messages", AssistantCommand.Cancel),
            AssistantCommand.CallContact("Amma"),
            AssistantCommand.CallNumber("123"),
            AssistantCommand.MessageContact("Amma", "Hello"),
            AssistantCommand.Wifi(true),
            AssistantCommand.Bluetooth(false),
            AssistantCommand.Flashlight(true),
            AssistantCommand.Volume(50),
            AssistantCommand.VolumeAdjust(true),
            AssistantCommand.Mute,
            AssistantCommand.Unmute,
            AssistantCommand.ListApps,
            AssistantCommand.OpenSettings("wifi"),
        )

        actions.forEach { assertTrue("$it needs a foreground Activity", ForegroundCommandPolicy.requiresForeground(it)) }
    }

    @Test
    fun `read-only responses and web search do not require a foreground activity`() {
        val actions = listOf(
            AssistantCommand.Battery,
            AssistantCommand.TellTime,
            AssistantCommand.TellDate,
            AssistantCommand.WebSearch("weather today"),
            AssistantCommand.Cancel,
        )

        actions.forEach { assertFalse("$it can be handled without a foreground Activity", ForegroundCommandPolicy.requiresForeground(it)) }
    }
}
