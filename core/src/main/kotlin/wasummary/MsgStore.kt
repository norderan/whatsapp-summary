package wasummary

/** The two places the code runs (Android SQLite, JDBC on the server) each implement this. */
interface SqlDb {
    fun <T> query(sql: String, args: List<Any> = emptyList(), row: (Row) -> T): List<T>
}

interface Row {
    fun str(i: Int): String?
    fun long(i: Int): Long
}

data class Chat(val id: Long, val name: String, val isGroup: Boolean, val lastMessageAt: Long)

data class Message(
    val id: Long,
    val time: Long,          // ms since epoch
    val sender: String,      // display name, "Me", or a phone number
    val text: String,        // already rendered: "[photo] caption", "[voice message]", ...
    val replyTo: String?,    // "Name: quoted text" (shortened), if it's a reply
    val toMe: Boolean,       // mentions Me (not @everyone) or replies to one of my messages
)

/**
 * Reads chats and messages from a decrypted msgstore.db.
 * [contactName] maps a phone number (digits only, with country code) to a saved contact name;
 * on the phone it uses Android contacts, on the server it returns null.
 * [myNumber] is the user's own WhatsApp number (digits, with country code), used to spot mentions of them.
 */
class MsgStore(
    private val db: SqlDb,
    private val contactName: (String) -> String? = { null },
    myNumber: String? = null,
) {
    private val names = HashMap<Long, String>()

    /** jid rows that are "me": the phone-number jid and its LID (through jid_map). */
    private val myJids: List<Long> = myNumber?.filter(Char::isDigit)?.takeIf { it.length >= 8 }?.let { num ->
        db.query(
            """select j._id from jid j where j.server = 's.whatsapp.net' and j.user = ?
               union select jm.lid_row_id from jid_map jm join jid p on p._id = jm.jid_row_id
                     where p.server = 's.whatsapp.net' and p.user = ?""",
            listOf(num, num)
        ) { it.long(0) }
    }.orEmpty()

    /** All chats with at least one message: groups and private chats, most recent first. */
    fun chats(): List<Chat> = db.query(
        """select c._id, c.subject, j.server, j._id, c.last_message_row_id,
                  coalesce((select timestamp from message m where m._id = c.last_message_row_id), 0) as last
           from chat c join jid j on j._id = c.jid_row_id
           where c.hidden = 0 and j.server in ('g.us', 's.whatsapp.net', 'lid') and last > 0
           order by last desc"""
    ) {
        val isGroup = it.str(2) == "g.us"
        val name = if (isGroup) it.str(1)?.trim().orEmpty().ifEmpty { "Unnamed group" } else nameOf(it.long(3))
        Chat(it.long(0), name, isGroup, it.long(5))
    }

    /** How many mentions of Me exist (to confirm the number in Settings is right). */
    fun mentionsOfMeCount(): Int = if (myJids.isEmpty()) 0 else db.query(
        "select count(*) from message_mentions where mention_type is not 1 and jid_row_id in (${myJids.joinToString()})"
    ) { it.long(0).toInt() }.first()

    /** Messages in [chatId] with timestamp > [sinceMs], oldest first. Skips system notices, deleted and empty ones. */
    fun messagesSince(chatId: Long, sinceMs: Long, limit: Int = 3000): List<Message> {
        val mentionsMe = if (myJids.isEmpty()) "0" else
            "exists(select 1 from message_mentions mn where mn.message_row_id = m._id and mn.mention_type is not 1 and mn.jid_row_id in (${myJids.joinToString()}))"
        return db.query(
            """select m._id, m.timestamp, m.from_me, coalesce(m.sender_jid_row_id, 0), m.message_type, m.text_data,
                      mm.media_name, mm.raw_transcription_text, mm.media_duration,
                      q.from_me, coalesce(q.sender_jid_row_id, 0), q.text_data, q.message_type, q.message_row_id,
                      $mentionsMe
               from message m
               left join message_media mm on mm.message_row_id = m._id
               left join message_quoted q on q.message_row_id = m._id
               where m.chat_row_id = ? and m.timestamp > ?
               order by m.timestamp desc
               limit ?""",
            listOf(chatId, sinceMs, limit)
        ) { r ->
            val type = r.long(4).toInt()
            var text = render(type, r.str(5), r.str(6), r.str(7), r.long(8)) ?: return@query null
            val fromMe = r.long(2) == 1L
            val isReply = r.str(13) != null
            val replyToMe = isReply && r.long(9) == 1L && !fromMe
            val reply = if (isReply) {
                val quoted = render(r.long(12).toInt(), r.str(11), null, null, 0) ?: "[message]"
                "${senderName(r.long(10), r.long(9) == 1L)}: ${quoted.shorten(120)}"
            } else null
            // Mentions are stored in the text as "@<number or LID>"; show them as "@Name".
            text = mentionPattern.replace(text) { mt -> "@" + (mentionName(mt.groupValues[1]) ?: mt.groupValues[1]) }
            Message(r.long(0), r.long(1), senderName(r.long(3), fromMe), text, reply, !fromMe && (replyToMe || r.long(14) == 1L))
        }.filterNotNull().reversed()
    }

    private val mentionPattern = Regex("@(\\d{6,20})")

    private fun mentionName(user: String): String? = db.query(
        "select _id from jid where user = ? and server in ('s.whatsapp.net', 'lid') limit 1", listOf(user)
    ) { it.long(0) }.firstOrNull()?.let { if (it in myJids) "Me" else nameOf(it) }

    private fun senderName(jidRow: Long, fromMe: Boolean) = if (fromMe) "Me" else nameOf(jidRow)

    /** LID -> phone number (jid_map) -> saved contact; else the name they set in WhatsApp; else the number. */
    private fun nameOf(jidRow: Long): String = names.getOrPut(jidRow) {
        val info = db.query(
            """select j.server, j.user,
                      (select p.user from jid_map jm join jid p on p._id = jm.jid_row_id where jm.lid_row_id = j._id),
                      (select d.display_name from lid_display_name d where d.lid_row_id = j._id)
               from jid j where j._id = ?""",
            listOf(jidRow)
        ) { listOf(it.str(0), it.str(1), it.str(2), it.str(3)) }.firstOrNull() ?: return@getOrPut "Unknown"
        val (server, user, mappedPhone, displayName) = info
        val phone = if (server == "s.whatsapp.net") user else mappedPhone
        phone?.let { contactName(it) }?.let { return@getOrPut it }
        // For people WhatsApp hides, display_name is just a masked number like "+972∙∙∙∙∙∙∙82": not a name.
        displayName?.trim()?.takeIf { it.isNotEmpty() && '∙' !in it && !it.startsWith("+") }?.let { return@getOrPut it }
        phone?.let { "+$it" } ?: "Unknown"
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
