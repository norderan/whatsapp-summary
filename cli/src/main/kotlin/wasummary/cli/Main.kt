package wasummary.cli

import wasummary.Crypt15
import wasummary.OpenRouter
import wasummary.MsgStore
import wasummary.Row
import wasummary.SqlDb
import wasummary.Summarizer
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.ZoneId
import kotlin.system.exitProcess

private val home = System.getProperty("user.home")
private val config = File(home, ".config/wa-summary")
private val backupDir = File(home, "whatsapp-backup")
private val work = File(home, ".cache/wa-summary").apply { mkdirs() }
private val plainDb = File(work, "msgstore.db")
private val zone = ZoneId.of("Asia/Jerusalem")

fun main(args: Array<String>) {
    val a = args.toList()
    when (a.firstOrNull()) {
        "decrypt" -> decrypt()
        "sql" -> sql(a.drop(1).joinToString(" "))
        "groups" -> store { s -> s.groups().take(40).forEach { println("${it.chatId}\t${it.name}") } }
        "show" -> store { s -> println(Summarizer(llm()).transcript(s.messagesSince(a[1].toLong(), since(a)), zone)) }
        "summarize" -> store { s ->
            val msgs = s.messagesSince(a[1].toLong(), since(a))
            val group = s.groups().first { it.chatId == a[1].toLong() }.name
            val lang = a.getOrNull(3) ?: "the main language of the chat"
            val t = System.currentTimeMillis()
            val r = Summarizer(llm(a.getOrNull(4)), lang).summarize(group, msgs, zone)
            println("== ${r.group} — ${r.messageCount} messages (${System.currentTimeMillis() - t} ms)\n${r.summary}")
        }
        "models" -> llm().listModels().sorted().forEach(::println)
        "ping" -> a.drop(1).forEach { m ->
            val t = System.currentTimeMillis()
            val r = runCatching { llm(m).generate("Answer in one word.", "Say hi") }
            println("$m\t${System.currentTimeMillis() - t} ms\t${r.getOrElse { "ERROR " + it.message }}")
        }
        else -> {
            System.err.println(
                """usage: cli decrypt
                  |       cli sql <query>
                  |       cli groups
                  |       cli show <chatId> [hours=24]
                  |       cli summarize <chatId> [hours=24] [language] [model]
                  |       cli models""".trimMargin()
            )
            exitProcess(2)
        }
    }
}

private fun since(a: List<String>) = System.currentTimeMillis() - (a.getOrNull(2)?.toLong() ?: 24) * 3_600_000

private fun llm(model: String? = null) =
    OpenRouter(File(config, "openrouter_key").readText().trim(), model ?: OpenRouter.DEFAULT_MODEL)

private fun decrypt() {
    val backup = backupDir.listFiles { f -> f.name.endsWith(".crypt15") }!!.maxBy { it.lastModified() }
    val key = Crypt15.parseRootKey(File(config, "key").readText())
    val t = System.currentTimeMillis()
    Crypt15.decrypt(backup, key, plainDb)
    println("decrypted ${backup.name} -> $plainDb (${plainDb.length() / 1_000_000} MB) in ${System.currentTimeMillis() - t} ms")
}

private fun connect(): Connection = DriverManager.getConnection("jdbc:sqlite:file:${plainDb.path}?mode=ro")

private fun store(block: (MsgStore) -> Unit) = connect().use { block(MsgStore(JdbcDb(it))) }

private class JdbcDb(private val c: Connection) : SqlDb {
    override fun <T> query(sql: String, args: List<Any>, row: (Row) -> T): List<T> =
        c.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, v -> st.setObject(i + 1, v) }
            st.executeQuery().use { rs ->
                val r = object : Row {
                    override fun str(i: Int): String? = rs.getString(i + 1)
                    override fun long(i: Int): Long = rs.getLong(i + 1)
                }
                buildList { while (rs.next()) add(row(r)) }
            }
        }
}

private fun sql(q: String) = connect().use { c ->
    c.createStatement().executeQuery(q).use { rs: ResultSet ->
        val n = rs.metaData.columnCount
        println((1..n).joinToString(" | ") { rs.metaData.getColumnName(it) })
        while (rs.next()) println((1..n).joinToString(" | ") { rs.getString(it)?.replace("\n", "⏎") ?: "∅" })
    }
}
