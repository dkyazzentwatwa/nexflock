package com.cypher.nexflock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardModeTest {

    @Test
    fun `root is detected from the su file without running it`() {
        assertTrue(RootCheck.hasSu { it == "/sbin/su" })
        assertTrue(RootCheck.hasSu { it == "/system/xbin/su" })
        assertFalse(RootCheck.hasSu { false })
    }

    @Test
    fun `the feed is written for new, better or stale targets only`() {
        val t = FeedThrottle()
        assertTrue(t.shouldWrite("a", 65, 0L))
        assertFalse(t.shouldWrite("a", 65, 1_000L))
        assertFalse(t.shouldWrite("a", 40, 2_000L))
        assertTrue(t.shouldWrite("a", 85, 3_000L))
        assertFalse(t.shouldWrite("a", 85, 62_000L))
        assertTrue(t.shouldWrite("a", 85, 63_000L))
        assertTrue(t.shouldWrite("b", 40, 63_000L))
        t.clear()
        assertTrue(t.shouldWrite("a", 40, 63_001L))
    }
}
