package com.jarvis.assistant.overlay

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.jarvis.assistant.R
import com.jarvis.assistant.command.AssistantCommandRunner
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.voice.ShortcutRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The home-screen fallback for the floating shortcut.
 *
 * The overlay needs a special permission that some users cannot or do not want to grant. This
 * widget offers the same one-tap entry point without any extra permission: it opens FRIDAY, which
 * then starts listening.
 *
 * It is deliberately *not* a second command pipeline: the widget only launches the Activity, so
 * every command still goes through the same parser and executor as Tap & Speak and the overlay.
 */
class FridayWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_friday).apply {
                setOnClickPendingIntent(R.id.widget_friday_symbol, openAndListenIntent(context))
            }
            appWidgetManager.updateAppWidget(id, views)
        }
    }

    companion object {
        /**
         * Brings FRIDAY forward with the microphone starting immediately.
         *
         * `FLAG_ACTIVITY_NEW_TASK` is required from a widget; the Activity checks its own
         * permission state before opening the microphone, so a missing grant is reported rather
         * than silently failing.
         */
        fun openAndListenIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, com.jarvis.assistant.MainActivity::class.java)
                .setAction(ACTION_START_LISTENING)
                .putExtra(EXTRA_START_LISTENING, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        const val ACTION_START_LISTENING = "com.jarvis.assistant.action.START_LISTENING"
        const val EXTRA_START_LISTENING = "start_listening"

        /** Requests a widget refresh (unused for now, kept for future state display). */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, FridayWidgetProvider::class.java),
            )
            if (ids.isEmpty()) return
            val intent = Intent(context, FridayWidgetProvider::class.java)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            context.sendBroadcast(intent)
        }
    }
}
