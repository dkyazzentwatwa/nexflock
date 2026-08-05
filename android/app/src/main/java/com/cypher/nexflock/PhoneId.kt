package com.cypher.nexflock

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import org.json.JSONObject

/**
 * Per-phone id used for the nexbase feed filename and every record's
 * `phone_id` field. Must agree with `nexflock.py:_phone_id()` so the app-side
 * writer and the chrooted backend both append to the same feed file
 * (otherwise one device splits across two nexbase identities).
 *
 * Resolution order (matches the backend's `getprop` primary + the documented
 * `/sdcard/sandbox/phone.json` workaround; adds Android-side fallbacks for
 * completeness):
 *
 *   1. `getprop persist.nethunter.phone_id` (via `su`) — matches the backend's
 *      primary source verbatim.
 *   2. `/sdcard/sandbox/phone.json`'s `phone_id` field — project-memory
 *      documented workaround for when the phone-1/phone-2 prop was never set
 *      and the operator used phone.json to reconcile with nexbase.
 *   3. `Settings.Secure.ANDROID_ID` — stable per-app-signing-per-device.
 *   4. `Build.SERIAL` if ANDROID_ID is unavailable (legacy fallback).
 *   5. Literal `"unknown"` (matches the backend's final fallback).
 *
 * The pure fold [resolveFromSources] lets tests drive the cascade with
 * synthetic inputs.
 */
object PhoneId {
    private const val TAG = "PhoneId"
    private const val PHONE_JSON = "/sdcard/sandbox/phone.json"

    /**
     * Resolve on-device. Reads getprop via su, then phone.json via su
     * (since /sdcard is under sdcard_rw), then Android-side fallbacks.
     */
    fun resolve(context: Context): String = resolveFromSources(
        getprop = readGetpropOverSu(),
        phoneJson = readPhoneJsonOverSu(),
        androidId = readAndroidId(context),
        buildSerial = readBuildSerial(),
    )

    /** Pure resolution for tests. Order documented in the class kdoc. */
    fun resolveFromSources(
        getprop: String?,
        phoneJson: String?,
        androidId: String?,
        buildSerial: String?,
    ): String {
        getprop?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        phoneJson?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        androidId?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        buildSerial?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return "unknown"
    }

    /** Extract phone_id from the phone.json document body. Public for tests. */
    fun parsePhoneJson(body: String): String? {
        return try {
            val doc = JSONObject(body)
            doc.optString("phone_id", "").takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun readGetpropOverSu(): String? = runSu(
        "/system/bin/getprop persist.nethunter.phone_id")?.trim()?.ifEmpty { null }

    private fun readPhoneJsonOverSu(): String? {
        val body = runSu("cat ${ShellCommand.quote(PHONE_JSON)}") ?: return null
        return parsePhoneJson(body)
    }

    private fun readAndroidId(context: Context): String? = try {
        Settings.Secure.getString(context.contentResolver,
            Settings.Secure.ANDROID_ID)?.trim()?.ifEmpty { null }
    } catch (e: Exception) {
        Log.w(TAG, "ANDROID_ID unavailable", e)
        null
    }

    @Suppress("DEPRECATION")
    private fun readBuildSerial(): String? = try {
        // Build.SERIAL is deprecated but still readable on API 23 without
        // READ_PHONE_STATE (deprecation returned "unknown" on newer APIs).
        Build.SERIAL?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("unknown", ignoreCase = true)
        }
    } catch (e: Exception) {
        null
    }

    private fun runSu(command: String): String? = try {
        val proc = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(false).start()
        val out = proc.inputStream.bufferedReader().use { it.readText() }
        val rc = proc.waitFor()
        if (rc == 0) out else null
    } catch (e: Exception) {
        Log.w(TAG, "su read failed", e)
        null
    }
}
