package com.fatherman.applock

import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.fatherman.applock.Step.MATH
import com.fatherman.applock.Step.PIN
import com.fatherman.applock.Step.THUMB
import com.fatherman.applock.Step.WAIT

class RuleTest {
    private fun rule(every: Boolean, vararg g: Group) = Rule(every, g.toList())
    private fun any(vararg s: Step) = Group(false, s.toList())
    private fun all(vararg s: Step) = Group(true, s.toList())

    @Test fun `this or that`() {
        val r = rule(false, any(PIN, MATH))
        assertFalse(r.met(emptySet()))
        assertTrue(r.met(setOf(MATH)))
    }

    @Test fun `this or that, and this or that`() {
        val r = rule(true, any(PIN, THUMB), any(MATH, WAIT))
        assertFalse(r.met(setOf(PIN, THUMB)))
        assertTrue(r.met(setOf(THUMB, WAIT)))
    }

    @Test fun `this and that, or this and that`() {
        val r = rule(false, all(PIN, MATH), all(THUMB, WAIT))
        assertFalse(r.met(setOf(PIN, WAIT)))
        assertTrue(r.met(setOf(THUMB, WAIT)))
        assertEquals("(App PIN and Math problems) or (Thumbprint and Wait 30 seconds)", r.words())
    }

    @Test fun `saving and loading keeps the rule`() {
        val r = rule(true, any(PIN, THUMB), all(MATH, WAIT))
        assertEquals(r, Rule.load(r.save()))
        assertEquals(Rule.DEFAULT, Rule.load(null))
        assertEquals(Rule.DEFAULT, Rule.load("any/any:NOPE"))
    }

    @Test fun `an empty rule opens nothing`() {
        assertFalse(rule(true).met(setOf(PIN)))
        assertFalse(rule(true, any()).met(setOf(PIN)))
    }

    @Test fun `a way the phone cannot do becomes the PIN`() {
        val r = rule(true, any(THUMB, PIN), all(THUMB, MATH)).usable { it != THUMB }
        assertEquals(rule(true, any(PIN), all(PIN, MATH)), r)
    }

    @Test fun `typed sentence must match`() {
        assertEquals(100, accuracy("I\u2019m doomscrolling. ", "I'm doomscrolling."))
        assertEquals(94, accuracy("i'm doomscrolling.", "I'm doomscrolling."))
        assertEquals(0, accuracy("", ""))
    }

    @Test fun `picked minutes run out even while in use`() {
        val g = Gate(setOf("a"))
        g.unlock("a", 0, 60_000)
        g.seen(setOf("a"), 500)
        assertFalse(g.blocked("a", 59_000))
        assertEquals(60_000L, g.nextEnd(59_000))
        assertTrue(g.blocked("a", 60_000))
        g.seen(setOf("a"), 60_000)
        assertNull(g.nextEnd(61_000))
    }

    @Test fun `codes are read both ways up`() {
        for (format in listOf(BarcodeFormat.QR_CODE, BarcodeFormat.EAN_13)) {
            val text = "4006381333931"
            val w = 400
            val h = 300
            val m = MultiFormatWriter().encode(text, format, w, h)
            val light = ByteArray(w * h) { if (m.get(it % w, it / w)) 0 else -1 }
            assertEquals("$format:$text", Codes.read(light, w, h))
            val turned = Codes.turn(light, w, h)
            assertEquals("$format:$text", Codes.read(Codes.turn(turned, h, w), w, h))
            assertEquals("$format:$text", Codes.read(Codes.turn(Codes.turn(Codes.turn(turned, h, w), w, h), h, w), w, h))
        }
    }
}
