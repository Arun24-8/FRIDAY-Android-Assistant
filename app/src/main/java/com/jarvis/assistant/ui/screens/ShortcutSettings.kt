package com.jarvis.assistant.ui.screens

import com.jarvis.assistant.voice.SpeakerVerifier

/**
 * Everything the Floating FRIDAY Shortcut settings section needs to render.
 *
 * Passing one immutable snapshot (rather than a service reference) keeps the UI free of Android
 * service objects and makes every value testable.
 */
data class FloatingShortcutSettings(
    /** The user's stored preference: should the shortcut be running? */
    val enabled: Boolean = false,
    /** Whether Android has granted `SYSTEM_ALERT_WINDOW`. */
    val overlayGranted: Boolean = false,
    /** Whether Android allows FRIDAY to post notifications (required for the service notice). */
    val notificationsGranted: Boolean = false,
    /** Whether a shortcut service instance is currently alive in this process. */
    val serviceRunning: Boolean = false,
    /** Human-readable service state, e.g. "Running", "Stopped", "Permission required". */
    val serviceStatus: String = "Not started",
    /** Whether the device is exempt from battery optimisation, when Android reports it. */
    val batteryUnrestricted: Boolean = false,
    /** True when this device is a vivo/iQOO build with known aggressive background limits. */
    val aggressiveBatteryManager: Boolean = false,
)

/** Settings snapshot for the reminder sound section. */
data class ReminderSoundSettings(
    /** Name of the currently chosen sound. */
    val currentName: String = "Device default alarm",
    /** "default", "system" or "file". */
    val kind: String = "default",
    /** True while a preview is playing. */
    val previewing: Boolean = false,
    /** A one-line result or explanation, e.g. a refused file. */
    val message: String? = null,
)

/**
 * State for the on-device wake-word recording test.
 *
 * The test is the only honest way to answer "does FRIDAY recognise my accent?" without claiming
 * it: it records the user's own voice, runs the packaged spotter, and reports per-sample results.
 */
data class VoiceTestSettings(
    val running: Boolean = false,
    /** 0..total samples captured so far. */
    val samplesCaptured: Int = 0,
    val totalSamples: Int = 3,
    /** Microphone level 0..1 for the live meter. */
    val level: Float = 0f,
    /** Prompt shown to the user during the test. */
    val prompt: String = "Say FRIDAY three times, naturally.",
    /** Completed results, one per recorded sample. */
    val results: List<VoiceTestResult> = emptyList(),
)

/** Outcome of one recorded pronunciation. */
data class VoiceTestResult(
    val sample: Int,
    val detected: Boolean,
    /** Which pronunciation spelling matched, or null when nothing fired. */
    val variant: String?,
    /** Seconds from the start of the sample to the match. */
    val latencySeconds: Float?,
    /** Highest level seen while listening, 0..1. Separates "silent" from "misheard". */
    val peakLevel: Float = 0f,
    /** True when the microphone returned no audio at all (a hardware/permission problem). */
    val microphoneFailed: Boolean = false,
)

/**
 * State of the owner voice enrolment flow.
 *
 * Enrolment is explicit: the user presses a button, speaks the requested number of samples, and
 * is told the outcome. It is never started automatically and never reuses a wake-word detection
 * as a voice sample.
 */
data class VoiceEnrolment(
    /** True once this recorder has been started at least once. */
    val started: Boolean = false,
    val running: Boolean = false,
    /** 0..[SpeakerVerifier.MIN_SAMPLES] usable samples captured so far. */
    val samplesCaptured: Int = 0,
    /** Microphone level 0..1 for the live meter. */
    val level: Float = 0f,
    /** Instruction shown while enrolling. */
    val prompt: String = "Record three short samples of your voice.",
    /** Result or refusal message shown when enrolment ends. */
    val status: String? = null,
    /** True when [status] describes a failure, so the UI can colour it as one. */
    val failed: Boolean = false,
) {
    val totalSamples: Int get() = SpeakerVerifier.MIN_SAMPLES
}

/** Explains where the floating shortcut can and cannot appear, per Android's own rules. */
object OverlayLimitations {
    val points: List<String> = listOf(
        "Android hides overlays on the lock screen and over any secure window (banking apps, " +
            "password fields, DRM video), and FRIDAY does not try to work around that.",
        "Permission dialogs and the notification shade are system windows drawn above overlays.",
        "Some apps opt out of overlays (for example while recording audio), and the shortcut " +
            "will not appear over them.",
        "Some phone makers stop background services to save power. If the shortcut disappears, " +
            "allow FRIDAY to run in the background in the phone's own battery settings.",
    )
}
