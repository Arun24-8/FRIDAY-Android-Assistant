package com.jarvis.assistant.voice

import android.content.Context
import androidx.core.content.edit

/**
 * Wake-word sensitivity, mapped onto sherpa-onnx's `keywordsThreshold`.
 *
 * Lower threshold = easier to trigger. The range is deliberately narrow and documented:
 * below [MOST_SENSITIVE] ordinary speech starts producing false activations, and above
 * [LEAST_SENSITIVE] natural pronunciation variants stop working at all. This slider does not
 * "add accent support"; it only trades false negatives against false activations within the
 * limits of the packaged acoustic model.
 */
enum class WakeWordSensitivity(val label: String, val threshold: Float, val description: String) {
    STRICT(
        label = "STRICT",
        threshold = 0.32f,
        description = "Fewest false activations. Clear, deliberate pronunciation needed.",
    ),
    BALANCED(
        label = "BALANCED",
        threshold = 0.25f,
        description = "The default. Matches the original device-tested setting.",
    ),
    MOST_SENSITIVE(
        label = "MOST SENSITIVE",
        threshold = 0.20f,
        description = "Best for quieter or differently accented speech; may trigger on similar words.",
    );

    companion object {
        fun fromThreshold(threshold: Float): WakeWordSensitivity =
            entries.minByOrNull { kotlin.math.abs(it.threshold - threshold) } ?: BALANCED
    }
}

object WakeWordSensitivityStore {
    private const val PREFERENCES = "friday_wake_word"
    private const val KEY_THRESHOLD = "keywords_threshold"

    fun sensitivity(context: Context): WakeWordSensitivity = WakeWordSensitivity.fromThreshold(
        context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getFloat(KEY_THRESHOLD, WakeWordSensitivity.BALANCED.threshold),
    )

    fun setSensitivity(context: Context, sensitivity: WakeWordSensitivity) {
        context.applicationContext
            .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit { putFloat(KEY_THRESHOLD, sensitivity.threshold) }
    }
}
