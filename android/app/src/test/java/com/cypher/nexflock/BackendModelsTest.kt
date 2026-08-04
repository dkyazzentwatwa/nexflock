package com.cypher.nexflock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendModelsTest {

    // --- ShellCommand ------------------------------------------------------

    @Test
    fun `quote wraps in single quotes`() {
        assertEquals("'abc'", ShellCommand.quote("abc"))
    }

    @Test
    fun `quote escapes embedded single quote via closing-reopening pattern`() {
        // POSIX-safe single-quote-inside-single-quotes: '...'"'"'...'
        assertEquals("'foo'\"'\"'bar'", ShellCommand.quote("foo'bar"))
    }

    @Test
    fun `join produces one opaque token per argument`() {
        val out = ShellCommand.join(listOf("chroot", "/data/local/nhsystem/kali-armhf",
            "/usr/bin/python3", "/usr/local/bin/nhnexflock", "--json", "detect"))
        assertEquals(
            "'chroot' '/data/local/nhsystem/kali-armhf' '/usr/bin/python3' " +
                "'/usr/local/bin/nhnexflock' '--json' 'detect'", out)
    }

    // --- BackendEventParser -----------------------------------------------

    @Test
    fun `parses well-formed line into event and payload`() {
        val e = BackendEventParser.parse(
            """{"event":"detect_tick","elapsed":9,"channel":6}""")!!
        assertEquals("detect_tick", e.name)
        assertEquals(9, e.payload.getInt("elapsed"))
        assertEquals(6, e.payload.getInt("channel"))
    }

    @Test
    fun `defaults event name when missing`() {
        val e = BackendEventParser.parse("""{"foo":1}""")!!
        assertEquals("unknown", e.name)
    }

    @Test
    fun `returns null for non-json lines`() {
        assertNull(BackendEventParser.parse(""))
        assertNull(BackendEventParser.parse("timeout pid 10689 signal 15"))
        assertNull(BackendEventParser.parse("not json at all"))
    }

    @Test
    fun `returns null for malformed json`() {
        assertNull(BackendEventParser.parse("""{"event":"x","broken":"""))
    }

    // --- BackendCommand constants match the on-device paths ---------------

    @Test
    fun `chroot python and backend paths are stable`() {
        assertEquals("/data/local/nhsystem/kali-armhf", BackendCommand.CHROOT)
        assertEquals("/usr/bin/python3", BackendCommand.PYTHON)
        assertEquals("/usr/local/bin/nhnexflock", BackendCommand.BACKEND)
        assertEquals("/usr/local/bin/nexbase", BackendCommand.NEXBASE)
    }

    @Test
    fun `json helper preserves order`() {
        assertTrue(BackendCommand.json("detect", "--channels", "6") ==
            listOf("detect", "--channels", "6"))
    }
}
