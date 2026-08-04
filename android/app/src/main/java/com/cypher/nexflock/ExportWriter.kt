package com.cypher.nexflock

import android.util.Log
import com.cypher.nexflock.ui.state.ExportResult

/**
 * Root-writes an export payload to /sdcard/nexflock/exports/ via `su -c`.
 * We can't use plain FileWriter to /sdcard because Nexus 5 on Android 6
 * grants WRITE_EXTERNAL_STORAGE the permission but not the sdcard_rw gid
 * (see nexus5-external-storage-eacces memory). The same shell-out pattern
 * NexbaseFeedWriter uses for the feed file.
 */
object ExportWriter {
    private const val TAG = "ExportWriter"
    const val EXPORT_DIR = "/sdcard/nexflock/exports"

    fun writeText(basename: String, ext: String, content: String): ExportResult {
        val path = "$EXPORT_DIR/$basename.$ext"
        val cmd = "mkdir -p ${ShellCommand.quote(EXPORT_DIR)} && " +
            "cat > ${ShellCommand.quote(path)}"
        return try {
            val proc = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true).start()
            val bytes = content.toByteArray()
            proc.outputStream.buffered().use { it.write(bytes) }
            val rc = proc.waitFor()
            if (rc == 0) {
                ExportResult(ok = true, path = path, bytes = bytes.size.toLong())
            } else {
                Log.w(TAG, "write rc=$rc for $path")
                ExportResult(ok = false, path = path, bytes = 0,
                    message = "su exit rc=$rc")
            }
        } catch (e: Exception) {
            Log.w(TAG, "write failed for $path", e)
            ExportResult(ok = false, path = path, bytes = 0,
                message = e.message ?: "unknown error")
        }
    }

    /** Copy a file that lives inside the chroot (e.g. a per-session pcap
     *  under /root/nexflock/) out to /sdcard/nexflock/exports/. Uses
     *  `su -c "cp"` for the same reason (root + no sdcard_rw for the app). */
    fun copyFromChroot(chrootPath: String, basename: String,
                        ext: String): ExportResult {
        val target = "$EXPORT_DIR/$basename.$ext"
        val fullSrc = "${BackendCommand.CHROOT}$chrootPath"
        val cmd = "mkdir -p ${ShellCommand.quote(EXPORT_DIR)} && " +
            "cp ${ShellCommand.quote(fullSrc)} ${ShellCommand.quote(target)}"
        return try {
            val proc = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true).start()
            val rc = proc.waitFor()
            if (rc == 0) {
                // Best-effort size via a follow-up stat.
                val size = statSize(target)
                ExportResult(ok = true, path = target, bytes = size)
            } else {
                ExportResult(ok = false, path = target, bytes = 0,
                    message = "cp rc=$rc")
            }
        } catch (e: Exception) {
            ExportResult(ok = false, path = target, bytes = 0,
                message = e.message ?: "unknown error")
        }
    }

    private fun statSize(path: String): Long = try {
        val proc = ProcessBuilder("su", "-c",
            "stat -c %s ${ShellCommand.quote(path)}").start()
        proc.inputStream.bufferedReader().readText().trim().toLongOrNull() ?: 0L
    } catch (_: Exception) { 0L }
}
