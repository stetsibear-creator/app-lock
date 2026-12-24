package com.fatherman.applock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GateTest {
    private val none = emptySet<String>()
    private val a = setOf("a")

    @Test fun `only chosen apps are blocked`() {
        val g = Gate(a)
        assertTrue(g.blocked("a"))
        assertFalse(g.blocked("b"))
    }

    @Test fun `stays open while in use, however long`() {
        val g = Gate(a)
        g.unlock("a", 0)
        g.seen(none, 200)
        g.seen(a, 500)
        g.seen(a, 9_000_000)
        assertFalse(g.blocked("a"))
    }

    @Test fun `locks after leaving`() {
        val g = Gate(a)
        g.unlock("a", 0)
        g.seen(a, 500)
        g.seen(setOf("home"), 1000)
        g.seen(a, 4000)
        assertTrue(g.blocked("a"))
    }

    @Test fun `a blink is not leaving`() {
        val g = Gate(a)
        g.unlock("a", 0)
        g.seen(a, 500)
        g.seen(none, 1000)
        g.seen(a, 1800)
        g.seen(a, 60_000)
        assertFalse(g.blocked("a"))
    }

    @Test fun `waits the chosen time before locking`() {
        val g = Gate(a, 60_000)
        g.unlock("a", 0)
        g.seen(a, 500)
        g.seen(none, 1000)
        g.seen(a, 50_000)
        assertFalse(g.blocked("a"))
        g.seen(none, 60_000)
        g.seen(none, 90_000)
        g.seen(a, 121_000)
        assertTrue(g.blocked("a"))
    }

    @Test fun `an unlock that is never used runs out`() {
        val g = Gate(a)
        g.unlock("a", 0)
        g.seen(none, 11_000)
        assertTrue(g.blocked("a"))
    }

    @Test fun `unlocking one app leaves the other locked`() {
        val g = Gate(setOf("a", "b"))
        g.unlock("a", 0)
        assertTrue(g.blocked("b"))
        g.lockAll()
        assertTrue(g.blocked("a"))
    }

    @Test fun `pin check`() {
        val saved = PinHash.make("0427")
        assertTrue(PinHash.matches("0427", saved))
        assertFalse(PinHash.matches("0428", saved))
        assertFalse(PinHash.matches("0427", ""))
        assertFalse(saved.contains("0427:"))
        assertNotEquals(saved, PinHash.make("0427"))
    }
}
