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
