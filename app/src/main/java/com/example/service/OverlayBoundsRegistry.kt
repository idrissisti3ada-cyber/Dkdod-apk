package com.example.service

import android.graphics.Rect
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks screen-space bounds of our own app's floating overlays (main bubble, TeamCode bubble,
 * and floating browser windows/bubbles across all slots) so Screen OCR can cleanly ignore them.
 */
object OverlayBoundsRegistry {
    private val rectByKey = ConcurrentHashMap<String, Rect>()

    fun updateRect(key: String, rect: Rect?) {
        if (rect == null || rect.isEmpty) {
            rectByKey.remove(key)
        } else {
            rectByKey[key] = Rect(rect)
        }
    }

    fun replacePrefixedRects(prefix: String, entries: List<Pair<String, Rect>>) {
        val keepKeys = entries.map { "$prefix${it.first}" }.toSet()
        for (existing in rectByKey.keys.toList()) {
            if (existing.startsWith(prefix) && existing !in keepKeys) {
                rectByKey.remove(existing)
            }
        }
        for ((suffix, rect) in entries) {
            if (!rect.isEmpty) {
                rectByKey["$prefix$suffix"] = Rect(rect)
            }
        }
    }

    fun snapshotExcludedRects(): List<Rect> = rectByKey.values.map { Rect(it) }
}
