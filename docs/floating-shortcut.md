# Floating shortcut: permissions, lifecycle and limits

## Why a foreground service

A `SYSTEM_ALERT_WINDOW` overlay only lets a view be drawn above other apps. It does **not** keep a
process alive and it does not permit microphone capture from the background. From Android 12 a
background capture start is refused outright.

`FloatingShortcutService` is therefore declared as

```xml
android:foregroundServiceType="specialUse|microphone"
```

and promoted with `startForeground` before the overlay is added. `specialUse` is the honest type
for a persistent user-enabled affordance that is not media, location, navigation or data sync. It
requires a declared subtype, which the manifest provides. The microphone type is added **only**
while a command is actually being recorded, so the status bar does not claim microphone use while
the symbol is idle.

## Permissions, and what each one is for

| permission | when it is requested | why |
|---|---|---|
| `SYSTEM_ALERT_WINDOW` | only when the user turns the shortcut on | the only way Android allows drawing above other apps |
| `FOREGROUND_SERVICE_SPECIAL_USE` | install-time (normal) | keeps the overlay service alive |
| `POST_NOTIFICATIONS` | existing wake-word flow, and checked before enabling the shortcut | Android requires an ongoing notification for a foreground service |
| `RECORD_AUDIO` | existing flow, checked before enabling | the shortcut records one command |

`SYSTEM_ALERT_WINDOW` is a *special* permission. It cannot be granted from a dialog and FRIDAY
never tries to grant it silently. `Settings.canDrawOverlays()` is checked before every start; the
Settings button opens `Settings.ACTION_MANAGE_OVERLAY_PERMISSION` with FRIDAY's package, via
`SettingsController.openOverlaySettings()`.

## Where the overlay cannot appear

These are Android's rules, not restrictions FRIDAY adds, and FRIDAY does not work around them:

* the lock screen and any secure window (banking apps, password fields, DRM video);
* permission dialogs and the notification shade, which are drawn above overlays;
* apps that opt out of overlays, for example while they record audio.

## Microphone ownership

`MicrophoneArbiter` is the single source of truth. Three callers want the microphone:

| caller | owner | behaviour |
|---|---|---|
| background wake detection | `WAKE_WORD` | lowest priority; yields to the shortcut, resumes afterwards |
| floating shortcut | `SHORTCUT` | highest priority; preempts wake detection |
| Tap & Speak (`SpeechRecognizer`) | — | `pauseForForegroundRecognition()` before the recognizer starts |

Rules, each covered by `MicrophoneArbiterTest`:

* only one owner can hold the microphone at a time;
* the shortcut preempts wake detection, which is **paused, not stopped** — its service,
  notification and preference survive;
* wake detection cannot take the microphone from an active shortcut session;
* releasing the shortcut returns the microphone to nobody, and `WakeWordService` restarts its
  capture loop from an arbiter observer;
* a late `resumeAfterForegroundRecognition()` cannot clear an active shortcut session.

Consequence: tapping the floating symbol does **not** permanently stop "FRIDAY" detection.

## Process death and recovery

* `START_STICKY` asks Android to recreate the service if it is killed for memory.
* `FloatingShortcutBootReceiver` re-shows the shortcut after a reboot or an app update, but only
  if the preference is still on **and** the overlay permission is still granted. If the permission
  went away, the preference is cleared instead of leaving a service that cannot draw.
* If `startForeground` is refused, the service logs the reason, clears the preference and stops.
  It never reports the shortcut as running when it is not.
* `SettingsController.floatingShortcutSettings()` derives the displayed status from the actual
  permission and service state, so the Settings screen cannot claim "Running" when it is not.

## vivo / iQOO battery management

vivo builds maintain an aggressive background cleaner. When the device is in that family the
Settings section shows an explicit warning and points at the phone's own Battery settings. FRIDAY
does **not** request `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` silently; the user is told what to
change and why.

## The home-screen fallback

The floating shortcut needs a permission the user may refuse. `FridayWidgetProvider` adds a 1×1
home-screen widget with the same symbol. It does not duplicate the command pipeline: it launches
FRIDAY with `EXTRA_START_LISTENING`, and the Activity starts the same recognizer the orb uses.
