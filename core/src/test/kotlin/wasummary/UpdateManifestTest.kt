package wasummary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateManifestTest {
    @Test fun normalizesBaseUrls() {
        assertEquals(UpdateSource.DEFAULT_UPDATE_URL, UpdateSource.normalizeBaseUrl(""))
        assertEquals(UpdateSource.DEFAULT_UPDATE_URL, UpdateSource.normalizeBaseUrl("   "))
        assertEquals(
            "https://github.com/alice/my-app/releases/latest/download",
            UpdateSource.normalizeBaseUrl("alice/my-app"),
        )
        assertEquals(
            "https://github.com/alice/my-app/releases/latest/download",
            UpdateSource.normalizeBaseUrl("https://github.com/alice/my-app/"),
        )
        assertEquals(
            "https://github.com/alice/my-app/releases/latest/download",
            UpdateSource.normalizeBaseUrl("https://github.com/alice/my-app.git"),
        )
        assertEquals(
            "https://github.com/alice/my-app/releases/latest/download",
            UpdateSource.normalizeBaseUrl("https://github.com/alice/my-app/releases"),
        )
        assertEquals(
            "https://github.com/alice/my-app/releases/latest/download",
            UpdateSource.normalizeBaseUrl("https://github.com/alice/my-app/releases/latest"),
        )
        assertEquals(
            "https://cdn.example.org/releases",
            UpdateSource.normalizeBaseUrl("https://cdn.example.org/releases/"),
        )
        assertEquals(
            "http://127.0.0.1:8080/dist",
            UpdateSource.normalizeBaseUrl("http://127.0.0.1:8080/dist/"),
        )
        assertFailsWith<IllegalArgumentException> {
            UpdateSource.normalizeBaseUrl("http://example.com/releases")
        }
    }

    @Test fun extractsGithubSlug() {
        assertEquals(
            "norderan/whatsapp-summary",
            UpdateSource.githubRepoSlug("https://github.com/norderan/whatsapp-summary/releases/latest/download"),
        )
        assertEquals(
            "alice/app",
            UpdateSource.githubRepoSlug("https://github.com/alice/app"),
        )
        assertNull(UpdateSource.githubRepoSlug("https://example.org/releases"))
    }

    @Test fun resolvesApkUrlSafely() {
        assertEquals(
            "https://github.com/norderan/whatsapp-summary/releases/latest/download/chat-digest.apk",
            UpdateSource.resolveApkUrl(UpdateSource.DEFAULT_UPDATE_URL, "chat-digest.apk"),
        )
        assertEquals(
            "https://objects.githubusercontent.com/files/chat-digest.apk",
            UpdateSource.resolveApkUrl(
                UpdateSource.DEFAULT_UPDATE_URL,
                "https://objects.githubusercontent.com/files/chat-digest.apk",
            ),
        )
        assertFailsWith<IllegalArgumentException> {
            UpdateSource.resolveApkUrl(UpdateSource.DEFAULT_UPDATE_URL, "http://evil.example/a.apk")
        }
    }

    @Test fun parsesVersionManifest() {
        val raw = """
            {
              "versionCode": 3,
              "versionName": "0.3",
              "apk": "chat-digest.apk",
              "notes": "Fresh UI",
              "sha256": "abc123",
              "releaseUrl": "https://github.com/norderan/whatsapp-summary/releases/tag/v0.3",
              "extraField": true
            }
        """.trimIndent()
        val m = UpdateSource.parseManifest(raw)
        assertEquals(3, m.versionCode)
        assertEquals("0.3", m.versionName)
        assertEquals("chat-digest.apk", m.apk)
        assertEquals("Fresh UI", m.notes)
        assertEquals("abc123", m.sha256)
        assertEquals("https://github.com/norderan/whatsapp-summary/releases/tag/v0.3", m.releaseUrl)
    }

    @Test fun parsesGitHubApiFallback() {
        val apiJson = """
            {
              "tag_name": "v0.4",
              "html_url": "https://github.com/norderan/whatsapp-summary/releases/tag/v0.4",
              "body": "Bug fixes\nversionCode: 4",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://github.com/norderan/whatsapp-summary/releases/download/v0.4/checksums.txt"
                },
                {
                  "name": "chat-digest.apk",
                  "browser_download_url": "https://github.com/norderan/whatsapp-summary/releases/download/v0.4/chat-digest.apk"
                }
              ]
            }
        """.trimIndent()
        val newer = UpdateSource.parseGitHubReleaseFallback(apiJson, 3, "0.3")
        assertNotNull(newer)
        assertEquals(4, newer.versionCode)
        assertEquals("0.4", newer.versionName)
        assertTrue(newer.apk.endsWith("chat-digest.apk"))

        assertNull(UpdateSource.parseGitHubReleaseFallback(apiJson, 4, "0.4"))
    }

    @Test fun parsesGitHubApiFallbackWithoutVersionCodeUsingSemver() {
        val apiJson = """
            {
              "tag_name": "v0.3.1",
              "body": "Patch release",
              "assets": [
                {
                  "name": "chat-digest.apk",
                  "browser_download_url": "https://github.com/norderan/whatsapp-summary/releases/download/v0.3.1/chat-digest.apk"
                }
              ]
            }
        """.trimIndent()
        assertNotNull(UpdateSource.parseGitHubReleaseFallback(apiJson, 3, "0.3"))
        assertNull(UpdateSource.parseGitHubReleaseFallback(apiJson, 4, "0.4"))
    }

    @Test fun comparesSemverAndChecksNewer() {
        assertTrue(UpdateSource.compareSemver("v0.3", "0.2") > 0)
        assertTrue(UpdateSource.compareSemver("0.10", "0.2") > 0)
        assertTrue(UpdateSource.compareSemver("1.0.0", "0.9.9") > 0)
        assertEquals(0, UpdateSource.compareSemver("v0.3.0-rc1", "0.3"))
        assertTrue(UpdateSource.isNewer(ReleaseManifest(3, "0.3"), 2, "0.2"))
        assertFalse(UpdateSource.isNewer(ReleaseManifest(2, "0.3"), 2, "0.2"))
        assertTrue(UpdateSource.isNewer(ReleaseManifest(0, "0.3"), 2, "0.2"))
    }

    @Test fun verifiesSha256() {
        assertTrue(UpdateSource.verifySha256("deadbeef", null))
        assertTrue(UpdateSource.verifySha256("deadbeef", "  "))
        assertTrue(UpdateSource.verifySha256("DEADBEEF", "deadbeef"))
        assertFalse(UpdateSource.verifySha256("deadbeef", "cafebabe"))
    }
}
