package com.jarvis.assistant.update

import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.delay

class ApkUpdateInstaller(private val context: Context) {
    suspend fun downloadAndVerify(
        release: ReleaseMetadata,
        onProgress: (DownloadProgress) -> Unit,
    ): File {
        val manager = context.getSystemService(DownloadManager::class.java)
        val downloadId = findOrStartDownload(manager, release)

        while (true) {
            val cursor = manager.query(DownloadManager.Query().setFilterById(downloadId))
            val row = cursor?.use {
                if (!it.moveToFirst()) null else DownloadRow(
                    status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                    downloaded = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                    total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                    localUri = it.getString(it.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)),
                    reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                )
            }

            if (row == null) {
                clearDownloadId()
                throw IOException("The APK download was interrupted. Try again to restart it safely.")
            }

            when (row.status) {
                DownloadManager.STATUS_PENDING,
                DownloadManager.STATUS_RUNNING,
                DownloadManager.STATUS_PAUSED,
                -> {
                    onProgress(
                        DownloadProgress(
                            downloadedBytes = row.downloaded,
                            totalBytes = row.total,
                            statusMessage = if (row.status == DownloadManager.STATUS_PAUSED) {
                                pausedMessage(row.reason)
                            } else {
                                null
                            },
                        ),
                    )
                    delay(750)
                }

                DownloadManager.STATUS_FAILED -> {
                    manager.remove(downloadId)
                    clearDownloadId()
                    throw IOException(failureMessage(row.reason))
                }

                DownloadManager.STATUS_SUCCESSFUL -> {
                    onProgress(
                        DownloadProgress(
                            downloadedBytes = row.downloaded,
                            totalBytes = row.total,
                            statusMessage = "Verifying APK checksum, package and signing certificate…",
                        ),
                    )
                    val apk = resolveDownloadedFile(row.localUri)
                    verifyApk(apk, release)
                    return apk
                }
            }
        }
    }

    private fun findOrStartDownload(
        manager: DownloadManager,
        release: ReleaseMetadata,
    ): Long {
        val expectedUrl =
            "https://github.com/${GitHubReleaseClient.REPOSITORY}/releases/download/" +
                "v${release.versionName}/${release.apkFileName}"
        if (release.apkUrl != expectedUrl ||
            release.apkFileName != "FRIDAY-v${release.versionName}.apk"
        ) {
            throw IOException("The APK URL or filename does not match the official FRIDAY release.")
        }

        val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        val savedId = preferences.getLong(DOWNLOAD_ID, -1L)
        if (savedId >= 0L) {
            val cursor = manager.query(DownloadManager.Query().setFilterById(savedId))
            val existing = cursor?.use {
                if (!it.moveToFirst()) null else ExistingDownload(
                    status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                    url = it.getString(it.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)),
                )
            }
            if (existing?.url == release.apkUrl &&
                existing.status in setOf(
                    DownloadManager.STATUS_PENDING,
                    DownloadManager.STATUS_RUNNING,
                    DownloadManager.STATUS_PAUSED,
                    DownloadManager.STATUS_SUCCESSFUL,
                )
            ) {
                return savedId
            }
            manager.remove(savedId)
            clearDownloadId()
        }

        deleteStaleApk(release)
        val request = DownloadManager.Request(release.apkUrl.toUri())
            .setTitle("FRIDAY ${release.versionName}")
            .setDescription("Downloading the signed FRIDAY update")
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(
                context,
                Environment.DIRECTORY_DOWNLOADS,
                release.apkFileName,
            )
        val id = manager.enqueue(request)
        preferences.edit { putLong(DOWNLOAD_ID, id) }
        return id
    }

    private fun resolveDownloadedFile(localUri: String?): File {
        val uri = localUri?.toUri()
            ?: throw IOException("Android did not provide the downloaded APK location.")
        if (uri.scheme != "file") {
            throw IOException("The downloaded APK is not in the expected app-private location.")
        }
        val file = File(uri.path ?: throw IOException("The APK download path is invalid."))
            .canonicalFile
        val downloadDirectory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.canonicalFile ?: throw IOException("App-private download storage is unavailable.")
        if (!file.path.startsWith(downloadDirectory.path + File.separator) ||
            !file.isFile || file.length() == 0L
        ) {
            throw IOException("The downloaded APK is missing or outside FRIDAY's private download folder.")
        }
        return file
    }

    private fun deleteStaleApk(release: ReleaseMetadata) {
        val directory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.canonicalFile ?: throw IOException("App-private download storage is unavailable.")
        val file = File(directory, release.apkFileName).canonicalFile
        if (!file.path.startsWith(directory.path + File.separator)) {
            throw IOException("The APK destination is outside FRIDAY's private download folder.")
        }
        if (file.exists() && !file.delete()) {
            throw IOException("FRIDAY could not remove an incomplete previous download.")
        }
    }

    private fun pausedMessage(reason: Int): String = when (reason) {
        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Waiting for an internet connection…"
        DownloadManager.PAUSED_WAITING_TO_RETRY -> "Connection interrupted; Android will retry the download…"
        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Waiting for Wi-Fi…"
        else -> "Download paused by Android."
    }

    private fun failureMessage(reason: Int): String = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE ->
            "There is not enough free storage to download the FRIDAY update."
        DownloadManager.ERROR_CANNOT_RESUME ->
            "Android could not resume the download. Tap UPDATE NOW to safely restart it."
        DownloadManager.ERROR_DEVICE_NOT_FOUND ->
            "App-private download storage is unavailable."
        DownloadManager.ERROR_HTTP_DATA_ERROR,
        DownloadManager.ERROR_UNHANDLED_HTTP_CODE,
        -> "GitHub could not deliver the APK. Check your connection and try again."
        else -> "APK download failed (DownloadManager error $reason). Tap UPDATE NOW to retry."
    }

    private fun verifyApk(file: File, release: ReleaseMetadata) {
        val actualHash = FileInputStream(file).use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        val packageInfo = archivePackageInfo(file)
            ?: reject(file, "The downloaded file is not a valid Android APK.")
        val candidate = ApkCandidate(
            packageName = packageInfo.packageName.orEmpty(),
            versionCode = PackageInfoCompat.getLongVersionCode(packageInfo),
            versionName = packageInfo.versionName,
            signingCertificateSha256 = signingCertificateSha256(packageInfo),
        )
        ApkReleaseVerifier.failureReason(
            candidate = candidate,
            release = release,
            installedVersionCode = installedVersionCode(),
            actualSha256 = actualHash,
        )?.let { reject(file, it) }
    }

    private fun archivePackageInfo(file: File): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        return context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
    }

    private fun signingCertificateSha256(packageInfo: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            packageInfo.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures
        } ?: return emptySet()
        return signatures.mapTo(mutableSetOf()) { signature ->
            val digest = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
            digest.joinToString("") { "%02x".format(it) }
        }
    }

    private fun installedVersionCode(): Long = PackageInfoCompat.getLongVersionCode(
        context.packageManager.getPackageInfo(context.packageName, 0),
    )

    private fun reject(file: File, message: String): Nothing {
        discard(file)
        throw IOException(message)
    }

    private fun discard(file: File) {
        file.delete()
        context.getSystemService(DownloadManager::class.java)
            .remove(context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
                .getLong(DOWNLOAD_ID, -1L))
        clearDownloadId()
    }

    private fun clearDownloadId() {
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit { remove(DOWNLOAD_ID) }
    }

    private data class DownloadRow(
        val status: Int,
        val downloaded: Long,
        val total: Long,
        val localUri: String?,
        val reason: Int,
    )

    private data class ExistingDownload(val status: Int, val url: String?)

    companion object {
        const val EXPECTED_PACKAGE_NAME = ApkReleaseVerifier.EXPECTED_PACKAGE_NAME
        const val PINNED_CERTIFICATE_SHA256 = ApkReleaseVerifier.PINNED_CERTIFICATE_SHA256
        private const val PREFERENCES_NAME = "friday_update_download"
        private const val DOWNLOAD_ID = "download_id"
    }
}

data class DownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val statusMessage: String? = null,
) {
    val percentage: Int?
        get() = if (totalBytes > 0L) {
            ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
        } else {
            null
        }
}
