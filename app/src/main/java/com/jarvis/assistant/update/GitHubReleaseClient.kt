package com.jarvis.assistant.update

import androidx.core.net.toUri
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object GitHubReleaseClient {
    const val REPOSITORY = "Arun24-8/FRIDAY-Android-Assistant"
    private const val RELEASE_API =
        "https://api.github.com/repos/$REPOSITORY/releases/latest"
    private const val METADATA_ASSET = "FRIDAY-update.json"

    fun fetchLatest(): ReleaseMetadata {
        val release = getJson(RELEASE_API)
        if (release.optBoolean("draft", true) || release.optBoolean("prerelease", true)) {
            throw IOException("The latest GitHub release is not a stable published release.")
        }

        val tagName = release.optString("tag_name")
        val assets = release.optJSONArray("assets")
            ?: throw IOException("The GitHub release has no assets.")
        val metadataAsset = (0 until assets.length())
            .map(assets::getJSONObject)
            .firstOrNull { it.optString("name") == METADATA_ASSET }
            ?: throw IOException("The release is missing $METADATA_ASSET.")
        val metadataUrl = metadataAsset.optString("browser_download_url")
        requireGitHubReleaseUrl(metadataUrl, tagName, METADATA_ASSET)
        val metadata = getJson(metadataUrl)

        val versionCode = metadata.optLong("versionCode", -1L)
        val versionName = metadata.optString("versionName")
        val releaseNotes = metadata.optString("releaseNotes")
        val apkFileName = metadata.optString("apkFileName")
        val apkUrl = metadata.optString("apkUrl")
        val sha256 = metadata.optString("sha256")

        if (versionCode < 1L ||
            !versionName.matches(Regex("""\d+(?:\.\d+)*""")) ||
            tagName != "v$versionName" ||
            releaseNotes.isBlank() ||
            apkFileName != "FRIDAY-v$versionName.apk" ||
            !sha256.matches(Regex("""[0-9a-fA-F]{64}"""))
        ) {
            throw IOException("The release update metadata is incomplete or invalid.")
        }

        val apkAsset = (0 until assets.length())
            .map(assets::getJSONObject)
            .firstOrNull { it.optString("name") == apkFileName }
            ?: throw IOException("The release is missing $apkFileName.")
        val publishedApkUrl = apkAsset.optString("browser_download_url")
        requireGitHubReleaseUrl(publishedApkUrl, tagName, apkFileName)
        if (apkUrl != publishedApkUrl) {
            throw IOException("The APK URL in update metadata does not match the published release asset.")
        }

        return ReleaseMetadata(
            versionCode = versionCode,
            versionName = versionName,
            releaseNotes = releaseNotes,
            apkFileName = apkFileName,
            apkUrl = apkUrl,
            sha256 = sha256.lowercase(),
        )
    }

    private fun getJson(url: String): JSONObject {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("User-Agent", "FRIDAY-Android-Update")
            val status = connection.responseCode
            if (status !in 200..299) {
                throw IOException("GitHub update check failed with HTTP $status.")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                JSONObject(it.readText())
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun requireGitHubReleaseUrl(url: String, tagName: String, assetName: String) {
        val uri = url.toUri()
        val expectedPath = "/$REPOSITORY/releases/download/$tagName/$assetName"
        if (uri.scheme != "https" || uri.host != "github.com" ||
            uri.encodedPath != expectedPath || uri.userInfo != null ||
            uri.port != -1 || uri.query != null || uri.fragment != null
        ) {
            throw IOException("A release asset URL did not match the configured GitHub repository.")
        }
    }
}
