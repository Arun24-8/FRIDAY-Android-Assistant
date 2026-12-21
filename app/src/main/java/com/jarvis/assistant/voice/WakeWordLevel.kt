package com.jarvis.assistant.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The live microphone level of the background wake-word capture loop, as the UI sees it.
 *
 * The wake-word service owns the microphone most of the time - the app is closed, the user is in
 * another app - so without this the blue waiting orb would have nothing to react to. The level
 * is a smoothed RMS of the *actual* capture blocks the keyword spotter is decoding; nothing extra
 * is recorded, and no audio leaves the process.
 *
 * Written only by [WakeWordService], read only by the orb and the status line. It is a plain
 * state flow with no listeners attached, so an app that never observes it costs nothing.
 */
object WakeWordLevel {
    private val mutable = MutableStateFlow(0f)
    val state: StateFlow<Float> = mutable.asStateFlow()

    /** Called roughly twice a second from the capture loop; writes are idempotent enough. */
    fun update(level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        // Ignore sub-percent jitter: the orb breathes on its own, and a level that flickers
        // between 0.001 and 0.002 would only burn frames.
        if (kotlin.math.abs(clamped - mutable.value) > 0.01f) mutable.value = clamped
    }

    fun reset() {
        mutable.value = 0f
    }
}

/**
 * A fixed-duration rolling window of the most recent audio blocks.
 *
 * The wake-word spotter reports that FRIDAY was said, but the *audio* of that utterance has
 * already passed through the stream. This keeps the last few seconds in memory so the owner
 * check can look at the same speech - no second microphone session, no extra capture.
 *
 * Memory: three seconds of 16 kHz mono float is about 190 KB, and it is only allocated while the
 * owner check is enabled.
 */
internal class AudioRing(seconds: Int, sampleRate: Int) {
    private val duration = seconds.coerceAtLeast(1)
    private val capacity = duration * sampleRate
    private val data = FloatArray(capacity)
    private var writeIndex = 0
    private var filled = 0

    @Synchronized
    fun add(samples: FloatArray) {
        for (sample in samples) {
            data[writeIndex] = sample
            writeIndex = (writeIndex + 1) % capacity
        }
        filled = minOf(capacity, filled + samples.size)
    }

    /** The window in chronological order, or null when less than a third of it was captured. */
    @Synchronized
    fun toFloatArray(): FloatArray? {
        if (filled < capacity / 3) return null
        val result = FloatArray(filled)
        val start = (writeIndex - filled + capacity) % capacity
        for (i in 0 until filled) {
            result[i] = data[(start + i) % capacity]
        }
        return result
    }
}
