package com.fatherman.applock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val phone: Map<String, Any> = mapOf(
        "pin" to "aa:bb", "apps" to setOf("a", "b"), "pinned" to setOf("a"), "rule:a" to "steps/any~0~0:PIN",
        "relock:a" to "0,0,0", "opt:a:WAIT_SECONDS" to "40", "opt:a#1:MATH_COUNT" to "4", "notes:a" to true,
        "preview:a" to false, "floating:a" to false, "widgets:a" to true, "code" to "QR:x", "code:a" to "QR:y",
        "sentence" to "s", "sentence:a" to "t", "picked:a" to "1", "accuracy:a" to 90, "library" to "1",
        "textNext" to 2, "text:1" to "Say \"no\"\nnow", "reset:a" to 300, "usedDay:a" to 100L, "used:a" to 5000L
    )

    @Test fun `everything but the PIN comes back`() {
        val text = Backup.write(phone, 123L)
        assertFalse(text.contains("aa:bb"))
        val saved = Backup.read(text)!!
        assertEquals(123L, saved.at)
        assertEquals(phone - "pin", saved.settings)
    }

    @Test fun `a bad or foreign file is refused`() {
        val good = Backup.write(phone, 1)
        assertNull(Backup.read(""))
        assertNull(Backup.read("hello"))
        assertNull(Backup.read("{}"))
        assertNull(Backup.read(good.dropLast(5)))
        assertNull(Backup.read(good.replace("com.fatherman.applock", "com.other")))
        assertNull(Backup.read(good.replace("\"accuracy:a\":90", "\"accuracy:a\":\"90\"")))
        assertNull(Backup.read(good.replace("\"notes:a\"", "\"pin\"")))
    }

    @Test fun `restoring keeps the PIN and the time used today`() {
        val file = Backup.read(Backup.write(phone, 1))!!.settings
        val next = Backup.restored(file, "cc:dd", setOf("b"), mapOf("a" to 9000L, "c" to 70L)) { 100L }
        assertEquals("cc:dd", next["pin"])
        assertEquals(setOf("a"), next["apps"])
        assertEquals(9000L, next["used:a"])
        assertEquals(70L, next["used:c"])
        assertEquals(5000L, Backup.restored(file, null, emptySet(), emptyMap()) { 100L }["used:a"])
        assertFalse("pin" in Backup.restored(file, null, emptySet(), emptyMap()) { 100L })
    }

    @Test fun `tells which app's lock changes`() {
        assertFalse(Backup.differs("a", phone, phone + ("used:a" to 1L)))
        assertTrue(Backup.differs("a", phone, phone + ("opt:a#1:MATH_COUNT" to "1")))
        assertTrue(Backup.differs("a", phone, phone - "rule:a"))
        assertFalse(Backup.differs("b", phone, phone - "rule:a"))
    }

    @Test fun `version label`() {
        assertEquals("v 4.5", Version.label(45, 45))
        assertEquals("v 4.5", Version.label(45, 0))
        assertEquals("v 4.5 / v 4.7 (Old version)", Version.label(45, 47))
        assertEquals("v 0.1", Version.label(1, 47))
        assertEquals(45, Version.build("App Lock - build 45"))
        assertNull(Version.build("App Lock"))
    }
}
