# Publishing FRIDAY releases

FRIDAY checks the public latest-release API for the configured repository:
`Arun24-8/FRIDAY-Android-Assistant`. The app and its background worker do not use
GitHub credentials. The repository has been verified as public, so its Releases
must remain publicly readable from the phones receiving updates. Stable v1.3
remains published with its APK and update metadata; `releases/latest` points to
the newest stable release. Users still on FRIDAY 1.1 must install v1.2 manually
once because 1.1 predates the updater. Do not embed a token in the app.

## Previously published version 1.2

1. Build the `release` variant with the original keystore and original signing
   certificate. Provide the four `FRIDAY_RELEASE_*` Gradle properties through
   your user-level Gradle properties as already configured; never commit them.
2. Confirm `versionCode = 3`, `versionName = "1.2"`, and verify the APK
   certificate SHA-256 is
   `4fe76ef062113d9d26c6845c1284fcc6f7a9cee1eb6b43ef21a6a89ee4717729`.
3. Rename the signed APK to `FRIDAY-v1.2.apk` and calculate its SHA-256:

   ```powershell
   Get-FileHash .\FRIDAY-v1.2.apk -Algorithm SHA256
   ```

4. Create a GitHub Release in `Arun24-8/FRIDAY-Android-Assistant` with tag
   `v1.2`. Attach `FRIDAY-v1.2.apk` and an asset named `FRIDAY-update.json`.
   Use this JSON shape, filling `sha256` with the hash from the previous step:

   ```json
   {
     "versionCode": 3,
     "versionName": "1.2",
     "releaseNotes": "Describe the user-visible changes in this release.",
     "apkFileName": "FRIDAY-v1.2.apk",
     "apkUrl": "https://github.com/Arun24-8/FRIDAY-Android-Assistant/releases/download/v1.2/FRIDAY-v1.2.apk",
     "sha256": "<64-character SHA-256 from Get-FileHash>"
   }
   ```

5. Publish the release (not as a draft or prerelease). The update checker
   confirms that both metadata and APK URLs exactly match assets listed for
   that published tag; it also independently checks the APK checksum, package
   ID, version, and pinned signing certificate before opening Android's
   installer.

For example, after preparing the two assets and release notes locally, publish
them with GitHub CLI (authenticated on the maintainer's machine):

```powershell
gh release create v1.2 `
  --repo Arun24-8/FRIDAY-Android-Assistant `
  --title "FRIDAY 1.2" `
  --notes-file .\release-notes.txt `
  .\FRIDAY-v1.2.apk `
  .\FRIDAY-update.json
```

The CLI command only uploads the files when the maintainer runs it. Do not run
it until the release is approved and the repository is publicly readable.

## Published version 1.3

FRIDAY 1.3 (`versionCode = 4`) is published as a stable public release. The
signed APK is `app/build/outputs/apk/release/FRIDAY-v1.3.apk`; its SHA-256 is
`dbb7b910d33c2f0e5c76936da1f9c37ed1bcc6b107f3f4f903313cbc83a1304b`.

Release assets:

- Release: https://github.com/Arun24-8/FRIDAY-Android-Assistant/releases/tag/v1.3
- APK: https://github.com/Arun24-8/FRIDAY-Android-Assistant/releases/download/v1.3/FRIDAY-v1.3.apk
- Metadata: https://github.com/Arun24-8/FRIDAY-Android-Assistant/releases/download/v1.3/FRIDAY-update.json

At publication, the public latest-release API returned v1.3 and its metadata
asset contained the exact APK URL and checksum. The release tag targets commit
`bfe9961` on `main`; that release task uploaded the verified assets but did not
push local source changes.

## FRIDAY v2.0 release package

The v2.0 release candidate uses tag `v2.0`, version code 5, and asset names
`FRIDAY-v2.0.apk` and `FRIDAY-update.json`. The APK SHA-256 is
`9904a8daeecdbbacee95f0626a33300184cee97d8f4dda55edc0afddd3cb5688`.
The metadata points to
`https://github.com/Arun24-8/FRIDAY-Android-Assistant/releases/download/v2.0/FRIDAY-v2.0.apk`.
Use the original release keystore and certificate for this and future builds.

The v2.0 notes cover the refreshed interface, compact Recents and full-chat
navigation, separate Wake Word and Tap & Speak histories, seven-day retention,
reminders, local FRIDAY wake-word detection, screen-off command handoff, and
optional free DuckDuckGo search with clickable sources. Wake-word detection is
local; microphone and notification permissions apply to their respective
features, and search queries are sent to DuckDuckGo only when invoked. Physical
device verification is incomplete for conversation preservation/routing,
reminders, screen-off activation, locked-command resumption, service restart,
and the Recents UI. Android and manufacturer background restrictions apply;
general Indian-accent recognition is not claimed. A compound request that
combines opening an app with creating a reminder is not supported; issue the
reminder as a separate command.

## Every later release

For each update, increment `versionCode`, set the next `versionName`, use tag
`v<versionName>` and asset `FRIDAY-v<versionName>.apk`, and create matching
`FRIDAY-update.json` metadata with the exact published asset URL, release
notes, and SHA-256. Build and sign with the original keystore and certificate;
do not create a replacement keystore. Publishing is a manual maintainer action:
this project does not push code or create GitHub releases automatically.

Android and WorkManager may defer periodic checks; notifications are not
immediate or guaranteed. WorkManager checks about once per day when network is
available. If notifications are denied, FRIDAY checks and can show the update
dialog on the next app launch.

FRIDAY 1.3 uses free DuckDuckGo HTML results without an API key or billing
account. Answers are composed from result snippets and may be incomplete or
temporarily unavailable; this is not a full Google Search API or AI-generated
summary.

## Screen-off wake-word behavior in the current source

The current local source changes keep the user-enabled microphone foreground
service active with a partial CPU wake lock, which can increase battery use.
Android or device-manufacturer battery controls may still stop the service;
FRIDAY reports when it was requested but is no longer running and does not
restart it from the background. Commands that need an Activity are encrypted
with an Android Keystore AES-GCM key and held in a single-use local queue. FRIDAY
speaks “Unlock your phone to perform operations” while locked, then resumes the
command when the app returns to the foreground after unlock or the user taps its
notification. Messaging retains its existing confirmation flow. Android may
defer or block background activity launches, so tapping the notification may be
required. These source changes are not part of the published v1.3 APK, and
screen-off behavior has not been tested on the iQOO Neo 9 Pro.

## Reminders, alarms, wake word and voice verification (unreleased source work)

This section describes source changes that are **not** part of the published v2.0 APK. No
version number has been changed and nothing has been published.

### Where the project lives

The working copy moved from `D:\Project Jarvis` to `D:\Project Friday`. Git history is
unchanged by the move; the repository root is the same. If `git` reports a dubious-ownership
error after a move, register the new path once with
`git config --global --add safe.directory 'D:/Project Friday'`.

### Reminders

- Scheduling uses `AlarmManager.setExactAndAllowWhileIdle`, not WorkManager, because a reminder
  must ring at the requested minute. WorkManager is deferrable by design and is no longer used
  for reminders.
- `SCHEDULE_EXACT_ALARM` is declared. Android 12+ lets the user revoke it; when it is revoked,
  FRIDAY arms an inexact alarm and the UI says delivery may be delayed instead of claiming
  exact delivery. The Reminders screen offers a shortcut to that setting.
- `RECEIVE_BOOT_COMPLETED` re-arms pending reminders after a reboot, an app update, a clock
  change and a time zone change. Alarms are cleared by the OS on reboot, so this restore step is
  what makes reminders durable, not the alarm itself.
- The alert is a foreground-service-started service (`ReminderAlertService`) that rings for a
  bounded 45 seconds, speaks "It's <time>. Reminder: <title>." through TTS, and posts a
  high-importance notification with DONE and STOP RINGING actions. "Done" marks the reminder
  completed; "stop" leaves it pending. Neither re-arms it.
- A stale alarm is rejected twice: the receiver checks the row is still `PENDING` and that its
  `scheduleToken` matches, and the service repeats that check before ringing.
- No full-screen intent is used, so FRIDAY does not need the "display over other apps"
  permission and does not bypass the lock screen.

### Alarms created through FRIDAY

Android cannot enumerate the Clock app's alarms, and `DISMISS_ALARM` is not verified to remove a
specific app's alarm. FRIDAY therefore records every alarm it successfully asks Android to
create in its own `friday_alarms` table. "Delete all my alarms" and "delete my 8 AM alarm" only
ever act on those records, so alarms the user or other apps created are never touched. If two
FRIDAY alarms share a time, FRIDAY asks instead of guessing.

### Wake word

`keywords.txt` now carries five token sequences for the same word, FRIDAY, and only FRIDAY is
accepted (`WakeWordKeywords`). A previous revision of that file had its `▁` word-boundary
marker corrupted into three ASCII `?` bytes, which prevents sherpa from mapping the line to a
token id; it is regenerated by `app/src/main/assets/kws/build_keywords.py`.

This is **not** accent support. The 3.3M GigaSpeech model is not trained on Indian English, and
alternate spellings cannot teach it new phones. Improving real pronunciation coverage requires
fine-tuning the acoustic model on recordings of the owner's own speech; see the wake-word
section of the final report for what would be collected and how.

### Optional voice check

`SpeakerVerifier` is an off-by-default acoustic fingerprint, not a speaker-identification
model. It can separate clearly different voices at a wide threshold and **cannot** resist an
imitation, a similar family voice, or a replay of a recording. It never unlocks the device and
never authorises payments or messaging. Everything that changes the device still requires the
phone to be unlocked, which remains the real security boundary.

### Reminder retention

Reminders are kept after they fire, are completed or are cancelled, so the Reminders screen can
show history. Only `PENDING` rows can alert, which is what stops a completed reminder from
ringing again. Deleting a reminder removes the row; cancelling keeps it as history.

## Published version 2.1

1. Built the `release` variant with the original keystore and original signing
   certificate. `versionCode = 6`, `versionName = "2.1"`, package
   `com.jarvis.assistant`.
2. APK certificate SHA-256 verified against
   `4fe76ef062113d9d26c6845c1284fcc6f7a9cee1eb6b43ef21a6a89ee4717729`.
3. Asset named `FRIDAY-v2.1.apk`; its SHA-256 is the `sha256` value in
   `FRIDAY-update.json` at the repository root, which is attached to the
   release under the same name the updater expects.
4. Tag `v2.1`, published as a normal release (not draft, not prerelease), so
   `releases/latest` points at it. The v2.0 release remains available.

### What changed in 2.1

* The wake word works. `keywords.txt` listed numeric token ids, which this
  engine does not accept, so the spotter loaded zero keywords and could never
  fire. It now uses the model's own BPE spelling plus variants, and the
  service no longer cancels its own capture loop at startup.
* Floating FRIDAY shortcut over other apps, with its own Settings section,
  overlay-permission flow, service controls, and a home-screen widget fallback.
* Custom reminder sounds from the phone's ringtones or a chosen audio file,
  with preview and reset.
* A more clearly differentiated orb: calm blue when idle, violet/pink with
  orbiting particles while listening.
* An on-device voice test that reports which pronunciation the real engine
  matched for the owner's own voice.

### Verification performed for 2.1

* 211 unit tests, 0 failures; lint with 0 errors; debug and release builds.
* Signed release installed in place over v2.0 on a vivo I2304 (Android 16)
  without uninstalling, confirming existing app data was preserved.
* Physical-device checks were carried out by the maintainer.
