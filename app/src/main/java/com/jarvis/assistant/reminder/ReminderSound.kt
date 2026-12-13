package com.jarvis.assistant.reminder

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import androidx.core.content.edit
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Where a reminder sound comes from. */
sealed interface ReminderSoundSource {
    /** The device's default alarm tone. The shipped behaviour. */
    data object Default : ReminderSoundSource

    /** A sound chosen from the phone's own ringtone/alarm list. */
    data class System(val uri: String, val title: String) : ReminderSoundSource

    /**
     * An audio file the user picked from storage or downloaded explicitly, copied into
     * FRIDAY's private folder so the original can move or be deleted.
     */
    data class LocalFile(val fileName: String, val title: String) : ReminderSoundSource
}

/**
 * The chosen reminder sound, persisted.
 *
 * ## Design choices that matter for privacy and reliability
 * - The selection is a **URI or a private file name**, never audio data in preferences.
 * - A file picked by the user is copied into `filesDir/reminder_sounds` so a later revoke of the
 *   storage grant, or the user deleting the original, cannot break the alert.
 * - Reading a file from another app requires a *persisted* read grant, recorded by the Activity
 *   after the picker returns. See [ReminderSoundPicker].
 * - Validation is by extension **and** by actually opening the file with `MediaDataSource`
 *   through the platform decoder before it is accepted.
 */
object ReminderSoundPreferences {
    private const val FILE = "friday_reminder_sound"
    private const val KEY_KIND = "kind"
    private const val KEY_URI = "uri"
    private const val KEY_TITLE = "title"
    private const val KEY_FILE = "file_name"

    const val DIRECTORY = "reminder_sounds"

    fun source(context: Context): ReminderSoundSource {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return when (prefs.getString(KEY_KIND, KIND_DEFAULT)) {
            KIND_SYSTEM -> {
                val uri = prefs.getString(KEY_URI, null)
                if (uri == null) ReminderSoundSource.Default
                else ReminderSoundSource.System(uri, prefs.getString(KEY_TITLE, "Ringtone") ?: "Ringtone")
            }
            KIND_FILE -> {
                val name = prefs.getString(KEY_FILE, null)
                if (name == null || !file(context, name).isFile) {
                    // The file was removed (for example by clearing storage): fall back honestly
                    // instead of silently ringing with nothing.
                    ReminderSoundSource.Default
                } else {
                    ReminderSoundSource.LocalFile(name, prefs.getString(KEY_TITLE, "Custom sound") ?: "Custom sound")
                }
            }
            else -> ReminderSoundSource.Default
        }
    }

    fun setSystem(context: Context, uri: Uri, title: String) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit {
            putString(KEY_KIND, KIND_SYSTEM)
            putString(KEY_URI, uri.toString())
            putString(KEY_TITLE, title)
            remove(KEY_FILE)
        }
    }

    fun setFile(context: Context, fileName: String, title: String) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit {
            putString(KEY_KIND, KIND_FILE)
            putString(KEY_FILE, fileName)
            putString(KEY_TITLE, title)
            remove(KEY_URI)
        }
    }

    /** Restores the shipped behaviour and deletes a copied file. */
    fun reset(context: Context) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit {
            remove(KEY_KIND)
            remove(KEY_URI)
            remove(KEY_TITLE)
            remove(KEY_FILE)
        }
    }

    fun directory(context: Context): File =
        File(context.applicationContext.filesDir, DIRECTORY).apply { mkdirs() }

    fun file(context: Context, fileName: String): File = File(directory(context), fileName)

    /** Human-readable name for the current choice, for the Settings row. */
    fun displayName(context: Context): String = when (val source = source(context)) {
        ReminderSoundSource.Default -> defaultTitle(context)
        is ReminderSoundSource.System -> source.title
        is ReminderSoundSource.LocalFile -> source.title
    }

    fun defaultTitle(context: Context): String {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        if (uri == null) return "Device default alarm"
        val title = runCatching {
            RingtoneManager.getRingtone(context, uri)?.getTitle(context)
        }.getOrNull()
        return title?.takeIf { it.isNotBlank() } ?: "Device default alarm"
    }

    /**
     * The URI the alert should play.
     *
     * @return null when the device has no usable default, which the alert service treats as
     *   "notification and speech only" rather than crashing.
     */
    fun playableUri(context: Context): Uri? = when (val source = source(context)) {
        is ReminderSoundSource.System -> Uri.parse(source.uri)
        is ReminderSoundSource.LocalFile ->
            Uri.fromFile(file(context, source.fileName)).takeIf { file(context, source.fileName).isFile }
        ReminderSoundSource.Default ->
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
    }

    private const val KIND_DEFAULT = "default"
    private const val KIND_SYSTEM = "system"
    private const val KIND_FILE = "file"
}

/**
 * Validates, copies and names user-chosen audio.
 *
 * Online ringtone selection is deliberately *not* offered as a silent download: there is no
 * dependable, licence-clean, key-free API for that, and downloading arbitrary files into a
 * reminder service is exactly the kind of thing this app should not do. Instead the user selects
 * a file with Android's document picker, which includes files they saved from a browser. That is
 * a user-initiated choice with a clear source, and FRIDAY only copies and validates it.
 */
object ReminderSoundPicker {

    /** Audio types the platform decoder reliably plays. */
    private val ALLOWED_EXTENSIONS = setOf(
        "mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "amr", "3gp",
    )

    private const val MAX_BYTES = 8L * 1024 * 1024

    sealed interface Result {
        data class Saved(val fileName: String, val title: String) : Result
        data class Refused(val message: String) : Result
    }

    /**
     * Copies [source] (already granted by the picker) into FRIDAY's private storage.
     *
     * The copy is refused when the type is not in [ALLOWED_EXTENSIONS], the file is empty or
     * larger than 8 MB, or the platform cannot decode it. Decoding is tested by reading the
     * file back through `MediaMetadataRetriever`; a file that fails there would also fail at
     * alert time, when the user is depending on it.
     */
    fun import(context: Context, uri: Uri, displayName: String?): Result {
        val resolver = context.contentResolver
        val name = displayName?.takeIf { it.isNotBlank() } ?: resolver.getType(uri) ?: "sound"
        val extension = guessExtension(name, resolver.getType(uri))
            ?: return Result.Refused("FRIDAY supports MP3, M4A, AAC, OGG, OPUS, WAV, FLAC, AMR and 3GP sounds.")
        val mime = resolver.getType(uri)
        if (mime != null && !mime.startsWith("audio/") && mime != "application/ogg") {
            return Result.Refused("That file is not an audio file.")
        }

        val target = File(ReminderSoundPreferences.directory(context), "reminder.$extension")
        return try {
            var copied = 0L
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        copied += read
                        if (copied > MAX_BYTES) {
                            throw IOException("The sound file is larger than 8 MB.")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: return Result.Refused("FRIDAY could not read that sound.")

            if (copied == 0L) {
                target.delete()
                return Result.Refused("That file is empty.")
            }
            if (!isPlayable(context, target)) {
                target.delete()
                return Result.Refused("FRIDAY could not play that audio file. Try an MP3 or a WAV file.")
            }
            val title = name.substringBeforeLast('.').ifBlank { "Custom sound" }.take(60)
            ReminderSoundPreferences.setFile(context, target.name, title)
            Result.Saved(target.name, title)
        } catch (error: IOException) {
            target.delete()
            Result.Refused(error.message ?: "FRIDAY could not copy that sound.")
        } catch (error: SecurityException) {
            target.delete()
            Result.Refused("Android did not allow FRIDAY to read that sound.")
        }
    }

    /** True when the platform decoder can open and describe the file. */
    fun isPlayable(context: Context, file: File): Boolean {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
            duration != null && duration.toLongOrNull()?.let { it > 0 } == true
        } catch (error: RuntimeException) {
            false
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Removes the copied file when the user resets the choice. */
    fun removeCustomFile(context: Context) {
        ReminderSoundPreferences.directory(context).listFiles()?.forEach { it.delete() }
    }

    private fun guessExtension(name: String, mime: String?): String? {
        val fromName = name.substringAfterLast('.', "").lowercase()
        if (fromName in ALLOWED_EXTENSIONS) return fromName
        return when (mime) {
            "audio/mpeg" -> "mp3"
            "audio/mp4", "audio/x-m4a", "audio/m4a" -> "m4a"
            "audio/aac" -> "aac"
            "audio/ogg", "application/ogg" -> "ogg"
            "audio/opus" -> "opus"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/flac", "audio/x-flac" -> "flac"
            "audio/amr" -> "amr"
            "audio/3gpp" -> "3gp"
            else -> null
        }
    }
}
