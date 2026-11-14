package wasummary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class Crypt15Test {
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test fun derivesSameKeyAsWaCryptTools() {
        // Reference value from wa-crypt-tools: Key15(key=bytes(range(32))).get()
        val root = ByteArray(32) { it.toByte() }
        assertEquals("4e54c0777a7214dfdf0af5b6e153acfa2fbdac603fea6fd1630b824e5c29eef5", Crypt15.backupKey(root).hex())
    }

    @Test fun parsesKeyWithSpaces() {
        val text = (0 until 32).joinToString("") { "%02x".format(it) }.chunked(4).joinToString(" ")
        assertEquals((0 until 32).joinToString("") { "%02x".format(it) }, Crypt15.parseRootKey(text).hex())
    }

    @Test fun rejectsShortKey() {
        assertFailsWith<Crypt15.BadKeyException> { Crypt15.parseRootKey("abcd") }
    }
}
