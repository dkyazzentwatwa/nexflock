package com.cypher.nexflock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ASTM F3411 messages are 25 bytes: type in the high nibble of byte 0. */
class RemoteIdTest {

    companion object {
        /** int32 little-endian as hex. */
        fun le(v: Int): String =
            (0..3).joinToString("") { "%02x".format((v shr (8 * it)) and 0xff) }

        private fun pad(hex: String) = hex.padEnd(50, '0')

        val BASIC_ID = pad("0012" + "ABC123".toByteArray().joinToString("") { "%02x".format(it) })
        val LOCATION = pad("10" + "00".repeat(4) + le(377_700_000) + le(-1_224_100_000))
        val SYSTEM = pad("40" + "00" + le(377_800_000) + le(-1_224_200_000))
    }

    @Test
    fun `bluetooth location message`() {
        val info = RemoteId.fromBleServiceData("0d07$LOCATION")!!
        assertEquals(37.77, info.lat!!, 1e-6)
        assertEquals(-122.41, info.lon!!, 1e-6)
        assertNull(info.operatorLat)
    }

    @Test
    fun `wifi message pack carries id drone and operator`() {
        val info = RemoteId.fromWifiVendorIe("fa0bbc0d01" + "f21903" + BASIC_ID + LOCATION + SYSTEM)!!
        assertEquals("ABC123", info.id)
        assertEquals(37.77, info.lat!!, 1e-6)
        assertEquals(37.78, info.operatorLat!!, 1e-6)
        assertEquals(-122.42, info.operatorLon!!, 1e-6)
    }

    @Test
    fun `zero position means unknown`() {
        val info = RemoteId.fromBleServiceData("0d01" + pad("10"))!!
        assertNull(info.lat)
        assertNull(info.lon)
    }

    @Test
    fun `truncated or foreign data is rejected`() {
        assertNull(RemoteId.fromBleServiceData("0d01" + "1000"))
        assertNull(RemoteId.fromBleServiceData("ff01$LOCATION"))
        assertNull(RemoteId.fromWifiVendorIe("0050f204$LOCATION"))
    }
}
