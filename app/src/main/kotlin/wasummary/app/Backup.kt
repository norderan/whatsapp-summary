package wasummary.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.ContactsContract
import android.provider.DocumentsContract
import wasummary.Crypt15
import wasummary.MsgStore
import wasummary.Row
import wasummary.SqlDb
import java.io.File

/** Newest WhatsApp backup in the folder the user picked, decrypted into private app storage. */
class Backup(private val context: Context, private val repo: Repo) {

    data class Info(val name: String, val modified: Long, val size: Long, val uri: Uri)

    class SetupException(msg: String) : Exception(msg)

    private val dbFile = File(context.noBackupFilesDir, "msgstore.db")
    private val marker = context.getSharedPreferences("backup", Context.MODE_PRIVATE)
    private var open: Pair<String, SQLiteDatabase>? = null
    private val contacts = Contacts(context)

    /** Finds msgstore*.crypt15 in the picked folder (or its "Databases" subfolder). */
    fun newest(): Info? {
        val tree = repo.folderUri ?: return null
        fun list(docId: String): List<Triple<String, String, Info?>> {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val cols = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            return context.contentResolver.query(children, cols, null, null, null)?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        val id = c.getString(0); val name = c.getString(1) ?: ""
                        val isDir = c.getString(4) == DocumentsContract.Document.MIME_TYPE_DIR
                        val info = if (isDir) null else Info(name, c.getLong(2), c.getLong(3), DocumentsContract.buildDocumentUriUsingTree(tree, id))
                        add(Triple(id, name, info))
                    }
                }
            }.orEmpty()
        }
        return try {
            val root = list(DocumentsContract.getTreeDocumentId(tree))
            val files = root.mapNotNull { it.third }.filter { it.isBackup() }.ifEmpty {
                root.firstOrNull { it.third == null && it.second == "Databases" }?.let { d -> list(d.first).mapNotNull { it.third }.filter { it.isBackup() } }.orEmpty()
            }
            files.maxByOrNull { it.modified }
        } catch (e: SecurityException) {
            null
        }
    }

    private fun Info.isBackup() = name.startsWith("msgstore") && name.endsWith(".crypt15")

    /** Decrypts the newest backup if it changed since last time, and opens it. */
    @Synchronized
    fun open(): Pair<MsgStore, Info> {
        if (repo.folderUri == null) throw SetupException("Choose the WhatsApp backup folder in Settings.")
        val key = repo.backupKey ?: throw SetupException("Enter the 64-digit backup key in Settings.")
        val info = newest() ?: throw SetupException(
            "No msgstore.db.crypt15 in the chosen folder. Pick Android/media/com.whatsapp/WhatsApp/Databases, " +
                "and make sure the 64-digit-key backup is turned on in WhatsApp."
        )
        val id = "${info.name}|${info.modified}|${info.size}"
        if (open?.first != id) {
            open?.second?.close(); open = null
            if (marker.getString("decrypted", null) != id || !dbFile.exists()) {
                val tmp = File(context.cacheDir, "backup.crypt15")
                try {
                    context.contentResolver.openInputStream(info.uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 16) } }
                    Crypt15.decrypt(tmp, Crypt15.parseRootKey(key), dbFile)
                } finally {
                    tmp.delete()
                }
                marker.edit().putString("decrypted", id).apply()
            }
            open = id to SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        }
        return MsgStore(AndroidDb(open!!.second), contacts::name, repo.myNumber) to info
    }

    /** Forget the decrypted copy (e.g. after the key changes). */
    @Synchronized
    fun reset() {
        open?.second?.close(); open = null
        dbFile.delete(); marker.edit().clear().apply()
    }
}

/** Android SQLite behind the core's SqlDb interface. Numbers are inlined so LIMIT and integer compares behave. */
class AndroidDb(private val db: SQLiteDatabase) : SqlDb {
    override fun <T> query(sql: String, args: List<Any>, row: (Row) -> T): List<T> {
        val sb = StringBuilder(); val bind = ArrayList<String>(); var i = 0
        for (ch in sql) {
            if (ch == '?') {
                when (val a = args[i++]) {
                    is Number -> sb.append(a.toLong())
                    else -> { sb.append('?'); bind += a.toString() }
                }
            } else sb.append(ch)
        }
        return db.rawQuery(sb.toString(), bind.toTypedArray()).use { c ->
            val r = object : Row {
                override fun str(i: Int): String? = if (c.isNull(i)) null else c.getString(i)
                override fun long(i: Int): Long = if (c.isNull(i)) 0 else c.getLong(i)
            }
            buildList { while (c.moveToNext()) add(row(r)) }
        }
    }
}

/** Phone number -> saved contact name, if contacts permission was given. */
class Contacts(private val context: Context) {
    private val cache = HashMap<String, String?>()

    fun name(number: String): String? {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return cache.getOrPut(number) {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode("+$number"))
            runCatching {
                context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull()
        }
    }
}
