package com.jarvis.assistant

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.alarm.FridayAlarmManager
import com.jarvis.assistant.command.AndroidActionExecutor
import com.jarvis.assistant.command.AssistantCommand
import com.jarvis.assistant.command.CommandOutcome
import com.jarvis.assistant.command.CommandProcessor
import com.jarvis.assistant.command.PendingCommand
import com.jarvis.assistant.data.local.JarvisDatabaseFactory
import com.jarvis.assistant.data.retention.ConversationHistoryCleanupWorker
import com.jarvis.assistant.data.repository.ConversationRepository
import com.jarvis.assistant.data.repository.LocalResponseProvider
import com.jarvis.assistant.model.ConversationType
import com.jarvis.assistant.search.DuckDuckGoSearchClient
import com.jarvis.assistant.reminder.ReminderManager
import com.jarvis.assistant.ui.screens.HomeScreen
import com.jarvis.assistant.ui.theme.Cyan
import com.jarvis.assistant.ui.theme.JarvisTheme
import com.jarvis.assistant.ui.theme.Muted
import com.jarvis.assistant.ui.theme.Panel
import com.jarvis.assistant.ui.viewmodel.JarvisViewModel
import com.jarvis.assistant.ui.viewmodel.JarvisViewModelFactory
import com.jarvis.assistant.overlay.FridayWidgetProvider
import com.jarvis.assistant.update.ApkUpdateInstaller
import com.jarvis.assistant.update.DownloadProgress
import com.jarvis.assistant.update.GitHubReleaseClient
import com.jarvis.assistant.update.ReleaseMetadata
import com.jarvis.assistant.update.UpdateCheckWorker
import com.jarvis.assistant.update.UpdatePromptPolicy
import com.jarvis.assistant.voice.PendingVoiceCommandStore
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private var updateDialog by mutableStateOf<UpdateDialogState?>(null)
    private var updateFlowJob: Job? = null
    private val installedVersionName: String
        get() = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    private val database by lazy { JarvisDatabaseFactory.create(applicationContext) }
    private val conversationRepository by lazy {
        ConversationRepository(database.conversationDao())
    }
    private val reminderManager by lazy {
        ReminderManager.create(applicationContext, database.reminderDao())
    }

    private val commandProcessor = CommandProcessor(LocalResponseProvider())

    private val viewModel: JarvisViewModel by viewModels {
        JarvisViewModelFactory(
            context = applicationContext,
            repository = conversationRepository,
            commandProcessor = commandProcessor,
            webSearchClient = DuckDuckGoSearchClient(),
            reminderManager = reminderManager,
        )
    }

    private val actionExecutor = AndroidActionExecutor()
    private var waitingCommand: PendingCommand? = null
    private var requestedPermission: String? = null
    private var pendingCommandReceiverRegistered = false
    private val pendingCommandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == PendingVoiceCommandStore.ACTION_AVAILABLE) {
                resumePendingVoiceCommand()
            }
        }
    }

    /** Result of a runtime-permission request for an action (calls, contacts, direct SMS). */
    private val actionPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pending = waitingCommand
        val asked = requestedPermission
        waitingCommand = null
        requestedPermission = null
        if (pending == null) return@registerForActivityResult
        val command = pending.command
        val outcome = if (granted) {
            actionExecutor.execute(this, command)
        } else if (command is AssistantCommand.CallContact &&
            asked == Manifest.permission.CALL_PHONE
        ) {
            // Phone permission refused: still open the dialer pre-filled for the contact.
            actionExecutor.openDialerFor(this, command.name)
        } else {
            CommandOutcome.Failed(commandProcessor.missingPermissionMessage(command))
        }
        viewModel.completeAction(pending, outcome)
    }

    private val installConfirmation = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val preferences = getSharedPreferences(INSTALL_PREFERENCES, MODE_PRIVATE)
        val pendingVersion = preferences.getLong(PENDING_INSTALL_VERSION, -1L)
        if (pendingVersion < 0L) return@registerForActivityResult
        val installedVersion = PackageInfoCompat.getLongVersionCode(
            packageManager.getPackageInfo(packageName, 0),
        )
        preferences.edit { remove(PENDING_INSTALL_VERSION) }
        updateDialog = if (installedVersion >= pendingVersion) {
            UpdateDialogState.Message(
                "UPDATE COMPLETE",
                "FRIDAY ${installedVersionName} is installed. Your conversation history and settings are preserved.",
            )
        } else {
            UpdateDialogState.Message(
                if (result.resultCode == Activity.RESULT_CANCELED) {
                    "INSTALLATION CANCELLED"
                } else {
                    "INSTALLATION NOT COMPLETED"
                },
                "FRIDAY was not updated. You can try the update again from Settings.",
            )
        }
    }

    /** Asks for the permission an action needs; the result handler then executes the action. */
    private fun requestPermission(command: PendingCommand, permission: String) {
        waitingCommand = command
        requestedPermission = permission
        actionPermission.launch(permission)
    }

    /**
     * Deletes every alarm in FRIDAY's own registry, then reports exactly what Android accepted.
     * Alarms created by the user or by other apps are never part of the registry, so they are
     * never touched.
     */
    private fun deleteAllFridayAlarms(pending: PendingCommand) {
        lifecycleScope.launch {
            val outcome = try {
                val result = withContext(Dispatchers.IO) {
                    FridayAlarmManager(applicationContext, database.fridayAlarmDao())
                        .deleteAll(this@MainActivity)
                }
                when {
                    result.attempted == 0 ->
                        CommandOutcome.Completed("You have no FRIDAY alarms to delete.")
                    result.complete ->
                        CommandOutcome.Completed("Deleted all ${result.deleted} FRIDAY alarms.")
                    result.deleted == 0 ->
                        CommandOutcome.Failed(
                            "Android did not accept the alarm deletion, so no alarms were removed.",
                        )
                    else -> CommandOutcome.Failed(
                        "Android accepted ${result.deleted} of ${result.attempted} deletions. " +
                            "Check the Clock app for the rest.",
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Could not delete FRIDAY alarms.", error)
                CommandOutcome.Failed("FRIDAY could not delete the alarms. Nothing was reported as deleted.")
            }
            viewModel.completeAction(pending, outcome)
        }
    }

    /** Deletes the single exact FRIDAY alarm, or explains why it cannot be matched. */
    private fun cancelFridayAlarm(pending: PendingCommand, hour: Int, minute: Int) {
        lifecycleScope.launch {
            val outcome = try {
                val manager = FridayAlarmManager(applicationContext, database.fridayAlarmDao())
                val matches = withContext(Dispatchers.IO) { manager.findExact(hour, minute) }
                val label = FridayAlarmManager.format(hour, minute)
                when (matches.size) {
                    0 -> CommandOutcome.Failed("I couldn't find a FRIDAY alarm set for $label.")
                    1 -> {
                        val deleted = withContext(Dispatchers.IO) {
                            manager.deleteAlarm(this@MainActivity, matches.single())
                        }
                        if (deleted) {
                            CommandOutcome.Completed("Android deleted your $label FRIDAY alarm.")
                        } else {
                            CommandOutcome.Failed(
                                "Android could not delete the $label alarm. Open the Clock app to remove it.",
                            )
                        }
                    }
                    else -> CommandOutcome.Failed(
                        "There are ${matches.size} FRIDAY alarms at $label. " +
                            "Say “delete all my alarms” or remove the one you mean in the Clock app.",
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Could not delete a FRIDAY alarm.", error)
                CommandOutcome.Failed("FRIDAY could not delete that alarm.")
            }
            viewModel.completeAction(pending, outcome)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val activity = this
        UpdateCheckWorker.schedule(applicationContext)
        ConversationHistoryCleanupWorker.schedule(applicationContext)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                conversationRepository.deleteExpiredConversations(System.currentTimeMillis())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("FridayHistoryCleanup", "Startup conversation cleanup failed.", error)
                withContext(Dispatchers.Main) {
                    viewModel.addNotice("Conversation cleanup could not finish. FRIDAY will retry later.")
                }
            }
            try {
                reminderManager.reconcilePendingReminders()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("FridayReminder", "Startup reminder recovery failed.", error)
                withContext(Dispatchers.Main) {
                    viewModel.addNotice("Some reminders could not be rescheduled. Check FRIDAY again later.")
                }
            }
        }
        setContent {
            JarvisTheme {
                val pendingAction by viewModel.pendingAction.collectAsState()
                var confirmCommand by remember { mutableStateOf<PendingCommand?>(null) }

                fun run(pending: PendingCommand) {
                    val command = pending.command
                    // Alarm deletion needs an Activity (it launches Clock intents) and is
                    // asynchronous, so it is handled before the synchronous executor path.
                    if (command is AssistantCommand.DeleteAllFridayAlarms) {
                        deleteAllFridayAlarms(pending)
                        return
                    }
                    if (command is AssistantCommand.CancelFridayAlarm) {
                        cancelFridayAlarm(pending, command.hour, command.minute)
                        return
                    }
                    val permission = commandProcessor.permissionFor(command)
                    if (permission != null && !commandProcessor.hasPermission(activity, command)) {
                        requestPermission(pending, permission)
                        return
                    }
                    val second = commandProcessor.secondPermissionFor(command)
                    if (second != null && !commandProcessor.hasPermission(activity, command, second)) {
                        requestPermission(pending, second)
                        return
                    }
                    val outcome = actionExecutor.execute(activity, command)
                    viewModel.completeAction(pending, outcome)
                }

                LaunchedEffect(pendingAction?.id) {
                    val pending = pendingAction ?: return@LaunchedEffect
                    // Claim atomically before launching: no recomposition can run it twice.
                    val action = viewModel.claimPendingAction(pending.id) ?: return@LaunchedEffect
                    if (commandProcessor.needsConfirmation(action.command)) {
                        confirmCommand = action
                    } else {
                        run(action)
                    }
                }

                confirmCommand?.let { pending ->
                    val command = pending.command
                    AlertDialog(
                        onDismissRequest = { confirmCommand = null },
                        title = { Text("Confirm action") },
                        text = { Text(commandProcessor.confirmationPrompt(command)) },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmCommand = null
                                run(pending)
                            }) { Text("Continue", color = Cyan) }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                confirmCommand = null
                                viewModel.completeAction(
                                    pending,
                                    CommandOutcome.Failed("Cancelled. Nothing was changed."),
                                )
                            }) { Text("Cancel") }
                        },
                        containerColor = Panel,
                        titleContentColor = Color.White,
                        textContentColor = Muted,
                    )
                }
                updateDialog?.let { state ->
                    BackHandler { dismissUpdateDialog(state) }
                    FridayUpdateDialog(
                        state = state,
                        installedVersion = installedVersionName,
                        onDismiss = { dismissUpdateDialog(state) },
                        onUpdateNow = { release -> downloadAndInstall(release) },
                    )
                }
                HomeScreen(
                    viewModel = viewModel,
                    appVersion = installedVersionName,
                    onCheckUpdates = { checkForUpdates(manual = true) },
                )
            }
        }
        checkForUpdates(manual = false)
        showPendingInstallResult()
        handleReminderDeepLink(intent)
        handleStartListeningIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (!pendingCommandReceiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                pendingCommandReceiver,
                IntentFilter(PendingVoiceCommandStore.ACTION_AVAILABLE),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            pendingCommandReceiverRegistered = true
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshWakeWordRequested()
        resumePendingVoiceCommand()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleReminderDeepLink(intent)
        handleStartListeningIntent(intent)
        resumePendingVoiceCommand()
    }

    /**
     * The home-screen widget asks FRIDAY to listen immediately.
     *
     * The permission check happens here, in the Activity, so a missing grant is reported instead
     * of silently doing nothing. The microphone is started through the ViewModel, so this uses
     * the same recognizer and the same command pipeline as the orb.
     */
    private fun handleStartListeningIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(FridayWidgetProvider.EXTRA_START_LISTENING, false) != true) return
        intent.removeExtra(FridayWidgetProvider.EXTRA_START_LISTENING)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            viewModel.addNotice("Allow microphone access to speak to FRIDAY from the shortcut.")
            return
        }
        viewModel.startListening()
    }

    /** A tap on a reminder notification opens the Reminders screen instead of the home view. */
    private fun handleReminderDeepLink(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_REMINDERS, false) == true) {
            viewModel.requestOpenReminders()
            intent.removeExtra(EXTRA_OPEN_REMINDERS)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            viewModel.refreshWakeWordRequested()
            resumePendingVoiceCommand()
        }
    }

    override fun onStop() {
        if (pendingCommandReceiverRegistered) {
            unregisterReceiver(pendingCommandReceiver)
            pendingCommandReceiverRegistered = false
        }
        super.onStop()
    }

    private fun resumePendingVoiceCommand() {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard.isDeviceLocked || keyguard.isKeyguardLocked) return
        try {
            val command = PendingVoiceCommandStore.consume(this) ?: return
            getSystemService(NotificationManager::class.java)
                .cancel(PendingVoiceCommandStore.NOTIFICATION_ID)
            viewModel.submitText(command, ConversationType.WAKE_WORD)
        } catch (error: IOException) {
            Log.e(TAG, "Could not safely resume a pending voice command.", error)
            viewModel.addNotice(error.message ?: "FRIDAY could not safely resume the pending operation.")
        }
    }

    private fun showPendingInstallResult() {
        val preferences = getSharedPreferences(INSTALL_PREFERENCES, MODE_PRIVATE)
        val pendingVersion = preferences.getLong(PENDING_INSTALL_VERSION, -1L)
        if (pendingVersion < 0L) return

        val installedVersion = PackageInfoCompat.getLongVersionCode(
            packageManager.getPackageInfo(packageName, 0),
        )
        preferences.edit { remove(PENDING_INSTALL_VERSION) }
        updateDialog = if (installedVersion >= pendingVersion) {
            UpdateDialogState.Message(
                "UPDATE COMPLETE",
                "FRIDAY ${installedVersionName} is installed. Your conversation history and settings are preserved.",
            )
        } else {
            UpdateDialogState.Message(
                "UPDATE NOT INSTALLED",
                "The update was not completed. You can check for it again in Settings.",
            )
        }
    }

    private fun checkForUpdates(manual: Boolean) {
        if (manual) updateDialog = UpdateDialogState.Checking
        updateFlowJob = lifecycleScope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { GitHubReleaseClient.fetchLatest() }
                val installedCode = PackageInfoCompat.getLongVersionCode(
                    packageManager.getPackageInfo(packageName, 0),
                )
                if (!latest.isNewerThan(installedCode)) {
                    if (manual) {
                        updateDialog = UpdateDialogState.Message(
                            "FRIDAY IS UP TO DATE",
                            "You are using the latest available version.",
                        )
                    }
                    return@launch
                }

                val preferences = getSharedPreferences(
                    UpdatePromptPolicy.PREFERENCES_NAME,
                    MODE_PRIVATE,
                )
                if (manual || UpdatePromptPolicy.shouldPrompt(preferences, latest, installedCode)) {
                    updateDialog = UpdateDialogState.Available(latest)
                }
            } catch (error: IOException) {
                if (manual) {
                    updateDialog = UpdateDialogState.Message(
                        "UPDATE CHECK FAILED",
                        error.message ?: "FRIDAY could not reach the GitHub release service.",
                    )
                } else {
                    Log.w(TAG, "Automatic release check failed.", error)
                }
            } catch (error: org.json.JSONException) {
                if (manual) {
                    updateDialog = UpdateDialogState.Message(
                        "UPDATE CHECK FAILED",
                        "The GitHub release metadata is invalid.",
                    )
                } else {
                    Log.w(TAG, "Automatic release metadata was invalid.", error)
                }
            }
        }
    }

    private fun dismissUpdateDialog(state: UpdateDialogState) {
        if (state is UpdateDialogState.Available) {
            if (state.downloading) {
                updateFlowJob?.cancel()
                updateFlowJob = null
            }
            UpdatePromptPolicy.dismiss(
                getSharedPreferences(UpdatePromptPolicy.PREFERENCES_NAME, MODE_PRIVATE),
                state.release.versionCode,
            )
        }
        updateDialog = null
    }

    private fun downloadAndInstall(release: ReleaseMetadata) {
        updateDialog = UpdateDialogState.Available(
            release,
            progress = DownloadProgress(downloadedBytes = 0L, totalBytes = -1L),
            downloading = true,
        )
        lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    ApkUpdateInstaller(applicationContext).downloadAndVerify(release) { progress ->
                        runOnUiThread {
                            updateDialog = UpdateDialogState.Available(
                                release,
                                progress = progress,
                                downloading = true,
                            )
                        }
                    }
                }

                if (!packageManager.canRequestPackageInstalls()) {
                    updateDialog = UpdateDialogState.Available(
                        release,
                        error = "Allow FRIDAY to install this update in Android Settings, then select UPDATE NOW again.",
                    )
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            "package:$packageName".toUri(),
                        ),
                    )
                    return@launch
                }

                val apkUri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "$packageName.fileprovider",
                    apk,
                )
                val installIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    putExtra(Intent.EXTRA_RETURN_RESULT, true)
                }
                getSharedPreferences(INSTALL_PREFERENCES, MODE_PRIVATE).edit {
                    putLong(PENDING_INSTALL_VERSION, release.versionCode)
                }
                installConfirmation.launch(installIntent)
                updateDialog = null
            } catch (error: IOException) {
                updateDialog = UpdateDialogState.Available(
                    release,
                    error = error.message ?: "FRIDAY could not safely download or verify the APK.",
                )
            } catch (error: SecurityException) {
                getSharedPreferences(INSTALL_PREFERENCES, MODE_PRIVATE).edit {
                    remove(PENDING_INSTALL_VERSION)
                }
                updateDialog = UpdateDialogState.Available(
                    release,
                    error = "Android blocked the installation. Allow FRIDAY to install unknown apps in Settings, then retry.",
                )
            } catch (error: android.content.ActivityNotFoundException) {
                getSharedPreferences(INSTALL_PREFERENCES, MODE_PRIVATE).edit {
                    remove(PENDING_INSTALL_VERSION)
                }
                updateDialog = UpdateDialogState.Available(
                    release,
                    error = "Android could not open the package installer.",
                )
            } catch (error: IllegalArgumentException) {
                getSharedPreferences(INSTALL_PREFERENCES, MODE_PRIVATE).edit {
                    remove(PENDING_INSTALL_VERSION)
                }
                updateDialog = UpdateDialogState.Available(
                    release,
                    error = error.message ?: "Android rejected the APK installer request.",
                )
            }
        }
    }

    companion object {
        const val TAG = "FridayMainActivity"
        const val INSTALL_PREFERENCES = "friday_pending_install"
        const val PENDING_INSTALL_VERSION = "version_code"

        /** Set by a reminder-notification tap so the Reminders screen opens directly. */
        const val EXTRA_OPEN_REMINDERS = "open_reminders"
    }
}

private sealed class UpdateDialogState {
    data object Checking : UpdateDialogState()
    data class Message(val title: String, val text: String) : UpdateDialogState()
    data class Available(
        val release: ReleaseMetadata,
        val progress: DownloadProgress? = null,
        val downloading: Boolean = false,
        val error: String? = null,
    ) : UpdateDialogState()
}

@androidx.compose.runtime.Composable
private fun FridayUpdateDialog(
    state: UpdateDialogState,
    installedVersion: String,
    onDismiss: () -> Unit,
    onUpdateNow: (ReleaseMetadata) -> Unit,
) {
    when (state) {
        UpdateDialogState.Checking -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("CHECKING FOR UPDATES", color = Color.White) },
            text = { Text("Checking the official FRIDAY GitHub release…", color = Muted) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("LATER", color = Cyan) } },
            containerColor = Panel,
        )

        is UpdateDialogState.Message -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(state.title, color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text(state.text, color = Muted) },
            confirmButton = { TextButton(onClick = onDismiss) { Text("OK", color = Cyan) } },
            containerColor = Panel,
        )

        is UpdateDialogState.Available -> AlertDialog(
            onDismissRequest = onDismiss,
            title = {
                Text(
                    "FRIDAY UPDATE AVAILABLE",
                    color = Cyan,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("A new version of FRIDAY is ready!", color = Color.White)
                    Text(
                        "Current version: $installedVersion\nLatest version: ${state.release.versionName}",
                        color = Muted,
                    )
                    Text("RELEASE NOTES", color = Cyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        state.release.releaseNotes,
                        modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
                        color = Color(0xFFDCE8F5),
                        fontSize = 13.sp,
                    )
                    state.error?.let { Text(it, color = Color(0xFFFFBE55), fontSize = 12.sp) }
                    if (state.downloading) {
                        Spacer(Modifier.height(2.dp))
                        val progress = state.progress
                        val percentage = progress?.percentage
                        if (percentage == null) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = Cyan,
                                trackColor = Color(0xFF26364B),
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { percentage / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = Cyan,
                                trackColor = Color(0xFF26364B),
                            )
                        }
                        val context = androidx.compose.ui.platform.LocalContext.current
                        val sizeText = if (progress == null) {
                            "Starting download…"
                        } else {
                            val downloaded = android.text.format.Formatter.formatShortFileSize(
                                context,
                                progress.downloadedBytes,
                            )
                            val total = if (progress.totalBytes > 0L) {
                                android.text.format.Formatter.formatShortFileSize(
                                    context,
                                    progress.totalBytes,
                                )
                            } else {
                                null
                            }
                            if (total == null) "$downloaded downloaded" else "$downloaded of $total"
                        }
                        Text(
                            progress?.statusMessage
                                ?: "Downloading update${percentage?.let { ": $it%" } ?: ""} · $sizeText",
                            color = Muted,
                            fontSize = 12.sp,
                        )
                    }
                }
            },
            confirmButton = {
                Row {
                    TextButton(
                        onClick = { onUpdateNow(state.release) },
                        enabled = !state.downloading,
                    ) {
                        Text(if (state.downloading) "DOWNLOADING" else "UPDATE NOW", color = Cyan)
                    }
                    TextButton(
                        onClick = onDismiss,
                    ) { Text("LATER", color = Muted) }
                }
            },
            containerColor = Panel,
            titleContentColor = Color.White,
        )
    }
}
