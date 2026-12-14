package com.example.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.Executors

object ClipboardHelper {

    @Volatile
    private var cachedClipboard: ClipboardManager? = null

    @Volatile
    private var cachedVibrator: Vibrator? = null

    private val feedbackExecutor = Executors.newSingleThreadExecutor()

    private fun clipboard(context: Context): ClipboardManager? {
        return cachedClipboard ?: synchronized(this) {
            cachedClipboard ?: (context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                ?.also { cachedClipboard = it }
        }
    }

    private fun vibrator(context: Context): Vibrator? {
        return cachedVibrator ?: synchronized(this) {
            cachedVibrator ?: run {
                val appCtx = context.applicationContext
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val manager = appCtx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    manager?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
            }?.also { cachedVibrator = it }
        }
    }

    fun copyToClipboard(context: Context, code: String): Boolean {
        if (code.isEmpty()) return false
        return try {
            val cb = clipboard(context) ?: return false
            cb.setPrimaryClip(ClipData.newPlainText("MyCodeHub", code))
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Attempts a zero-delay direct clipboard write and confirms whether the clipboard already
     * accepted it (true when our app or floating browser holds focus, or on pre-Android 10).
     */
    fun copyAndVerifyDirect(context: Context, code: String): Boolean {
        if (!copyToClipboard(context, code)) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return getCurrentClipboardText(context) == code
    }

    fun getCurrentClipboardText(context: Context): String? {
        return try {
            val cb = clipboard(context)
            cb?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        } catch (_: Exception) {
            null
        }
    }

    fun triggerFeedback(context: Context, vibrate: Boolean, sound: Boolean) {
        if (!vibrate && !sound) return
        val appCtx = context.applicationContext
        feedbackExecutor.execute {
            if (vibrate) {
                vibrateShortNow(appCtx, 45L)
            }
            if (sound) {
                playCaptureChime(appCtx)
            }
        }
    }

    fun vibrateShort(context: Context, durationMs: Long = 45L) {
        val appCtx = context.applicationContext
        feedbackExecutor.execute {
            vibrateShortNow(appCtx, durationMs)
        }
    }

    private fun vibrateShortNow(context: Context, durationMs: Long) {
        try {
            val vib = vibrator(context) ?: return
            if (!vib.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(durationMs)
            }
        } catch (_: Exception) {
            // Ignore haptic failure on devices without vibrator
        }
    }

    private fun playCaptureChime(context: Context) {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val ringtone = RingtoneManager.getRingtone(context, uri)
            ringtone?.play()
        } catch (_: Exception) {
            // Ignore sound playback failures
        }
    }
}
