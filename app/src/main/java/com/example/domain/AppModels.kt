package com.example.domain

import android.graphics.Rect

data class BrowserProfile(
    val id: String,
    val name: String,
    val slotIndex: Int, // 0..7 isolated WebView process slot
    val defaultUrl: String = "https://shop2game.com"
)

data class NormalizedRegion(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val watcherKind: RegionWatcherKind = RegionWatcherKind.BOTH
) {
    fun toPixelRect(screenWidth: Int, screenHeight: Int): Rect {
        val l = (left.coerceIn(0f, 1f) * screenWidth).toInt()
        val t = (top.coerceIn(0f, 1f) * screenHeight).toInt()
        val r = (right.coerceIn(0f, 1f) * screenWidth).toInt()
        val b = (bottom.coerceIn(0f, 1f) * screenHeight).toInt()
        return Rect(
            minOf(l, r),
            minOf(t, b),
            maxOf(l, r).coerceAtLeast(minOf(l, r) + 1),
            maxOf(t, b).coerceAtLeast(minOf(t, b) + 1)
        )
    }

    fun isValid(): Boolean = (right - left) >= 0.03f && (bottom - top) >= 0.02f
}

enum class RegionWatcherKind(val id: String, val label: String) {
    BOTH("both", "OCR & Text Copier"),
    OCR_ONLY("ocr", "OCR Watcher"),
    TEXT_ONLY("text", "Text Copier");

    companion object {
        fun fromId(id: String?): RegionWatcherKind =
            entries.firstOrNull { it.id == id } ?: BOTH
    }
}

enum class ProcessingSpeed(
    val id: String,
    val label: String,
    val summary: String,
    val jsInitialConfirmDelayMs: Long,
    val jsRetryDelays: List<Long>,
    val a11yScanCooldownMs: Long,
    val ocrPollIntervalMs: Long,
    val externalInitialConfirmDelayMs: Long,
    val externalRetryDelays: List<Long>,
    val batchWaveStaggerMs: Long
) {
    NORMAL(
        id = "normal",
        label = "Normal",
        summary = "Balanced speed & safe confirm retry",
        jsInitialConfirmDelayMs = 80L,
        jsRetryDelays = listOf(90L, 180L, 320L, 500L),
        a11yScanCooldownMs = 60L,
        ocrPollIntervalMs = 700L,
        externalInitialConfirmDelayMs = 80L,
        externalRetryDelays = listOf(90L, 150L, 240L, 350L),
        batchWaveStaggerMs = 1350L
    ),
    FAST(
        id = "fast",
        label = "Fast",
        summary = "Reduced delays for rapid auto-confirm",
        jsInitialConfirmDelayMs = 25L,
        jsRetryDelays = listOf(30L, 75L, 140L, 240L),
        a11yScanCooldownMs = 20L,
        ocrPollIntervalMs = 420L,
        externalInitialConfirmDelayMs = 25L,
        externalRetryDelays = listOf(35L, 65L, 110L, 160L),
        batchWaveStaggerMs = 850L
    ),
    ULTRA_FAST(
        id = "ultra_fast",
        label = "Ultra Fast",
        summary = "Zero-wait confirm & maximum scan rate",
        jsInitialConfirmDelayMs = 0L,
        jsRetryDelays = listOf(12L, 30L, 70L, 140L),
        a11yScanCooldownMs = 5L,
        ocrPollIntervalMs = 240L,
        externalInitialConfirmDelayMs = 0L,
        externalRetryDelays = listOf(15L, 35L, 70L, 120L),
        batchWaveStaggerMs = 500L
    );

    companion object {
        fun fromId(id: String?): ProcessingSpeed =
            entries.firstOrNull { it.id == id } ?: FAST
    }
}

enum class CodeDistributionMode(
    val id: String,
    val label: String,
    val summary: String
) {
    ONE_PER_PAGE(
        id = "one_per_page",
        label = "1 Code / Page",
        summary = "1 unique code per open page per batch"
    ),
    FILL_ALL_NO_REPEAT(
        id = "fill_all_no_repeat",
        label = "All Pages • No Repeat",
        summary = "Processes all unique codes across open pages without repeating"
    );

    companion object {
        fun fromId(id: String?): CodeDistributionMode =
            entries.firstOrNull { it.id == id } ?: ONE_PER_PAGE
    }
}

data class ScreenCoord(
    val x: Float,
    val y: Float
)

data class TeamCodeConfig(
    val enabled: Boolean = false,
    val waitingActive: Boolean = false,
    val continuousOcrActive: Boolean = false,
    val coord1: ScreenCoord? = null,
    val coord2: ScreenCoord? = null,
    val nextCoordSlotToPick: Int = 1, // Alternates 1 -> 2 -> 1 on double taps
    val copyToClickDelayMs: Long = 0L, // Delay between clipboard copy and Click #1 (0, 10, 50, 100, 500ms)
    val tapDelayMs: Long = 20L,
    val watchRegion: NormalizedRegion? = null
) {
    companion object {
        val COPY_TO_CLICK_DELAY_OPTIONS: List<Long> = listOf(0L, 10L, 50L, 100L, 500L)
    }
}
