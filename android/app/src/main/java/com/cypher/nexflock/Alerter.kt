package com.cypher.nexflock

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log

/** Sounds and buzzes. Each category has its own, so you can tell without looking. */
class Alerter(context: Context) {
    private val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    private var tones: ToneGenerator? = null

    fun chirp(category: String, muted: Boolean) {
        val (tone, millis, buzz) = when (category) {
            "police" -> Sound(ToneGenerator.TONE_CDMA_HIGH_L, 600, longArrayOf(0, 200, 100, 200, 100, 200))
            "drone" -> Sound(ToneGenerator.TONE_CDMA_ALERT_NETWORK_LITE, 700, longArrayOf(0, 500, 150, 100))
            "tracker" -> Sound(ToneGenerator.TONE_CDMA_ABBR_ALERT, 800, longArrayOf(0, 100, 100, 100, 100, 500))
            "glasses" -> Sound(ToneGenerator.TONE_PROP_ACK, 300, longArrayOf(0, 120, 80, 120))
            else -> Sound(ToneGenerator.TONE_PROP_BEEP2, 400, longArrayOf(0, 300, 150, 300))
        }
        if (!muted) play(tone, millis)
        vibrate(buzz)
    }

    /** One homing beep. */
    fun tick(muted: Boolean) {
        if (!muted) play(ToneGenerator.TONE_PROP_BEEP, 60)
    }

    fun lost(muted: Boolean) {
        if (!muted) play(ToneGenerator.TONE_PROP_NACK, 500)
        vibrate(longArrayOf(0, 600))
    }

    fun release() {
        tones?.release()
        tones = null
    }

    private data class Sound(val tone: Int, val millis: Int, val buzz: LongArray)

    private fun play(tone: Int, millis: Int) {
        try {
            val generator = tones ?: ToneGenerator(AudioManager.STREAM_MUSIC, 90).also { tones = it }
            generator.startTone(tone, millis)
        } catch (e: RuntimeException) {       // no free audio track
            Log.w("Alerter", "tone failed", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(pattern: LongArray) {
        try {
            val v = vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                v.vibrate(pattern, -1)
            }
        } catch (e: SecurityException) {
            Log.w("Alerter", "vibrate blocked", e)
        }
    }
}
