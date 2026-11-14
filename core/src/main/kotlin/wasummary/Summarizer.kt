package wasummary

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class Summarizer(private val llm: OpenRouter, private val language: String = "the main language of the chat") {

    data class Result(val group: String, val messageCount: Int, val summary: String)

    fun summarize(group: String, messages: List<Message>, zone: ZoneId = ZoneId.systemDefault()): Result {
        if (messages.isEmpty()) return Result(group, 0, "No new messages.")
        val summary = llm.generate(systemPrompt(), "Group: $group\n\n" + transcript(messages, zone))
        return Result(group, messages.size, summary)
    }

    fun systemPrompt() = """
        You summarize a WhatsApp group chat for one member, who appears as "Me".
        You get the new messages since their last summary. Write the summary in $language.

        Format (plain text, no markdown headings, no bold):
        • 2–6 short bullets with what actually happened: topics, answers, decisions, news. Merge related messages.
        Then, only if there are any, a line "Needs attention:" followed by bullets for: questions or requests
        addressed to Me or to everyone, deadlines, dates and times of events, exams, payments, links or files
        that look important.

        Rules:
        - Be concise. Skip greetings, thanks, jokes, stickers and small talk unless that is all there is.
        - Keep concrete details: names, dates, times, numbers, places, course numbers.
        - Say who said something when it matters (a lecturer, an admin, someone asking Me directly).
        - Don't invent anything. Media without text is only a label like [photo]; don't guess its content.
        - If nothing in the chat matters, answer with one short line saying so.
    """.trimIndent()

    fun transcript(messages: List<Message>, zone: ZoneId): String {
        val day = DateTimeFormatter.ofPattern("EEE d MMM").withZone(zone)
        val time = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
        val sb = StringBuilder()
        var lastDay = ""
        for (m in messages) {
            val d = day.format(Instant.ofEpochMilli(m.time))
            if (d != lastDay) { sb.append("\n--- ").append(d).append(" ---\n"); lastDay = d }
            sb.append('[').append(time.format(Instant.ofEpochMilli(m.time))).append("] ").append(m.sender)
            if (m.replyTo != null) sb.append(" (replying to ").append(m.replyTo).append(')')
            sb.append(": ").append(m.text).append('\n')
        }
        return sb.toString().trim()
    }
}
