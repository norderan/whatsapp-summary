package wasummary

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class ReleaseManifest(
    val versionCode: Int,
    val versionName: String,
    val apk: String = "chat-digest.apk",
    val notes: String = "",
    val sha256: String? = null,
    val releaseUrl: String? = null,
)

object UpdateSource {
    const val DEFAULT_GITHUB_REPO = "norderan/whatsapp-summary"
    const val DEFAULT_UPDATE_URL = "https://github.com/$DEFAULT_GITHUB_REPO/releases/latest/download"
    const val LEGACY_TAILSCALE_URL = "https://captain.tail02c823.ts.net:8445"

    private val json = Json { ignoreUnknownKeys = true }
    private val slugRegex = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    private val githubUrlRegex =
        Regex("^https://github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+?)(?:\\.git)?(?:/releases(?:/latest)?)?$")
    private val githubDownloadPrefixRegex =
        Regex("^https://github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)(?:/.*)?$")
    private val versionCodeRegex = Regex("versionCode\\s*[:=]\\s*(\\d+)")
    private val localhostRegex = Regex("^http://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?(?:/.*)?$")

    fun isAllowedUrl(url: String): Boolean =
        url.startsWith("https://") || localhostRegex.matches(url)

    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return DEFAULT_UPDATE_URL
        if (slugRegex.matches(trimmed)) {
            return "https://github.com/$trimmed/releases/latest/download"
        }
        githubUrlRegex.matchEntire(trimmed)?.let { m ->
            return "https://github.com/${m.groupValues[1]}/releases/latest/download"
        }
        if (!isAllowedUrl(trimmed)) {
            throw IllegalArgumentException("Update URL must use HTTPS.")
        }
        return trimmed
    }

    fun githubRepoSlug(baseUrl: String): String? =
        githubDownloadPrefixRegex.matchEntire(baseUrl.trim().trimEnd('/'))?.groupValues?.get(1)

    fun resolveApkUrl(baseUrl: String, apkField: String): String {
        val trimmedApk = apkField.trim()
        val resolved = if (trimmedApk.startsWith("https://") || localhostRegex.matches(trimmedApk)) {
            trimmedApk
        } else {
            if (trimmedApk.contains("://")) {
                throw IllegalArgumentException("APK URL must use HTTPS.")
            }
            "${baseUrl.trimEnd('/')}/${trimmedApk.trimStart('/')}"
        }
        if (!isAllowedUrl(resolved)) {
            throw IllegalArgumentException("APK URL must use HTTPS.")
        }
        return resolved
    }

    fun parseManifest(jsonText: String): ReleaseManifest =
        json.decodeFromString<ReleaseManifest>(jsonText)

    fun parseGitHubReleaseFallback(
        apiJsonText: String,
        currentVersionCode: Long,
        currentVersionName: String,
    ): ReleaseManifest? {
        val obj = json.parseToJsonElement(apiJsonText).jsonObject
        val assets = obj["assets"]?.jsonArray.orEmpty()
        val apkAsset = assets.firstOrNull { el ->
            el.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk", ignoreCase = true) == true
        }?.jsonObject ?: return null

        val downloadUrl = apkAsset["browser_download_url"]?.jsonPrimitive?.contentOrNull?.takeIf {
            isAllowedUrl(it)
        } ?: return null

        val tagName = obj["tag_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val versionName = tagName.removePrefix("v").removePrefix("V").ifBlank {
            obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        }
        val body = obj["body"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val releaseUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull
        val parsedCode = versionCodeRegex.find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0

        val manifest = ReleaseManifest(
            versionCode = parsedCode,
            versionName = versionName,
            apk = downloadUrl,
            notes = body.trim(),
            sha256 = null,
            releaseUrl = releaseUrl,
        )
        return if (isNewer(manifest, currentVersionCode, currentVersionName)) manifest else null
    }

    fun isNewer(manifest: ReleaseManifest, currentCode: Long, currentName: String): Boolean =
        if (manifest.versionCode > 0) manifest.versionCode > currentCode
        else compareSemver(manifest.versionName, currentName) > 0

    fun compareSemver(a: String, b: String): Int {
        fun parts(v: String): List<Int> {
            val cleaned = v.trim().removePrefix("v").removePrefix("V")
                .substringBefore('-').substringBefore('+')
            if (cleaned.isBlank()) return listOf(0)
            return cleaned.split('.').map { it.trim().toIntOrNull() ?: 0 }
        }
        val pa = parts(a)
        val pb = parts(b)
        val max = maxOf(pa.size, pb.size)
        for (i in 0 until max) {
            val da = pa.getOrElse(i) { 0 }
            val db = pb.getOrElse(i) { 0 }
            if (da != db) return da.compareTo(db)
        }
        return 0
    }

    fun verifySha256(actualHex: String, expectedHex: String?): Boolean {
        if (expectedHex.isNullOrBlank()) return true
        return actualHex.trim().equals(expectedHex.trim(), ignoreCase = true)
    }
}
