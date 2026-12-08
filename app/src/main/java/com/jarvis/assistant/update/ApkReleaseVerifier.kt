package com.jarvis.assistant.update

data class ApkCandidate(
    val packageName: String,
    val versionCode: Long,
    val versionName: String?,
    val signingCertificateSha256: Set<String>,
)

object ApkReleaseVerifier {
    const val EXPECTED_PACKAGE_NAME = "com.jarvis.assistant"
    const val PINNED_CERTIFICATE_SHA256 =
        "4fe76ef062113d9d26c6845c1284fcc6f7a9cee1eb6b43ef21a6a89ee4717729"

    fun failureReason(
        candidate: ApkCandidate,
        release: ReleaseMetadata,
        installedVersionCode: Long,
        actualSha256: String,
    ): String? = when {
        !actualSha256.equals(release.sha256, ignoreCase = true) ->
            "The APK checksum did not match the published release metadata."

        candidate.packageName != EXPECTED_PACKAGE_NAME ->
            "The APK package ID is not $EXPECTED_PACKAGE_NAME."

        candidate.versionCode <= installedVersionCode ->
            "The APK version is not newer than the installed FRIDAY version."

        candidate.versionCode != release.versionCode ||
            candidate.versionName != release.versionName ->
            "The APK version does not match the published update metadata."

        candidate.signingCertificateSha256 != setOf(PINNED_CERTIFICATE_SHA256) ->
            "The APK signing certificate does not match the official FRIDAY certificate."

        else -> null
    }
}
