package wasummary

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JobsTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test fun jobStyleDefaultsToPerChatForLegacyJson() {
        val legacy = """
            {
              "id": "job-1",
              "name": "Morning",
              "chats": [{"id": 1, "name": "Family"}]
            }
        """.trimIndent()
        val decoded = json.decodeFromString<Job>(legacy)
        assertEquals(SummaryStyle.PER_CHAT, decoded.style)
    }

    @Test fun jobStyleRoundTripsGeneral() {
        val job = Job(
            id = "job-2",
            name = "All updates",
            chats = listOf(JobChat(1, "Family"), JobChat(2, "Work")),
            style = SummaryStyle.GENERAL,
        )
        val encoded = json.encodeToString(job)
        assertTrue(encoded.contains("\"style\":\"general\""))
        assertEquals(job, json.decodeFromString<Job>(encoded))
    }

    @Test fun systemPromptReflectsSummaryStyle() {
        val perChat = JobRunner.systemPrompt("", SummaryStyle.PER_CHAT)
        assertTrue(perChat.contains("## <chat name exactly as given>"))
        assertTrue(perChat.contains("One section per chat"))

        val general = JobRunner.systemPrompt("", SummaryStyle.GENERAL)
        assertTrue(general.contains("## Summary"))
        assertTrue(general.contains("do NOT split into separate sections per chat"))
        assertFalse(general.contains("## <chat name exactly as given>"))

        val withExtra = JobRunner.systemPrompt("Write in English", SummaryStyle.GENERAL)
        assertTrue(withExtra.contains("Extra instructions from Me"))
        assertTrue(withExtra.contains("Write in English"))
    }
}
