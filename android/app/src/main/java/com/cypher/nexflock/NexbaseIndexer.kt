package com.cypher.nexflock

import android.util.Log
import com.cypher.nexflock.ui.state.NexbaseSyncState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Debounced runner for `nexbase --json index`. Two triggers:
 *
 *  * [tickLive] — call from every detect_tick. Coalesces bursts: an actual
 *    index run fires at most once per [debounceMs] (default 60 s).
 *  * [flushNow] — call from detect_complete. Cancels any pending debounce
 *    and runs one final index synchronously so hits from the just-ended
 *    session are in the fleet SQLite before the user opens Sessions.
 *
 * Exposes [state] as a StateFlow<NexbaseSyncState> so the Live/Sessions
 * screens can render a status pill without polling.
 */
class NexbaseIndexer(
    private val scope: CoroutineScope,
    private val debounceMs: Long = 60_000L,
    private val runner: suspend () -> IndexResult = ::runIndexViaSu,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class IndexResult(val ok: Boolean, val networks: Int, val alerts: Int,
                           val message: String = "")

    private val _state = MutableStateFlow<NexbaseSyncState>(NexbaseSyncState.Idle)
    val state: StateFlow<NexbaseSyncState> = _state

    private val mutex = Mutex()
    private var pending: Job? = null
    private var lastRunAt: Long = 0L

    /** Signal from a live session — coalesce into one debounced fire. */
    fun tickLive() {
        // Nothing to do if a run is already scheduled or in-flight; the
        // next detect_tick will re-arm only after this one finishes.
        if (pending?.isActive == true) return
        val elapsed = clock() - lastRunAt
        val wait = (debounceMs - elapsed).coerceAtLeast(0L)
        pending = scope.launch {
            delay(wait)
            runOnce()
        }
    }

    /** Force a synchronous run — cancel any pending debounce, then index. */
    fun flushNow() {
        pending?.cancel()
        pending = scope.launch { runOnce() }
    }

    /** Cancel any pending debounce; caller (ViewModel.onCleared) invokes. */
    fun shutdown() {
        pending?.cancel()
    }

    private suspend fun runOnce() = mutex.withLock {
        _state.value = NexbaseSyncState.Running
        val result = try {
            runner()
        } catch (e: Exception) {
            IndexResult(ok = false, networks = 0, alerts = 0, message = e.message ?: "error")
        }
        lastRunAt = clock()
        _state.value = if (result.ok)
            NexbaseSyncState.OkAt(lastRunAt, result.networks, result.alerts)
        else NexbaseSyncState.Failed(result.message)
    }

    companion object {
        private const val TAG = "NexbaseIndexer"

        /** Default runner — spawns `su -c "chroot … nexbase --json index"`,
         *  parses the terminating index_complete event. Suspends on IO. */
        suspend fun runIndexViaSu(): IndexResult = withContext(Dispatchers.IO) {
            val cmd = ShellCommand.join(listOf(
                "chroot", BackendCommand.CHROOT, BackendCommand.PYTHON,
                BackendCommand.NEXBASE, "--json", "index"))
            val proc = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true).start()
            var networks = 0
            var alerts = 0
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    if (!line.trim().startsWith("{")) return@forEach
                    try {
                        val json = JSONObject(line)
                        if (json.optString("event") == "index_complete") {
                            networks = json.optInt("networks", 0)
                            alerts = json.optInt("alerts", 0)
                        }
                    } catch (_: Exception) { /* ignore malformed lines */ }
                }
            }
            val rc = proc.waitFor()
            if (rc == 0) IndexResult(true, networks, alerts)
            else IndexResult(false, 0, 0, "nexbase index rc=$rc").also {
                Log.w(TAG, "nexbase index rc=$rc")
            }
        }
    }
}
