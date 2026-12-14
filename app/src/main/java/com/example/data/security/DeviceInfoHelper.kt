package com.example.data.security

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest

object DeviceInfoHelper {
    private val validIdRegex = Regex("^[a-zA-Z0-9_\\-]+$")

    @SuppressLint("HardwareIds")
    fun getStableDeviceId(context: Context): String {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().trim()

        return if (raw.isNotEmpty() && raw.matches(validIdRegex)) {
            "dev_${raw.take(56)}"
        } else {
            val fallbackSeed = "${context.packageName}:${Build.BOARD}:${Build.MODEL}:${Build.DEVICE}"
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(fallbackSeed.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(32)
            "dev_$hash"
        }
    }

    fun getDeviceDisplayName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val raw = when {
            model.isEmpty() && manufacturer.isEmpty() -> "Android Device"
            model.startsWith(manufacturer, ignoreCase = true) -> model
            manufacturer.isEmpty() -> model
            else -> "$manufacturer $model"
        }
        return raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            .take(100)
            .ifBlank { "Android Device" }
    }
}
