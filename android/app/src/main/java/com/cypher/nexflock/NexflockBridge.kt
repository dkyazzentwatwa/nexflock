package com.cypher.nexflock

import android.util.Log
import java.util.concurrent.atomic.AtomicReference

/**
 * su/chroot NDJSON runner — spawns `su -c "chroot <chroot> <python> <backend>
 * --json <args...>"` and streams each parsed line to a Listener on a
 * background thread. Mirrors wardriver/WardriveBridge.kt.
 */
class NexflockBridge(
    private val chroot: String = BackendCommand.CHROOT,
    private val python: String = BackendCommand.PYTHON,
    private val backend: String = BackendCommand.BACKEND,
) {
    interface Listener {
        fun onEvent(event: BackendEvent)
        fun onFinished(exitCode: Int)
    }

    private val current = AtomicReference<Process?>(null)

    /**
     * Launch a `--json` command in a background thread. Returns the Thread
     * so callers can join for tests; production wiring in the ViewModel
     * doesn't need to.
     */
    fun runJson(arguments: List<String>, listener: Listener): Thread {
        val command = ShellCommand.join(
            listOf("chroot", chroot, python, backend, "--json") + arguments)
        val thread = Thread {
            var exit = -1
            try {
                val proc = ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start()
                current.set(proc)
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        BackendEventParser.parse(line)?.let(listener::onEvent)
                    }
                }
                exit = proc.waitFor()
            } catch (e: Exception) {
                Log.w(TAG, "bridge error", e)
            } finally {
                current.set(null)
                listener.onFinished(exit)
            }
        }
        thread.isDaemon = true
        thread.start()
        return thread
    }

    /**
     * Send SIGTERM to any nhnexflock detect|park child under the chroot.
     * Two chained pkills so a running detect and a running park both die.
     * Process.destroy() on the outer `su` wrapper does not reach the
     * chrooted child (documented gotcha from the suite).
     */
    fun signalStop() {
        val killDetect = ShellCommand.join(listOf(
            "pkill", "-TERM", "-f", "nhnexflock --json detect"))
        val killPark = ShellCommand.join(listOf(
            "pkill", "-TERM", "-f", "nhnexflock --json park"))
        try {
            ProcessBuilder("su", "-c", "$killDetect ; $killPark")
                .redirectErrorStream(true).start().waitFor()
        } catch (e: Exception) {
            Log.w(TAG, "signalStop failed", e)
        }
    }

    /** Backup — destroys the outer `su` process. Rarely reaches the child;
     *  prefer [signalStop] for a clean exit + Wi-Fi restore. */
    fun stop() {
        current.getAndSet(null)?.destroy()
    }

    companion object {
        private const val TAG = "NexflockBridge"
    }
}
