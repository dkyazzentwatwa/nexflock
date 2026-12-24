package com.cypher.nexflock

/** What a drone says about itself. Any field may be absent. */
data class RemoteIdInfo(
    val id: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val operatorLat: Double? = null,
    val operatorLon: Double? = null,
)

/**
 * ASTM F3411 (Remote ID) decoder, following the opendroneid message layout:
 * 25-byte messages, type in the high nibble of byte 0, positions as
 * little-endian int32 in 1e-7 degrees.
 */
object RemoteId {
    private const val SIZE = 25
    private const val BASIC_ID = 0x0
    private const val LOCATION = 0x1
    private const val SYSTEM = 0x4
    private const val PACK = 0xF

    /** Service data of UUID 0xFFFA: app code 0x0D, counter, one message or pack. */
    fun fromBleServiceData(hex: String): RemoteIdInfo? {
        val b = bytes(hex)
        if (b.size < 2 || b[0].toInt() != 0x0D) return null
        return decode(b.copyOfRange(2, b.size))
    }

    /** Vendor element FA:0B:BC type 0x0D: counter, then a message pack. */
    fun fromWifiVendorIe(hex: String): RemoteIdInfo? {
        if (!hex.lowercase().startsWith("fa0bbc0d")) return null
        val b = bytes(hex)
        if (b.size < 5) return null
        return decode(b.copyOfRange(5, b.size))
    }

    private fun decode(b: ByteArray): RemoteIdInfo? {
        if (b.isEmpty()) return null
        if (type(b, 0) == PACK) {
            if (b.size < 3 || b[1].toInt() != SIZE) return null
            var info: RemoteIdInfo? = null
            for (i in 0 until (b[2].toInt() and 0xff)) {
                val start = 3 + i * SIZE
                if (start + SIZE > b.size) break
                info = merge(info, message(b.copyOfRange(start, start + SIZE)))
            }
            return info
        }
        return if (b.size >= SIZE) message(b.copyOfRange(0, SIZE)) else null
    }

    private fun message(m: ByteArray): RemoteIdInfo = when (type(m, 0)) {
        BASIC_ID -> RemoteIdInfo(
            id = String(m, 2, 20, Charsets.US_ASCII).trim { it <= ' ' }.ifEmpty { null })
        LOCATION -> position(m, 5).let { RemoteIdInfo(lat = it?.first, lon = it?.second) }
        SYSTEM -> position(m, 2).let { RemoteIdInfo(operatorLat = it?.first, operatorLon = it?.second) }
        else -> RemoteIdInfo()
    }

    private fun merge(a: RemoteIdInfo?, b: RemoteIdInfo): RemoteIdInfo =
        if (a == null) b else RemoteIdInfo(
            id = b.id ?: a.id, lat = b.lat ?: a.lat, lon = b.lon ?: a.lon,
            operatorLat = b.operatorLat ?: a.operatorLat,
            operatorLon = b.operatorLon ?: a.operatorLon)

    private fun type(b: ByteArray, at: Int) = (b[at].toInt() and 0xf0) shr 4

    /** (lat, lon), or null when unset (0,0) or out of range. */
    private fun position(m: ByteArray, at: Int): Pair<Double, Double>? {
        val lat = int32(m, at) / 1e7
        val lon = int32(m, at + 4) / 1e7
        if (lat == 0.0 && lon == 0.0) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return lat to lon
    }

    private fun int32(b: ByteArray, at: Int): Int =
        (0..3).fold(0) { acc, i -> acc or ((b[at + i].toInt() and 0xff) shl (8 * i)) }

    private fun bytes(hex: String): ByteArray = ByteArray(hex.length / 2) {
        (hex.substring(it * 2, it * 2 + 2).toIntOrNull(16) ?: 0).toByte()
    }
}
