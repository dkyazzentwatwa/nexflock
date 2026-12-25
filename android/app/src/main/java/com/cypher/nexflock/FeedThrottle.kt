package com.cypher.nexflock

/** Each feed write spawns a root shell, and a beacon repeats many times a second. */
class FeedThrottle(private val everyMs: Long = 60_000L) {
    private class Written(val confidence: Int, val atMs: Long)

    private val written = HashMap<String, Written>()

    @Synchronized
    fun shouldWrite(key: String, confidence: Int, nowMs: Long): Boolean {
        val last = written[key]
        if (last != null && confidence <= last.confidence && nowMs - last.atMs < everyMs) return false
        written[key] = Written(confidence, nowMs)
        return true
    }

    @Synchronized
    fun clear() = written.clear()
}
