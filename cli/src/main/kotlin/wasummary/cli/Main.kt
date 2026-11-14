package wasummary.cli

import wasummary.Crypt15
import wasummary.OpenRouter
import wasummary.MsgStore
import wasummary.Row
import wasummary.SqlDb
import wasummary.Job
import wasummary.JobChat
import wasummary.JobRunner
import wasummary.Range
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
        "chats" -> store { s -> s.chats().take(60).forEach { println("${it.id}\t${if (it.isGroup) "group" else "chat "}\t${it.name}") } }
        "mentions" -> store { s -> println("mentions of me: ${s.mentionsOfMeCount()}") }
        "show" -> store { s -> println(JobRunner(s, zone).plan(job(s, a)).transcript) }
        "run" -> store { s ->
            val llm = llm(a.getOrNull(4)?.ifBlank { null })
            val runner = JobRunner(s, zone)
            val plan = runner.plan(job(s, a))
            val info = llm.listModels().firstOrNull { it.id == llm.model }
            println("== ${plan.messageCount} messages (${plan.toMeCount} to me), ~${plan.estInputTokens} tokens in" +
                (info?.let { ", est. cost $" + "%.4f".format(plan.estCost(it)) } ?: ""))
            val t = System.currentTimeMillis()
            val r = runner.run(plan, llm)
            println("== ${r.model}: ${r.inputTokens} in / ${r.outputTokens} out, cost $${r.costUsd}, ${System.currentTimeMillis() - t} ms")
            println(r.error ?: r.summary)
        }
        "models" -> llm().listModels().sortedBy { it.id }.forEach { println("${it.id}\t${it.inputPrice * 1e6}\t${it.outputPrice * 1e6}") }
        "credits" -> println(llm().credits())
        "ping" -> a.drop(1).forEach { m ->
            val t = System.currentTimeMillis()
            val r = runCatching { llm(m).generate("Answer in one word.", "Say hi").text }
            println("$m\t${System.currentTimeMillis() - t} ms\t${r.getOrElse { "ERROR " + it.message }}")
        }
        else -> {
            System.err.println(
                """usage: cli decrypt | chats | mentions | models | credits | ping <model...>
                  |       cli sql <query>
                  |       cli show <chatId,chatId,...> [hours=24]
                  |       cli run  <chatId,chatId,...> [hours=24] [instructions] [model]
                  |  (set WA_ME=<your number> to mark mentions of you)""".trimMargin()
            )
            exitProcess(2)
        }
    }
}

private fun job(s: MsgStore, a: List<String>): Job {
    val names = s.chats().associateBy { it.id }
    val ids = a[1].split(",").map { it.trim().toLong() }
    return Job("cli", "CLI test", ids.map { JobChat(it, names[it]?.name ?: "chat $it") },
        Range.LastHours(a.getOrNull(2)?.toInt() ?: 24), instructions = a.getOrNull(3).orEmpty())
}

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

private fun store(block: (MsgStore) -> Unit) = connect().use { block(MsgStore(JdbcDb(it), myNumber = System.getenv("WA_ME"))) }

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
