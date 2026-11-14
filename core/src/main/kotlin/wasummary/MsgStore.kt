package wasummary

/** The two places the code runs (Android SQLite, JDBC on the server) each implement this. */
interface SqlDb {
    fun <T> query(sql: String, args: List<Any> = emptyList(), row: (Row) -> T): List<T>
}

interface Row {
    fun str(i: Int): String?
    fun long(i: Int): Long
}

data class Group(val chatId: Long, val name: String, val lastMessageAt: Long)

data class Message(
    val id: Long,
    val time: Long,          // ms since epoch
    val sender: String,      // display name, "Me", or a phone number
    val text: String,        // already rendered: "[photo] caption", "[voice message]", ...
    val replyTo: String?,    // "Name: quoted text" (shortened), if it's a reply
)

/**
 * Reads groups and messages from a decrypted msgstore.db.
 * [contactName] maps a phone number (digits only, with country code) to a saved contact name;
 * on the phone it uses Android contacts, on the server it returns null.
 */
class MsgStore(private val db: SqlDb, private val contactName: (String) -> String? = { null }) {

    fun groups(): List<Group> = db.query(
        """select c._id, c.subject, coalesce((select max(timestamp) from message m where m.chat_row_id = c._id), 0) as last
           from chat c join jid g on g._id = c.jid_row_id
           where g.server = 'g.us' and c.subject is not null and c.hidden = 0
           order by last desc"""
    ) { Group(it.long(0), it.str(1)!!.trim(), it.long(2)) }

    /** Messages in [chatId] with timestamp > [sinceMs], oldest first. Skips system notices, deleted and empty ones. */
    fun messagesSince(chatId: Long, sinceMs: Long, limit: Int = 2000): List<Message> {
        val names = HashMap<Long, String>()
        fun nameOf(jidRow: Long, fromMe: Boolean): String =
            if (fromMe) "Me" else names.getOrPut(jidRow) { resolveName(jidRow) }

        return db.query(
            """select m._id, m.timestamp, m.from_me, coalesce(m.sender_jid_row_id, 0), m.message_type, m.text_data,
                      mm.media_name, mm.raw_transcription_text, mm.media_duration,
                      q.from_me, coalesce(q.sender_jid_row_id, 0), q.text_data, q.message_type
               from message m
               left join message_media mm on mm.message_row_id = m._id
               left join message_quoted q on q.message_row_id = m._id
               where m.chat_row_id = ? and m.timestamp > ?
               order by m.timestamp
               limit ?""",
            listOf(chatId, sinceMs, limit)
        ) { r ->
            val type = r.long(4).toInt()
            val text = render(type, r.str(5), r.str(6), r.str(7), r.long(8)) ?: return@query null
            val reply = r.str(12)?.let {
                val quoted = render(r.long(12).toInt(), r.str(11), null, null, 0) ?: "[message]"
                "${nameOf(r.long(10), r.long(9) == 1L)}: ${quoted.shorten(120)}"
            }
            Message(r.long(0), r.long(1), nameOf(r.long(3), r.long(2) == 1L), text, reply)
        }.filterNotNull()
    }

    /** LID -> phone number (jid_map) -> saved contact; else the name they set in WhatsApp; else the number. */
    private fun resolveName(jidRow: Long): String {
        val info = db.query(
            """select j.server, j.user,
                      (select p.user from jid_map jm join jid p on p._id = jm.jid_row_id where jm.lid_row_id = j._id),
                      (select d.display_name from lid_display_name d where d.lid_row_id = j._id)
               from jid j where j._id = ?""",
            listOf(jidRow)
        ) { listOf(it.str(0), it.str(1), it.str(2), it.str(3)) }.firstOrNull() ?: return "Unknown"
        val (server, user, mappedPhone, displayName) = info
        val phone = if (server == "s.whatsapp.net") user else mappedPhone
        phone?.let { contactName(it) }?.let { return it }
        // For people WhatsApp hides, display_name is just a masked number like "+972∙∙∙∙∙∙∙82": not a name.
        displayName?.trim()?.takeIf { it.isNotEmpty() && '∙' !in it && !it.startsWith("+") }?.let { return it }
        return phone?.let { "+$it" } ?: "Unknown"
    }

    private fun render(type: Int, text: String?, mediaName: String?, transcript: String?, duration: Long): String? {
        val t = text?.trim().orEmpty()
        fun with(label: String) = if (t.isEmpty()) "[$label]" else "[$label] $t"
        return when (type) {
            0 -> t.ifEmpty { null }
            1 -> with("photo")
            2 -> if (!transcript.isNullOrBlank()) "[voice message, transcript] ${transcript.trim()}"
                 else "[voice message${if (duration > 0) ", ${duration}s" else ""}]"
            3 -> with("video")
            4 -> with("contact card")
            5, 16 -> "[location]"
            9 -> "[file: ${mediaName ?: t.ifEmpty { "document" }}]" + if (t.isNotEmpty() && t != mediaName) " $t" else ""
            13 -> with("GIF")
            20 -> "[sticker]"
            42, 43 -> with("view-once media")
            7, 15, 90 -> null   // system notice, deleted message, call
            else -> t.ifEmpty { null }
        }
    }
}

internal fun String.shorten(max: Int) = replace('\n', ' ').let { if (it.length <= max) it else it.take(max - 1) + "…" }
