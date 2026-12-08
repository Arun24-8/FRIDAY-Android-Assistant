# Publishing FRIDAY releases

FRIDAY checks the public latest-release API for the configured repository:
`Arun24-8/FRIDAY-Android-Assistant`. The app and its background worker do not use
GitHub credentials. The repository has been verified as public, so its Releases
must remain publicly readable from the phones receiving updates. The stable
v1.2 release is published with its APK and update metadata; `releases/latest`
now serves v1.2. Users still on FRIDAY 1.1 must install v1.2 manually once
because 1.1 predates the updater. Do not embed a token in the app.

## Publishing version 1.2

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
