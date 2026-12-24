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
        assertTrue(g.blocked("a", 0))
        assertFalse(g.blocked("b", 0))
    }

    @Test fun `stays open while in use, however long`() {
        val g = Gate(a)
        g.unlock("a", 0)
        g.seen(none, 200)
        g.seen(a, 500)
        g.seen(a, 9_000_000)
        assertFalse(g.blocked("a", 9_000_000))
    }

    @Test fun `locks after leaving`() {
        val g = Gate(a)
        g.unlock("a", 0)
        g.seen(a, 500)
        g.seen(setOf("home"), 1000)
        g.seen(a, 4000)
        assertTrue(g.blocked("a", 4000))
    }

    @Test fun `a blink is not leaving`() {
        val g = Gate(a)
        g.unlock("a", 0)
        g.seen(a, 500)
        g.seen(none, 1000)
        g.seen(a, 1800)
        g.seen(a, 60_000)
        assertFalse(g.blocked("a", 60_000))
    }

    @Test fun `waits the chosen time before locking`() {
        val g = Gate(a, 60_000)
        g.unlock("a", 0)
        g.seen(a, 500)
        g.seen(none, 1000)
        g.seen(a, 50_000)
        assertFalse(g.blocked("a", 50_000))
        g.seen(none, 60_000)
        g.seen(none, 90_000)
        g.seen(a, 121_000)
        assertTrue(g.blocked("a", 121_000))
    }

    @Test fun `an unlock that is never used runs out`() {
        val g = Gate(a)
        g.unlock("a", 0)
        g.seen(none, 11_000)
        assertTrue(g.blocked("a", 11_000))
    }

    @Test fun `unlocking one app leaves the other locked`() {
        val g = Gate(setOf("a", "b"))
        g.unlock("a", 0)
        assertTrue(g.blocked("b", 0))
        g.lockAll()
        assertTrue(g.blocked("a", 0))
    }

    @Test fun `known to be locked again before it reopens`() {
        val g = Gate(a)
        g.unlock("a", 0)
        g.seen(a, 500)
        g.seen(none, 1000)
        assertFalse(g.blocked("a", 2000))
        assertTrue(g.blocked("a", 3000))
    }

    @Test fun `keeps looking until an unlocked app has been left`() {
        val g = Gate(a)
        assertFalse(g.watching(0))
        g.unlock("a", 0)
        assertTrue(g.watching(100))
        g.seen(a, 500)
        assertTrue(g.watching(60_000))
        g.seen(none, 61_000)
        assertTrue(g.watching(62_000))
        assertFalse(g.watching(63_000))
        assertTrue(g.blocked("a", 63_000))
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
