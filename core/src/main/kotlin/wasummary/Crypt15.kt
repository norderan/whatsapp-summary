package wasummary

import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.io.CipherInputStream
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.InflaterInputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Decrypts a WhatsApp `msgstore.db.crypt15` local backup made with the
 * "64-digit encryption key" option of end-to-end encrypted backups.
 *
 * File layout (single-file backup):
 *   [1 byte header size][optional 0x01 feature flag][protobuf header]
 *   [AES-256-GCM ciphertext of zlib-compressed SQLite][16 byte GCM tag][16 byte MD5 of everything before]
 *
 * Decryption streams, so a ~200 MB backup never has to fit in memory.
 */
object Crypt15 {

    class BadKeyException(msg: String) : Exception(msg)

    /** Accepts the 64 hex digits as WhatsApp shows them (spaces/dashes allowed). */
    fun parseRootKey(text: String): ByteArray {
        val hex = text.filter { !it.isWhitespace() && it != '-' }.lowercase()
        if (hex.length != 64 || hex.any { it !in "0123456789abcdef" }) {
            throw BadKeyException("The key must be exactly 64 hex digits (0-9, a-f); got ${hex.length} characters.")
        }
        return ByteArray(32) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /** WhatsApp's key derivation: HMAC-SHA256 extract with a zero salt, then one expand round. */
    fun backupKey(rootKey: ByteArray): ByteArray {
        val prk = hmac(ByteArray(32), rootKey)
        return hmac(prk, "backup encryption".toByteArray() + byteArrayOf(1))
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data) }

    data class Header(val iv: ByteArray, val dataOffset: Long, val appVersion: String?)

    fun readHeader(file: File): Header = file.inputStream().buffered().use { input ->
        val size = input.read()
        require(size > 0) { "Not a crypt15 file (empty header)" }
        input.mark(1)
        var offset = 1L
        if (input.read() == 1) offset++ else input.reset()
        val proto = input.readNBytes(size)
        require(proto.size == size) { "Truncated header" }
        offset += size
        val fields = Proto.parse(proto)
        val c15 = fields[3] ?: throw IllegalArgumentException(
            if (fields.containsKey(2)) "This is a crypt14 backup (made without the 64-digit key). Turn on the 64-digit key backup in WhatsApp and back up again."
            else "No IV in backup header"
        )
        val iv = Proto.parse(c15)[1] ?: throw IllegalArgumentException("No IV in backup header")
        val version = fields[4]?.let { Proto.parse(it)[1]?.toString(Charsets.UTF_8) }
        Header(iv, offset, version)
    }

    /**
     * Decrypts [backup] into a plain SQLite file at [out].
     * Throws [BadKeyException] if the key is wrong (GCM authentication fails).
     */
    fun decrypt(backup: File, rootKey: ByteArray, out: File) {
        val header = readHeader(backup)
        // Ciphertext + tag run from the end of the header to 16 bytes (the MD5) before the end.
        val cipherLen = backup.length() - header.dataOffset - 16
        require(cipherLen > 16) { "Backup file is too small" }

        val gcm = GCMBlockCipher.newInstance(AESEngine.newInstance())
        gcm.init(false, AEADParameters(KeyParameter(backupKey(rootKey)), 128, header.iv))

        val raw = backup.inputStream().buffered(1 shl 16)
        raw.skipNBytes(header.dataOffset)
        val tmp = File(out.path + ".part")
        try {
            InflaterInputStream(CipherInputStream(Bounded(raw, cipherLen), gcm), java.util.zip.Inflater(), 1 shl 16).use { plain ->
                tmp.outputStream().buffered(1 shl 16).use { plain.copyTo(it, 1 shl 16) }
            }
        } catch (e: Exception) {
            tmp.delete()
            // A wrong key shows up as garbage that zlib rejects, or as a GCM tag failure.
            if (e is java.util.zip.ZipException || e.cause is org.bouncycastle.crypto.InvalidCipherTextException ||
                e is org.bouncycastle.crypto.io.InvalidCipherTextIOException) {
                throw BadKeyException("Could not decrypt the backup: the 64-digit key is wrong, or this backup was made with a different key.")
            }
            throw e
        }
        val magic = tmp.inputStream().use { it.readNBytes(16) }.toString(Charsets.US_ASCII)
        if (!magic.startsWith("SQLite format 3")) {
            tmp.delete()
            throw BadKeyException("Decrypted data is not a database; the key is probably wrong.")
        }
        if (out.exists()) out.delete()
        check(tmp.renameTo(out)) { "Could not move decrypted database into place" }
    }

    private class Bounded(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = super.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }
}

/** Minimal protobuf reader: returns the last value of each length-delimited field, by field number. */
internal object Proto {
    fun parse(buf: ByteArray): Map<Int, ByteArray> {
        val out = HashMap<Int, ByteArray>()
        var i = 0
        fun varint(): Long {
            var shift = 0; var result = 0L
            while (true) {
                val b = buf[i++].toInt() and 0xff
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
        }
        while (i < buf.size) {
            val tag = varint()
            val field = (tag ushr 3).toInt()
            when ((tag and 7).toInt()) {
                0 -> varint()
                1 -> i += 8
                2 -> { val len = varint().toInt(); out[field] = buf.copyOfRange(i, i + len); i += len }
                5 -> i += 4
                else -> error("Unsupported protobuf wire type in backup header")
            }
        }
        return out
    }
}
