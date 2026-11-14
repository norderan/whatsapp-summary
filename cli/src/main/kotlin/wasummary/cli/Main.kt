package wasummary.cli

import wasummary.Crypt15
import java.io.File
import java.sql.DriverManager
import kotlin.system.exitProcess

private val home = System.getProperty("user.home")
private val config = File(home, ".config/wa-summary")
private val backupDir = File(home, "whatsapp-backup")
private val work = File(home, ".cache/wa-summary").apply { mkdirs() }
private val plainDb = File(work, "msgstore.db")

fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        "decrypt" -> decrypt()
        "sql" -> sql(args.drop(1).joinToString(" "))
        else -> {
            System.err.println("usage: cli decrypt | sql <query>")
            exitProcess(2)
        }
    }
}

private fun decrypt() {
    val backup = backupDir.listFiles { f -> f.name.endsWith(".crypt15") }!!.maxBy { it.lastModified() }
    val key = Crypt15.parseRootKey(File(config, "key").readText())
    val t = System.currentTimeMillis()
    Crypt15.decrypt(backup, key, plainDb)
    println("decrypted ${backup.name} -> $plainDb (${plainDb.length() / 1_000_000} MB) in ${System.currentTimeMillis() - t} ms")
}

private fun sql(q: String) {
    DriverManager.getConnection("jdbc:sqlite:file:${plainDb.path}?mode=ro").use { c ->
        c.createStatement().executeQuery(q).use { rs ->
            val n = rs.metaData.columnCount
            println((1..n).joinToString(" | ") { rs.metaData.getColumnName(it) })
            while (rs.next()) println((1..n).joinToString(" | ") { rs.getString(it)?.replace("\n", "⏎") ?: "∅" })
        }
    }
}
