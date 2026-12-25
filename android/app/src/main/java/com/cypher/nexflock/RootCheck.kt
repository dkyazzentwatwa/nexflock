package com.cypher.nexflock

import java.io.File

/** Looks for an su binary without running it, so no root prompt appears. */
object RootCheck {
    private val PATHS = listOf(
        "/sbin/su", "/system/bin/su", "/system/xbin/su", "/su/bin/su", "/debug_ramdisk/su")

    fun hasSu(exists: (String) -> Boolean = { File(it).exists() }): Boolean = PATHS.any(exists)
}
