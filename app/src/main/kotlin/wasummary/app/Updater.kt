package wasummary.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import wasummary.ReleaseManifest
import wasummary.UpdateSource
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

/** Self-update from GitHub Releases (or a custom HTTPS release host): version.json + APK with SHA-256 verification. */
object Updater {
    typealias Version = ReleaseManifest

    fun currentCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    fun currentName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Newer version at the configured update source, or null if up to date. */
    suspend fun check(context: Context): Version? = withContext(Dispatchers.IO) {
        val base = UpdateSource.normalizeBaseUrl(context.app.repo.updateUrl)
        val appName = currentName(context)
        val appCode = currentCode(context)

        val conn = openFollowingRedirects("$base/version.json", "application/json", appName)
        try {
            val status = conn.responseCode
            if (status in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val manifest = UpdateSource.parseManifest(body)
                return@withContext if (UpdateSource.isNewer(manifest, appCode, appName)) manifest else null
            }
            if (status == 404) {
                val slug = UpdateSource.githubRepoSlug(base)
                if (slug != null) {
                    return@withContext checkGitHubApiFallback(slug, appCode, appName)
                }
            }
            throw IOException("Couldn't check for updates (HTTP $status).")
        } finally {
            conn.disconnect()
        }
    }

    private fun checkGitHubApiFallback(slug: String, currentCode: Long, currentName: String): Version? {
        val conn = openFollowingRedirects(
            "https://api.github.com/repos/$slug/releases/latest",
            "application/vnd.github+json",
            currentName,
        )
        try {
            val status = conn.responseCode
            if (status == 404) return null
            if (status !in 200..299) {
                throw IOException("GitHub update check failed (HTTP $status).")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return UpdateSource.parseGitHubReleaseFallback(body, currentCode, currentName)
        } finally {
            conn.disconnect()
        }
    }

    /** Downloads and verifies the APK file, reporting determinate progress (0f..1f) or null when length is unknown. */
    suspend fun download(
        context: Context,
        v: Version,
        onProgress: (Float?) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        val base = UpdateSource.normalizeBaseUrl(context.app.repo.updateUrl)
        val apkUrl = UpdateSource.resolveApkUrl(base, v.apk)
        val dir = File(context.cacheDir, "updates").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        val part = File(dir, "update.apk.part")
        val finalFile = File(dir, "update.apk")

        val conn = openFollowingRedirects(
            apkUrl,
            "application/vnd.android.package-archive, application/octet-stream",
            currentName(context),
            extraHeaders = mapOf("Accept-Encoding" to "identity"),
        )
        try {
            val status = conn.responseCode
            if (status !in 200..299) {
                throw IOException("Failed to download update (HTTP $status).")
            }
            val total = conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            var lastReportedBytes = 0L
            var lastPct = -1

            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        digest.update(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val pct = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            if (pct - lastPct >= 2 || pct == 100) {
                                lastPct = pct
                                onProgress(downloaded.toFloat() / total.toFloat())
                            }
                        } else if (downloaded - lastReportedBytes >= 128 * 1024) {
                            lastReportedBytes = downloaded
                            onProgress(null)
                        }
                    }
                }
            }

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!UpdateSource.verifySha256(actualSha, v.sha256)) {
                part.delete()
                throw IOException("Downloaded update failed integrity verification. Please try again.")
            }
            if (finalFile.exists()) finalFile.delete()
            check(part.renameTo(finalFile)) { "Could not save downloaded update." }
            finalFile
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    fun launchInstaller(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    suspend fun install(context: Context, v: Version, onProgress: (Float?) -> Unit = {}) {
        val file = download(context, v, onProgress)
        withContext(Dispatchers.Main) {
            launchInstaller(context, file)
        }
    }

    private fun openFollowingRedirects(
        urlStr: String,
        accept: String,
        appVersion: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ): HttpURLConnection {
        var current = urlStr
        repeat(6) {
            if (!UpdateSource.isAllowedUrl(current)) {
                throw IOException("Blocked non-HTTPS update redirect.")
            }
            val conn = (URI(current).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "ChatDigest/$appVersion")
                setRequestProperty("Accept", accept)
                extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) {
                    throw IOException("Update server returned empty redirect.")
                }
                current = URI(current).resolve(loc).toString()
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects while contacting update server.")
    }
}
