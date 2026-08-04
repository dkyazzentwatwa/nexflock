package com.cypher.nexflock

import android.util.Log
import org.json.JSONObject

/**
 * Root-writes NDJSON records into /sdcard/sandbox/feeds/nexflock-<phone>.ndjson
 * so the phone's nexbase index picks them up on the next `nexbase --json
 * index` (which [NexbaseIndexer] triggers). One `su` process per batch.
 *
 * Best-effort by design: failures are logged but never crash the detection
 * pipeline. If the write silently drops, the on-device debugging path is
 * `adb shell "su -c 'cat /sdcard/sandbox/feeds/nexflock-*.ndjson | wc -l'"`.
 */
class NexbaseFeedWriter(private val phoneId: String = DEFAULT_PHONE_ID) {

    /** The feed file this writer appends to. */
    val feedPath: String get() = feedPathFor(phoneId)

    /** Append records for a single scored detection. Batches sighting/ble +
     *  alert + timeline into one `su` invocation. */
    fun appendDetection(det: com.cypher.nexflock.ui.state.Detection): Boolean =
        append(NexflockFeedRecords.recordsFor(det, phoneId, includeAlert = true))

    fun append(records: List<JSONObject>): Boolean {
        if (records.isEmpty()) return true
        return try {
            val parent = feedPath.substringBeforeLast('/')
            val cmd = "mkdir -p ${ShellCommand.quote(parent)} && " +
                "cat >> ${ShellCommand.quote(feedPath)}"
            val proc = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true).start()
            proc.outputStream.buffered().use { out ->
                records.forEach { r ->
                    out.write(r.toString().toByteArray())
                    out.write(NEWLINE)
                }
            }
            val rc = proc.waitFor()
            if (rc != 0) Log.w(TAG, "feed append rc=$rc for $feedPath")
            rc == 0
        } catch (e: Exception) {
            Log.w(TAG, "feed append failed for $feedPath", e)
            false
        }
    }

    companion object {
        private const val TAG = "NexbaseFeedWriter"
        private val NEWLINE = "\n".toByteArray()
        const val DEFAULT_PHONE_ID = "phone1"
        fun feedPathFor(phoneId: String): String =
            "/sdcard/sandbox/feeds/nexflock-$phoneId.ndjson"
    }
}
