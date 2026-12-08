package com.jarvis.assistant.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseMetadataTest {
    @Test
    fun `version 1_0 detects version 1_1`() {
        assertTrue(release(2).isNewerThan(1))
    }

    @Test
    fun `version 1_1 detects version 1_2`() {
        assertTrue(release(3).isNewerThan(2))
    }

    @Test
    fun `version 1_2 does not offer itself as an update`() {
        assertFalse(release(3).isNewerThan(3))
    }

    @Test
    fun `older releases are not offered`() {
        assertFalse(release(2).isNewerThan(3))
    }

    @Test
    fun `later suppresses the same update until the reminder interval`() {
        val now = 1_000_000L
        val update = release(4)
        assertFalse(
            UpdatePromptPolicy.shouldPrompt(
                release = update,
                installedVersionCode = 3,
                dismissedVersionCode = 4,
                dismissedAtMillis = now,
                nowMillis = now + 6L * 24 * 60 * 60 * 1000,
            ),
        )
        assertTrue(
            UpdatePromptPolicy.shouldPrompt(
                release = update,
                installedVersionCode = 3,
                dismissedVersionCode = 4,
                dismissedAtMillis = now,
                nowMillis = now + 7L * 24 * 60 * 60 * 1000,
            ),
        )
    }

    @Test
    fun `a different newer release is not hidden by an earlier dismissal`() {
        assertTrue(
            UpdatePromptPolicy.shouldPrompt(
                release = release(5),
                installedVersionCode = 3,
                dismissedVersionCode = 4,
                dismissedAtMillis = 1L,
                nowMillis = 2L,
            ),
        )
    }

    @Test
    fun `verifier accepts only the expected release package version checksum and signer`() {
        val update = release(4)
        assertTrue(
            ApkReleaseVerifier.failureReason(
                candidate = candidate(update),
                release = update,
                installedVersionCode = 3,
                actualSha256 = update.sha256,
            ) == null,
        )
    }

    @Test
    fun `verifier rejects incorrect package ID`() {
        val update = release(4)
        assertTrue(
            ApkReleaseVerifier.failureReason(
                candidate = candidate(update).copy(packageName = "unexpected.package"),
                release = update,
                installedVersionCode = 3,
                actualSha256 = update.sha256,
            )!!.contains("package ID"),
        )
    }

    @Test
    fun `verifier rejects invalid certificate`() {
        val update = release(4)
        assertTrue(
            ApkReleaseVerifier.failureReason(
                candidate = candidate(update).copy(signingCertificateSha256 = setOf("bad")),
                release = update,
                installedVersionCode = 3,
                actualSha256 = update.sha256,
            )!!.contains("signing certificate"),
        )
    }

    @Test
    fun `verifier rejects checksum mismatch`() {
        val update = release(4)
        assertTrue(
            ApkReleaseVerifier.failureReason(
                candidate = candidate(update),
                release = update,
                installedVersionCode = 3,
                actualSha256 = "b".repeat(64),
            )!!.contains("checksum"),
        )
    }

    @Test
    fun `verifier rejects package version that is not newer`() {
        val update = release(4)
        assertTrue(
            ApkReleaseVerifier.failureReason(
                candidate = candidate(update).copy(versionCode = 3),
                release = update,
                installedVersionCode = 3,
                actualSha256 = update.sha256,
            )!!.contains("not newer"),
        )
    }

    @Test
    fun `download progress reports percentage only when total size is known`() {
        assertTrue(DownloadProgress(downloadedBytes = 25L, totalBytes = 100L).percentage == 25)
        assertTrue(DownloadProgress(downloadedBytes = 25L, totalBytes = -1L).percentage == null)
    }

    private fun release(versionCode: Long) = ReleaseMetadata(
        versionCode = versionCode,
        versionName = "1.${versionCode - 1}",
        releaseNotes = "Release notes",
        apkFileName = "FRIDAY-v1.${versionCode - 1}.apk",
        apkUrl = "https://github.com/Arun24-8/FRIDAY-Android-Assistant/releases/download/v1.${versionCode - 1}/FRIDAY-v1.${versionCode - 1}.apk",
        sha256 = "a".repeat(64),
    )

    private fun candidate(release: ReleaseMetadata) = ApkCandidate(
        packageName = ApkReleaseVerifier.EXPECTED_PACKAGE_NAME,
        versionCode = release.versionCode,
        versionName = release.versionName,
        signingCertificateSha256 = setOf(ApkReleaseVerifier.PINNED_CERTIFICATE_SHA256),
    )
}
