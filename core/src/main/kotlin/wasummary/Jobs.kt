package wasummary

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How a digest organizes its summary output across the chosen chats. */
@Serializable
enum class SummaryStyle {
    @SerialName("per_chat") PER_CHAT,
    @SerialName("general") GENERAL,
}

/** A saved (or one-off) summary job: which chats, how far back, when, and how to summarize. */
@Serializable
data class Job(
    val id: String,
    val name: String,
    val chats: List<JobChat>,
    val range: Range = Range.SinceLastRun(),
    val schedule: Schedule? = null,
    val instructions: String = "",
    val model: String? = null,            // null = default model from Settings
    val notify: Boolean = true,
    /** For [Range.SinceLastRun]: time of the newest message covered by the last successful run. */
    val coveredUntil: Long? = null,
    val style: SummaryStyle = SummaryStyle.PER_CHAT,
)

/** Chat id plus the name at the time it was picked, so the job list reads well without opening a backup. */
@Serializable
data class JobChat(val id: Long, val name: String)

@Serializable
sealed interface Range {
    /** Everything since the previous run; the first run looks back [firstRunHours]. */
    @Serializable @SerialName("since_last_run")
    data class SinceLastRun(val firstRunHours: Int = 24) : Range

    @Serializable @SerialName("last_hours")
    data class LastHours(val hours: Int) : Range
}

/** Runs at [hour]:[minute] on [days] (1 = Monday ... 7 = Sunday). */
@Serializable
data class Schedule(val hour: Int, val minute: Int, val days: Set<Int> = (1..7).toSet())

/** Saved after every run: what the history screen shows. */
@Serializable
data class RunResult(
    val jobId: String,
    val jobName: String,
    val ranAt: Long,
    val sinceMs: Long,
    val untilMs: Long,                    // newest message in the backup that was read
    val chats: List<ChatCount>,
    val summary: String,                  // markdown: "## For you", then "## <chat>" sections
    val model: String,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val costUsd: Double? = null,
    val error: String? = null,
)

@Serializable
data class ChatCount(val name: String, val messages: Int, val toMe: Int)

class JobRunner(private val store: MsgStore, private val zone: ZoneId = ZoneId.systemDefault()) {

    class Batch(val chat: JobChat, val messages: List<Message>)

    class Plan(val job: Job, val sinceMs: Long, val untilMs: Long, val batches: List<Batch>, val transcript: String) {
        val messageCount get() = batches.sumOf { it.messages.size }
        val toMeCount get() = batches.sumOf { b -> b.messages.count { it.toMe } }
        /** Rough token count: measured ~2 characters per token on Hebrew chats. */
        val estInputTokens get() = (transcript.length + SYSTEM_PROMPT_CHARS) / 2L
        val estOutputTokens get() = if (messageCount == 0) 0L else when (job.style) {
            SummaryStyle.PER_CHAT -> 250L + 200L * batches.count { it.messages.isNotEmpty() }
            SummaryStyle.GENERAL -> 350L + 60L * batches.count { it.messages.isNotEmpty() }
        }
        fun estCost(m: OpenRouter.ModelInfo) = estInputTokens * m.inputPrice + estOutputTokens * m.outputPrice
    }

    /** Reads the messages a run would cover, without calling the AI. Cheap; used for the cost preview. */
    fun plan(job: Job, now: Long = System.currentTimeMillis()): Plan {
        val since = when (val r = job.range) {
            is Range.LastHours -> now - r.hours * 3_600_000L
            is Range.SinceLastRun -> job.coveredUntil ?: (now - r.firstRunHours * 3_600_000L)
        }
        val batches = job.chats.map { Batch(it, store.messagesSince(it.id, since)) }
        val until = batches.flatMap { it.messages }.maxOfOrNull { it.time } ?: since
        return Plan(job, since, until, batches, transcript(batches))
    }

    fun run(plan: Plan, llm: OpenRouter, now: Long = System.currentTimeMillis()): RunResult {
        val counts = plan.batches.map { b -> ChatCount(b.chat.name, b.messages.size, b.messages.count { it.toMe }) }
        fun result(summary: String, c: OpenRouter.Completion? = null, error: String? = null) = RunResult(
            plan.job.id, plan.job.name, now, plan.sinceMs, plan.untilMs, counts, summary,
            c?.model ?: llm.model, c?.inputTokens ?: 0, c?.outputTokens ?: 0, c?.costUsd, error,
        )
        if (plan.messageCount == 0) return result("No new messages.")
        return try {
            val c = llm.generate(systemPrompt(plan.job.instructions, plan.job.style), plan.transcript)
            result(c.text, c)
        } catch (e: Exception) {
            result("", error = e.message ?: e.toString())
        }
    }

    fun transcript(batches: List<Batch>): String {
        val day = DateTimeFormatter.ofPattern("EEE d MMM").withZone(zone)
        val time = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
        val sb = StringBuilder()
        for (b in batches.filter { it.messages.isNotEmpty() }) {
            sb.append("\n===== CHAT: ").append(b.chat.name).append(" — ").append(b.messages.size).append(" new messages =====\n")
            var lastDay = ""
            for (m in b.messages) {
                val d = day.format(Instant.ofEpochMilli(m.time))
                if (d != lastDay) { sb.append("--- ").append(d).append(" ---\n"); lastDay = d }
                sb.append('[').append(time.format(Instant.ofEpochMilli(m.time))).append("] ")
                if (m.toMe) sb.append("⟪TO ME⟫ ")
                sb.append(m.sender)
                if (m.replyTo != null) sb.append(" (replying to ").append(m.replyTo).append(')')
                sb.append(": ").append(m.text).append('\n')
            }
        }
        return sb.toString().trim()
    }

    companion object {
        private const val SYSTEM_PROMPT_CHARS = 2000

        fun systemPrompt(instructions: String, style: SummaryStyle = SummaryStyle.PER_CHAT): String = buildString {
            when (style) {
                SummaryStyle.PER_CHAT -> append(
                    """
                    You summarize WhatsApp chats for one person, who appears as "Me".
                    You get the new messages since their last summary, grouped by chat ("===== CHAT: <name> ... =====").
                    Lines marked ⟪TO ME⟫ mention Me directly or reply to one of my messages.

                    Output markdown in exactly this shape:
                    ## For you
                    (Only if there are ⟪TO ME⟫ lines: one bullet each — who, which chat, what they want, and whether
                    someone already answered. Leave this section out entirely if there are none.)

                    ## <chat name exactly as given>
                    - 1–6 short bullets with what actually happened: topics, answers, decisions, news. Merge related messages.
                    - Then, only if any: "**Needs attention:**" followed by bullets for questions or requests to everyone,
                      deadlines, dates and times of events, exams, payments, and links or files that look important.
                    (One section per chat, in the order given. Skip chats where nothing worth reading happened, or
                    write a single bullet saying so.)

                    Rules:
                    - Write each chat's section in that chat's main language, unless the extra instructions say otherwise.
                    - Be concise. Skip greetings, thanks, jokes, stickers and small talk unless that is all there is.
                    - Keep concrete details: names, dates, times, numbers, places, course numbers.
                    - Say who said something when it matters (a lecturer, an admin, someone asking Me directly).
                    - Don't invent anything. Media without text is only a label like [photo]; don't guess its content.
                    """.trimIndent()
                )
                SummaryStyle.GENERAL -> append(
                    """
                    You summarize WhatsApp chats for one person, who appears as "Me".
                    You get the new messages since their last summary, grouped by chat ("===== CHAT: <name> ... =====").
                    Lines marked ⟪TO ME⟫ mention Me directly or reply to one of my messages.

                    Output markdown in exactly this shape:
                    ## For you
                    (Only if there are ⟪TO ME⟫ lines: one bullet each — who, which chat, what they want, and whether
                    someone already answered. Leave this section out entirely if there are none.)

                    ## Summary
                    - One combined overview across all chats — do NOT split into separate sections per chat.
                    - 3–10 short bullets covering the main topics, answers, decisions, and news across all chats. Merge related messages and mention the chat name in parentheses only when helpful for context.
                    - Then, only if any: "**Needs attention:**" followed by bullets for questions or requests to everyone,
                      deadlines, dates and times of events, exams, payments, and links or files that look important.
                    (If nothing worth reading happened across all chats, write a single bullet saying so.)

                    Rules:
                    - Write the summary in the main language used across the chats, unless the extra instructions say otherwise.
                    - Be concise. Skip greetings, thanks, jokes, stickers and small talk unless that is all there is.
                    - Keep concrete details: names, dates, times, numbers, places, course numbers.
                    - Say who said something when it matters (a lecturer, an admin, someone asking Me directly).
                    - Don't invent anything. Media without text is only a label like [photo]; don't guess its content.
                    """.trimIndent()
                )
            }
            if (instructions.isNotBlank()) {
                append("\n\nExtra instructions from Me (they override the rules above):\n").append(instructions.trim())
            }
        }
    }
}
