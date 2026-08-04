package com.cypher.nexflock

import org.json.JSONObject

/** One NDJSON line parsed from the nhnexflock stream. */
data class BackendEvent(val name: String, val payload: JSONObject)

object BackendEventParser {
    fun parse(line: String): BackendEvent? {
        if (!line.trim().startsWith("{")) return null
        return try {
            val json = JSONObject(line)
            BackendEvent(json.optString("event", "unknown"), json)
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Single-quote every argument so the whole `su -c "..."` string is a sequence
 * of opaque tokens the remote shell can't reinterpret. Escaping single quotes
 * inside a single-quoted string in POSIX shell requires closing the quote,
 * inserting a quoted `'`, and reopening: `'"'"'`.
 */
object ShellCommand {
    fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"
    fun join(arguments: List<String>): String =
        arguments.joinToString(" ", transform = ::quote)
}

/** Command surface names live here so the bridge and the ViewModel agree. */
object BackendCommand {
    const val CHROOT = "/data/local/nhsystem/kali-armhf"
    const val PYTHON = "/usr/bin/python3"
    const val BACKEND = "/usr/local/bin/nhnexflock"

    // Nexbase — used by NexbaseIndexer to trigger `nexbase --json index`.
    const val NEXBASE = "/usr/local/bin/nexbase"

    fun json(vararg arguments: String): List<String> = arguments.toList()
}
