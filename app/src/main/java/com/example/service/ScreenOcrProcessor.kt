package com.example.service

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import com.example.domain.AppCaseMode
import com.example.domain.CodeExtractor
import com.example.domain.NormalizedRegion
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

object ScreenOcrProcessor {
    private const val MAX_OCR_WIDTH = 960

    private val warmupExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var recognizerInstance: TextRecognizer? = null

    private fun getRecognizer(): TextRecognizer {
        return recognizerInstance ?: synchronized(this) {
            recognizerInstance ?: TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).also {
                recognizerInstance = it
            }
        }
    }

    fun warmup() {
        if (recognizerInstance != null) return
        warmupExecutor.execute {
            runCatching { getRecognizer() }
        }
    }

    fun cropToNormalizedRegion(
        source: Bitmap,
        region: NormalizedRegion?
    ): Bitmap {
        if (region == null || !region.isValid() || source.isRecycled) return source
        val w = source.width
        val h = source.height
        if (w <= 2 || h <= 2) return source

        val rect = region.toPixelRect(w, h)
        val x = rect.left.coerceIn(0, w - 1)
        val y = rect.top.coerceIn(0, h - 1)
        val cropW = (rect.width()).coerceIn(1, w - x)
        val cropH = (rect.height()).coerceIn(1, h - y)

        return try {
            Bitmap.createBitmap(source, x, y, cropW, cropH)
        } catch (_: Throwable) {
            source
        }
    }

    fun extractCodesFromBitmap(
        sourceBitmap: Bitmap,
        mode: AppCaseMode = AppCaseMode.GARENA_CODE,
        region: NormalizedRegion? = null,
        excludedScreenRects: List<Rect> = emptyList(),
        recycleSource: Boolean = true,
        onResult: (List<String>) -> Unit
    ) {
        processBitmapLines(
            sourceBitmap = sourceBitmap,
            region = region,
            excludedScreenRects = excludedScreenRects,
            recycleSource = recycleSource
        ) { blockLines ->
            onResult(CodeExtractor.extractCodesFromOcrBlocks(blockLines, mode))
        }
    }

    fun extractTeamCodesFromBitmap(
        sourceBitmap: Bitmap,
        region: NormalizedRegion? = null,
        excludedScreenRects: List<Rect> = emptyList(),
        recycleSource: Boolean = true,
        onResult: (List<String>) -> Unit
    ) {
        processBitmapLines(
            sourceBitmap = sourceBitmap,
            region = region,
            excludedScreenRects = excludedScreenRects,
            recycleSource = recycleSource
        ) { blockLines ->
            onResult(CodeExtractor.extractTeamCodesFromOcrBlocks(blockLines))
        }
    }

    private fun processBitmapLines(
        sourceBitmap: Bitmap,
        region: NormalizedRegion?,
        excludedScreenRects: List<Rect>,
        recycleSource: Boolean,
        onParsed: (List<List<String>>) -> Unit
    ) {
        if (sourceBitmap.isRecycled) {
            onParsed(emptyList())
            return
        }

        val srcW = sourceBitmap.width.coerceAtLeast(1)
        val srcH = sourceBitmap.height.coerceAtLeast(1)
        val cropRect = if (region != null && region.isValid()) {
            region.toPixelRect(srcW, srcH)
        } else {
            Rect(0, 0, srcW, srcH)
        }

        val workingBitmap = try {
            val x = cropRect.left.coerceIn(0, srcW - 1)
            val y = cropRect.top.coerceIn(0, srcH - 1)
            val cropW = cropRect.width().coerceIn(1, srcW - x)
            val cropH = cropRect.height().coerceIn(1, srcH - y)
            val needsCrop = (region != null && region.isValid()) && (x != 0 || y != 0 || cropW != srcW || cropH != srcH)
            val needsScale = cropW > MAX_OCR_WIDTH

            when {
                !needsCrop && !needsScale -> sourceBitmap
                !needsScale -> Bitmap.createBitmap(sourceBitmap, x, y, cropW, cropH)
                else -> {
                    val ratio = MAX_OCR_WIDTH.toFloat() / cropW.toFloat()
                    val matrix = Matrix().apply { postScale(ratio, ratio) }
                    Bitmap.createBitmap(sourceBitmap, x, y, cropW, cropH, matrix, false)
                }
            }.also { result ->
                if (recycleSource && result !== sourceBitmap && !sourceBitmap.isRecycled) {
                    sourceBitmap.recycle()
                }
            }
        } catch (_: Throwable) {
            if (recycleSource && !sourceBitmap.isRecycled) sourceBitmap.recycle()
            onParsed(emptyList())
            return
        }

        val scaleX = workingBitmap.width.toFloat() / cropRect.width().coerceAtLeast(1).toFloat()
        val scaleY = workingBitmap.height.toFloat() / cropRect.height().coerceAtLeast(1).toFloat()

        val image = try {
            InputImage.fromBitmap(workingBitmap, 0)
        } catch (_: Throwable) {
            if ((recycleSource || workingBitmap !== sourceBitmap) && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
            onParsed(emptyList())
            return
        }

        try {
            getRecognizer().process(image)
                .addOnSuccessListener { visionText ->
                    val blockLinesList = ArrayList<List<String>>(visionText.textBlocks.size)
                    for (block in visionText.textBlocks) {
                        val keptLines = ArrayList<String>(block.lines.size)
                        for (line in block.lines) {
                            val txt = line.text.trim()
                            if (txt.isEmpty()) continue
                            val box = line.boundingBox
                            if (box != null && excludedScreenRects.isNotEmpty()) {
                                val screenX = (cropRect.left + (box.centerX() / scaleX)).toInt()
                                val screenY = (cropRect.top + (box.centerY() / scaleY)).toInt()
                                val insideOwnOverlay = excludedScreenRects.any { it.contains(screenX, screenY) }
                                if (insideOwnOverlay) continue
                            }
                            keptLines.add(txt)
                        }
                        if (keptLines.isNotEmpty()) {
                            blockLinesList.add(keptLines)
                        }
                    }
                    if ((recycleSource || workingBitmap !== sourceBitmap) && !workingBitmap.isRecycled) {
                        workingBitmap.recycle()
                    }
                    onParsed(blockLinesList)
                }
                .addOnFailureListener {
                    if ((recycleSource || workingBitmap !== sourceBitmap) && !workingBitmap.isRecycled) {
                        workingBitmap.recycle()
                    }
                    onParsed(emptyList())
                }
        } catch (_: Throwable) {
            if ((recycleSource || workingBitmap !== sourceBitmap) && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
            onParsed(emptyList())
        }
    }
}
