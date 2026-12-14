package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.MyCodeApp
import com.example.data.preferences.MonitorPreferences
import com.example.domain.AppCaseMode
import com.example.domain.CodeExtractor
import com.example.domain.NormalizedRegion
import com.example.domain.RegionWatcherKind
import com.example.domain.ScreenCoord
import com.example.domain.SourceApp
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class CodeAccessibilityService : AccessibilityService() {

    private var lastWindowSignature: String = ""
    private var lastScannedNodesHash: Int = 0
    private var lastTeamCodeNodesHash: Int = 0
    private var lastContentScanMillis: Long = 0L
    private var lastTeamCodeScanMillis: Long = 0L
    private var pendingContentPackage: String? = null
    private var hasPendingScan: Boolean = false
    private var hasPendingTeamCodeScan: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ocrExecutor = Executors.newSingleThreadExecutor()
    private val mainOcrInFlight = AtomicBoolean(false)
    private val teamCodeOcrInFlight = AtomicBoolean(false)

    private val pendingScanRunnable = Runnable {
        hasPendingScan = false
        val pkg = pendingContentPackage ?: return@Runnable
        pendingContentPackage = null
        performScreenScan(pkg)
    }

    private val pendingTeamCodeScanRunnable = Runnable {
        hasPendingTeamCodeScan = false
        performTeamCodeScreenScan()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        ScreenOcrProcessor.warmup()
        val app = applicationContext as? MyCodeApp ?: return
        val engine = app.container.captureEngine

        engine.registerScreenBaselineProvider { mode ->
            val prefs = app.container.preferencesRepository.currentFast()
            extractCurrentWindowCodes(mode, mainTextRegion(prefs))
        }
        engine.registerTeamCodeBaselineProvider {
            val prefs = app.container.preferencesRepository.currentFast()
            extractCurrentTeamCodes(prefs.teamCodeConfig.watchRegion)
        }
        engine.registerScanHashResetter {
            lastScannedNodesHash = 0
            lastTeamCodeNodesHash = 0
        }
        engine.registerExternalBrowserAutoRedeemHandler { code, mode ->
            mainHandler.post {
                tryAutoRedeemInExternalBrowser(code, mode)
            }
        }
        engine.registerScreenOcrHandler {
            triggerInstantScreenOcr()
        }
        engine.registerContinuousMainOcrHandler {
            triggerContinuousMainOcr()
        }
        engine.registerContinuousTeamCodeOcrHandler {
            triggerContinuousTeamCodeOcr()
        }
        engine.registerTeamCodeGestureHandler { coord1, coord2, copyDelayMs, tapDelayMs, onDone ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
                dispatchTapSequence(coord1, coord2, copyDelayMs, tapDelayMs, retryAttempt = 0, onDone = onDone)
            } else {
                mainHandler.post {
                    dispatchTapSequence(coord1, coord2, copyDelayMs, tapDelayMs, retryAttempt = 0, onDone = onDone)
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val evt = event ?: return
        val evtType = evt.eventType
        if (evtType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            evtType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            evtType != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED &&
            evtType != AccessibilityEvent.TYPE_VIEW_SCROLLED &&
            evtType != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
        ) {
            return
        }
        val pkg = evt.packageName?.toString() ?: return
        if (pkg == applicationContext.packageName) return

        val app = applicationContext as? MyCodeApp ?: return
        val container = app.container
        val prefs = container.preferencesRepository.currentFast()
        if (!prefs.hasValidAccess()) return
        val a11yCooldownMs = prefs.processingSpeed.a11yScanCooldownMs

        if (evt.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val className = evt.className?.toString().orEmpty()
            val windowSignature = "$pkg|$className"
            if (windowSignature != lastWindowSignature && !className.contains("Toast", ignoreCase = true)) {
                lastWindowSignature = windowSignature
                lastScannedNodesHash = 0
                lastTeamCodeNodesHash = 0
            }
        }

        // 1. Main watcher (WhatsApp / Instagram)
        val sourceApp = SourceApp.fromPackageName(pkg)
        if (sourceApp != null && prefs.monitoringActive && prefs.isAppEnabled(sourceApp)) {
            val mode = prefs.activeCaseMode
            val textRegion = mainTextRegion(prefs)

            if (textRegion == null) {
                val eventTexts = evt.text
                if (!eventTexts.isNullOrEmpty()) {
                    val directSegments = ArrayList<String>(eventTexts.size)
                    for (cs in eventTexts) {
                        if (cs != null && hasCandidateChars(cs, mode)) {
                            directSegments.add(cs.toString().trim())
                        }
                    }
                    if (directSegments.isNotEmpty()) {
                        container.captureEngine.processScreenNodes(
                            packageName = pkg,
                            senderTitle = "${sourceApp.displayName} screen",
                            nodeTexts = directSegments
                        )
                    }
                }
            }

            val now = System.currentTimeMillis()
            val elapsed = now - lastContentScanMillis
            if (evt.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && elapsed < a11yCooldownMs) {
                pendingContentPackage = pkg
                if (!hasPendingScan) {
                    hasPendingScan = true
                    mainHandler.postDelayed(pendingScanRunnable, (a11yCooldownMs - elapsed).coerceAtLeast(1L))
                }
            } else {
                mainHandler.removeCallbacks(pendingScanRunnable)
                hasPendingScan = false
                pendingContentPackage = null
                performScreenScan(pkg)
            }
        }

        // 2. Independent TeamCode Text Watcher (watches any visible non-self window)
        val teamCfg = prefs.teamCodeConfig
        if (teamCfg.enabled && teamCfg.waitingActive) {
            var evtAlreadyFoundTeamCode = false
            if (teamCfg.watchRegion == null) {
                val eventTexts = evt.text
                if (!eventTexts.isNullOrEmpty()) {
                    val extractedFromEvt = LinkedHashSet<String>()
                    for (cs in eventTexts) {
                        if (cs != null && hasTeamCandidateDigits(cs)) {
                            extractedFromEvt.addAll(CodeExtractor.extractTeamCodes(cs.toString()))
                        }
                    }
                    if (extractedFromEvt.isNotEmpty()) {
                        evtAlreadyFoundTeamCode = true
                        container.captureEngine.processTeamCodeCandidates(
                            rawCodes = extractedFromEvt.toList(),
                            fromOcr = false
                        )
                    }
                }
            }

            if (!evtAlreadyFoundTeamCode) {
                val now = System.currentTimeMillis()
                val elapsed = now - lastTeamCodeScanMillis
                val tcCooldown = a11yCooldownMs.coerceAtLeast(10L)
                if (evtType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && elapsed < tcCooldown) {
                    if (!hasPendingTeamCodeScan) {
                        hasPendingTeamCodeScan = true
                        mainHandler.postDelayed(pendingTeamCodeScanRunnable, (tcCooldown - elapsed).coerceAtLeast(1L))
                    }
                } else {
                    mainHandler.removeCallbacks(pendingTeamCodeScanRunnable)
                    hasPendingTeamCodeScan = false
                    performTeamCodeScreenScan()
                }
            }
        }
    }

    private fun performScreenScan(pkg: String) {
        val sourceApp = SourceApp.fromPackageName(pkg) ?: return
        val app = applicationContext as? MyCodeApp ?: return
        val container = app.container
        val prefs = container.preferencesRepository.currentFast()
        if (!prefs.hasValidAccess() || !prefs.monitoringActive || !prefs.isAppEnabled(sourceApp)) return

        val mode = prefs.activeCaseMode
        lastContentScanMillis = System.currentTimeMillis()

        val nodeTexts = collectVisibleNodeTexts(
            filter = { hasCandidateChars(it, mode) },
            region = mainTextRegion(prefs),
            scanAllVisibleWindows = false
        )
        if (nodeTexts.isEmpty()) return

        val nodesHash = (nodeTexts.hashCode() * 31) + mode.ordinal
        if (nodesHash == lastScannedNodesHash) return
        lastScannedNodesHash = nodesHash

        container.captureEngine.processScreenNodes(
            packageName = pkg,
            senderTitle = "${sourceApp.displayName} screen",
            nodeTexts = nodeTexts
        )
    }

    private fun performTeamCodeScreenScan() {
        val app = applicationContext as? MyCodeApp ?: return
        val prefs = app.container.preferencesRepository.currentFast()
        val cfg = prefs.teamCodeConfig
        if (!prefs.hasValidAccess() || !cfg.enabled || !cfg.waitingActive) return

        lastTeamCodeScanMillis = System.currentTimeMillis()
        val extracted = extractCurrentTeamCodes(cfg.watchRegion)
        if (extracted.isEmpty()) {
            lastTeamCodeNodesHash = 0
            return
        }

        val codesHash = extracted.hashCode()
        if (codesHash == lastTeamCodeNodesHash) return
        lastTeamCodeNodesHash = codesHash

        app.container.captureEngine.processTeamCodeCandidates(
            rawCodes = extracted,
            fromOcr = false
        )
    }

    /**
     * Dispatches TeamCode automated tap gesture at Coord #1 and then optional Coord #2,
     * honoring [copyToClickDelayMs] (0, 10, 50, 100, 500ms) right after clipboard copy finishes
     * and [tapDelayMs] between Click #1 and Click #2.
     */
    private fun dispatchTapSequence(
        coord1: ScreenCoord,
        coord2: ScreenCoord?,
        copyToClickDelayMs: Long,
        tapDelayMs: Long,
        retryAttempt: Int,
        onDone: (Boolean) -> Unit
    ) {
        val clampedCopyDelay = copyToClickDelayMs.coerceIn(0L, 3000L)
        val clampedTapDelay = tapDelayMs.coerceIn(0L, 3000L)
        val strokeDuration = 25L

        if (clampedCopyDelay > 1200L) {
            mainHandler.postDelayed({
                dispatchTapSequence(
                    coord1 = coord1,
                    coord2 = coord2,
                    copyToClickDelayMs = 0L,
                    tapDelayMs = clampedTapDelay,
                    retryAttempt = retryAttempt,
                    onDone = onDone
                )
            }, clampedCopyDelay)
            return
        }

        if (coord2 == null) {
            val singlePath = Path().apply { moveTo(coord1.x, coord1.y) }
            val singleStroke = GestureDescription.StrokeDescription(singlePath, clampedCopyDelay, strokeDuration)
            val gesture = GestureDescription.Builder().addStroke(singleStroke).build()
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        onDone(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (retryAttempt == 0) {
                            mainHandler.postDelayed({
                                dispatchTapSequence(coord1, null, 0L, clampedTapDelay, retryAttempt = 1, onDone = onDone)
                            }, 16L)
                        } else {
                            onDone(false)
                        }
                    }
                },
                null
            )
            if (!ok) {
                if (retryAttempt == 0) {
                    mainHandler.postDelayed({
                        dispatchTapSequence(coord1, null, 0L, clampedTapDelay, retryAttempt = 1, onDone = onDone)
                    }, 16L)
                } else {
                    onDone(false)
                }
            }
            return
        }

        val start1 = clampedCopyDelay
        val start2 = start1 + strokeDuration + 1L + clampedTapDelay

        if (start2 + strokeDuration <= 1500L) {
            // Atomic 2-stroke sequential gesture: preserves exact copy-to-click & click-to-click timing
            val stroke1 = GestureDescription.StrokeDescription(
                Path().apply { moveTo(coord1.x, coord1.y) },
                start1,
                strokeDuration
            )
            val stroke2 = GestureDescription.StrokeDescription(
                Path().apply { moveTo(coord2.x, coord2.y) },
                start2,
                strokeDuration
            )
            val atomicGesture = GestureDescription.Builder()
                .addStroke(stroke1)
                .addStroke(stroke2)
                .build()

            val dispatched = dispatchGesture(
                atomicGesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        onDone(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (retryAttempt == 0) {
                            mainHandler.postDelayed({
                                dispatchTapSequence(coord1, coord2, 0L, clampedTapDelay, retryAttempt = 1, onDone = onDone)
                            }, 16L)
                        } else {
                            onDone(false)
                        }
                    }
                },
                null
            )
            if (!dispatched) {
                if (retryAttempt == 0) {
                    mainHandler.postDelayed({
                        dispatchTapSequence(coord1, coord2, 0L, clampedTapDelay, retryAttempt = 1, onDone = onDone)
                    }, 16L)
                } else {
                    onDone(false)
                }
            }
            return
        }

        // Combined delays > 1500ms use chained strokes
        val firstGesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(coord1.x, coord1.y) }, start1, strokeDuration))
            .build()
        val dispatched = dispatchGesture(
            firstGesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    mainHandler.postDelayed({
                        val secondGesture = GestureDescription.Builder()
                            .addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(coord2.x, coord2.y) }, 0L, strokeDuration))
                            .build()
                        val ok2 = dispatchGesture(
                            secondGesture,
                            object : GestureResultCallback() {
                                override fun onCompleted(gestureDescription: GestureDescription?) = onDone(true)
                                override fun onCancelled(gestureDescription: GestureDescription?) = onDone(false)
                            },
                            null
                        )
                        if (!ok2) onDone(false)
                    }, clampedTapDelay)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) = onDone(false)
            },
            null
        )
        if (!dispatched) onDone(false)
    }

    private fun tryAutoRedeemInExternalBrowser(code: String, initialMode: AppCaseMode) {
        val mode = if (initialMode == AppCaseMode.BOTH) {
            CodeExtractor.classifyCodeTargetMode(code) ?: AppCaseMode.MYCODE_G7F
        } else {
            initialMode
        }

        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        if (pkg !in EXTERNAL_BROWSER_PACKAGES) return

        val app = applicationContext as? MyCodeApp
        val speed = app?.container?.preferencesRepository?.currentFast()?.processingSpeed
            ?: com.example.domain.ProcessingSpeed.FAST

        val allNodes = ArrayList<AccessibilityNodeInfo>(160)
        collectAllNodes(root, allNodes, depth = 0)

        val isRedeemPage = allNodes.any { node ->
            val t = node.text?.toString()?.lowercase().orEmpty()
            val d = node.contentDescription?.toString()?.lowercase().orEmpty()
            when (mode) {
                AppCaseMode.MYCODE_G7F -> {
                    t.contains("shop2game") || d.contains("shop2game") ||
                        t.contains("garena") || t.contains("redeem") || t.contains("confirmer")
                }
                AppCaseMode.GARENA_CODE, AppCaseMode.BOTH -> {
                    t.contains("garena") || d.contains("garena") ||
                        t.contains("reward.ff") || t.contains("redeem") || t.contains("confirmer")
                }
            }
        }
        if (!isRedeemPage) return

        val editableInputs = allNodes.filter { node ->
            val viewId = node.viewIdResourceName?.lowercase().orEmpty()
            val isAddressBar = viewId.contains("url_bar") || viewId.contains("omnibox") || viewId.contains("search")
            node.isEditable && !isAddressBar
        }
        if (editableInputs.isEmpty()) return

        if (mode == AppCaseMode.GARENA_CODE && editableInputs.size >= 3 && code.length == 12) {
            val parts = listOf(code.substring(0, 4), code.substring(4, 8), code.substring(8, 12))
            for (idx in 0 until 3) {
                val box = editableInputs[idx]
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, parts[idx])
                }
                box.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                if (!box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    box.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                }
                box.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
            }
        } else {
            val inputNode = editableInputs.firstOrNull { node ->
                val hint = node.hintText?.toString()?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
                hint.contains("code") || hint.contains("redeem") ||
                    desc.contains("code") || desc.contains("redeem") ||
                    node.className?.toString()?.contains("EditText", ignoreCase = true) == true
            } ?: editableInputs.first()

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, code)
            }
            inputNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (!inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                inputNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }
            inputNode.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
        }

        val nonInteractiveNode = allNodes.firstOrNull { node ->
            val cls = node.className?.toString()?.lowercase().orEmpty()
            !node.isEditable && !cls.contains("button") &&
                node.isVisibleToUser &&
                node.text?.toString()?.isNotBlank() == true &&
                !node.text.toString().contains("confirm", ignoreCase = true)
        }
        nonInteractiveNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK)

        fun findClickableTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            var current: AccessibilityNodeInfo? = node
            for (hop in 0..3) {
                if (current == null) break
                if (current.isClickable && current.isEnabled) return current
                current = current.parent
            }
            return null
        }

        val retryDelays = speed.externalRetryDelays
        fun tryClickConfirm(attemptIndex: Int) {
            val refreshedRoot = rootInActiveWindow ?: return
            val refreshedNodes = ArrayList<AccessibilityNodeInfo>(200)
            collectAllNodes(refreshedRoot, refreshedNodes, depth = 0)
            val confirmCandidate = refreshedNodes.firstOrNull { node ->
                if (!node.isVisibleToUser) return@firstOrNull false
                val text = (node.text ?: node.contentDescription)?.toString()?.trim()?.lowercase().orEmpty()
                val isLabel = text == "confirm" || text == "confirmer" || text == "تأكيد" ||
                    ((text.contains("confirm") || text.contains("confirmer")) && text.length <= 24)
                isLabel && findClickableTarget(node) != null
            }
            val clickable = confirmCandidate?.let { findClickableTarget(it) }
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                (applicationContext as? MyCodeApp)?.container?.captureEngine?.notifyConfirmed()
            } else if (attemptIndex < retryDelays.size) {
                val delayMs = retryDelays[attemptIndex]
                mainHandler.postDelayed({ tryClickConfirm(attemptIndex + 1) }, delayMs)
            }
        }

        if (speed.externalInitialConfirmDelayMs <= 0L) {
            tryClickConfirm(attemptIndex = 0)
        } else {
            mainHandler.postDelayed({ tryClickConfirm(attemptIndex = 0) }, speed.externalInitialConfirmDelayMs)
        }
    }

    private fun triggerInstantScreenOcr() {
        val app = applicationContext as? MyCodeApp ?: return
        val prefs = app.container.preferencesRepository.currentFast()
        if (!prefs.hasValidAccess()) return
        val mode = prefs.activeCaseMode
        val ocrRegion = mainOcrRegion(prefs)
        val excludedRects = OverlayBoundsRegistry.snapshotExcludedRects()

        captureScreenshotBitmap { swBitmap ->
            if (swBitmap == null) {
                fallbackWindowOcr(mode, ocrRegion, manual = true)
                return@captureScreenshotBitmap
            }
            ScreenOcrProcessor.extractCodesFromBitmap(
                sourceBitmap = swBitmap,
                mode = mode,
                region = ocrRegion,
                excludedScreenRects = excludedRects,
                recycleSource = true
            ) { ocrCodes ->
                if (ocrCodes.isNotEmpty()) {
                    app.container.captureEngine.submitManualOcrCodes(ocrCodes, mode)
                } else {
                    fallbackWindowOcr(mode, ocrRegion, manual = true)
                }
            }
        }
    }

    private fun triggerContinuousMainOcr() {
        val app = applicationContext as? MyCodeApp ?: return
        val prefs = app.container.preferencesRepository.currentFast()
        if (!prefs.hasValidAccess() || !prefs.continuousOcrActive) return
        if (!mainOcrInFlight.compareAndSet(false, true)) return

        val mode = prefs.activeCaseMode
        val ocrRegion = mainOcrRegion(prefs)
        val excludedRects = OverlayBoundsRegistry.snapshotExcludedRects()

        captureScreenshotBitmap { swBitmap ->
            if (swBitmap == null) {
                try {
                    fallbackWindowOcr(mode, ocrRegion, manual = false)
                } finally {
                    mainOcrInFlight.set(false)
                }
                return@captureScreenshotBitmap
            }
            ScreenOcrProcessor.extractCodesFromBitmap(
                sourceBitmap = swBitmap,
                mode = mode,
                region = ocrRegion,
                excludedScreenRects = excludedRects,
                recycleSource = true
            ) { ocrCodes ->
                try {
                    // Always invoke submitContinuousOcrCodes so the initial baseline pass clears
                    // continuousOcrNeedsBaseline even when 0 codes were present at activation!
                    app.container.captureEngine.submitContinuousOcrCodes(ocrCodes, mode)
                } finally {
                    mainOcrInFlight.set(false)
                }
            }
        }
    }

    private fun triggerContinuousTeamCodeOcr() {
        val app = applicationContext as? MyCodeApp ?: return
        val prefs = app.container.preferencesRepository.currentFast()
        val cfg = prefs.teamCodeConfig
        if (!prefs.hasValidAccess() || !cfg.enabled || !cfg.continuousOcrActive) return
        if (!teamCodeOcrInFlight.compareAndSet(false, true)) return

        val region = cfg.watchRegion
        val excludedRects = OverlayBoundsRegistry.snapshotExcludedRects()

        captureScreenshotBitmap { swBitmap ->
            if (swBitmap == null) {
                try {
                    val windowCodes = extractCurrentTeamCodes(region)
                    app.container.captureEngine.processTeamCodeCandidates(windowCodes, fromOcr = true)
                } finally {
                    teamCodeOcrInFlight.set(false)
                }
                return@captureScreenshotBitmap
            }
            ScreenOcrProcessor.extractTeamCodesFromBitmap(
                sourceBitmap = swBitmap,
                region = region,
                excludedScreenRects = excludedRects,
                recycleSource = true
            ) { codes ->
                try {
                    // Always invoke so initial baseline scan marks teamCodeOcrNeedsBaseline = false
                    app.container.captureEngine.processTeamCodeCandidates(codes, fromOcr = true)
                } finally {
                    teamCodeOcrInFlight.set(false)
                }
            }
        }
    }

    private fun captureScreenshotBitmap(onBitmap: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onBitmap(null)
            return
        }
        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                ocrExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val swBitmap = try {
                            val hwBuffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                            hwBuffer.close()
                            val copy = hwBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                            hwBitmap?.recycle()
                            copy
                        } catch (_: Throwable) {
                            null
                        }
                        onBitmap(swBitmap)
                    }

                    override fun onFailure(errorCode: Int) {
                        onBitmap(null)
                    }
                }
            )
        } catch (_: Throwable) {
            onBitmap(null)
        }
    }

    private fun fallbackWindowOcr(mode: AppCaseMode, region: NormalizedRegion?, manual: Boolean) {
        val found = LinkedHashSet<String>()
        val windowList = try {
            windows
        } catch (_: Exception) {
            null
        }
        val regionRect = region?.let {
            val dm = resources.displayMetrics
            it.toPixelRect(dm.widthPixels, dm.heightPixels)
        }
        if (!windowList.isNullOrEmpty()) {
            for (window in windowList) {
                val root = try { window.root } catch (_: Exception) { null } ?: continue
                if (root.packageName?.toString() == applicationContext.packageName) continue
                val segments = ArrayList<String>(12)
                val tempRect = Rect()
                traverseTextNodes(
                    node = root,
                    out = segments,
                    filter = { hasCandidateChars(it, mode) },
                    regionRect = regionRect,
                    tempRect = tempRect,
                    depth = 0,
                    visitedCount = intArrayOf(0)
                )
                for (seg in segments) {
                    found.addAll(CodeExtractor.extractCodes(seg, mode))
                }
            }
        } else {
            found.addAll(extractCurrentWindowCodes(mode, region))
        }

        val engine = (applicationContext as? MyCodeApp)?.container?.captureEngine ?: return
        if (manual) {
            if (found.isNotEmpty()) {
                engine.submitManualOcrCodes(found.toList(), mode)
            }
        } else {
            engine.submitContinuousOcrCodes(found.toList(), mode)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        hasPendingScan = false
        hasPendingTeamCodeScan = false
        val app = applicationContext as? MyCodeApp
        app?.container?.captureEngine?.apply {
            registerScreenBaselineProvider(null)
            registerTeamCodeBaselineProvider(null)
            registerScanHashResetter(null)
            registerExternalBrowserAutoRedeemHandler(null)
            registerScreenOcrHandler(null)
            registerContinuousMainOcrHandler(null)
            registerContinuousTeamCodeOcrHandler(null)
            registerTeamCodeGestureHandler(null)
        }
        super.onDestroy()
    }

    private fun mainTextRegion(prefs: MonitorPreferences): NormalizedRegion? {
        val region = prefs.mainWatchRegion ?: return null
        return if (region.watcherKind == RegionWatcherKind.BOTH || region.watcherKind == RegionWatcherKind.TEXT_ONLY) {
            region
        } else {
            null
        }
    }

    private fun mainOcrRegion(prefs: MonitorPreferences): NormalizedRegion? {
        val region = prefs.mainWatchRegion ?: return null
        return if (region.watcherKind == RegionWatcherKind.BOTH || region.watcherKind == RegionWatcherKind.OCR_ONLY) {
            region
        } else {
            null
        }
    }

    private fun extractCurrentWindowCodes(mode: AppCaseMode, region: NormalizedRegion?): List<String> {
        val nodeTexts = collectVisibleNodeTexts(
            filter = { hasCandidateChars(it, mode) },
            region = region,
            scanAllVisibleWindows = false
        )
        if (nodeTexts.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        for (segment in nodeTexts) {
            found.addAll(CodeExtractor.extractCodes(segment, mode))
        }
        return found.toList()
    }

    private fun extractCurrentTeamCodes(region: NormalizedRegion?): List<String> {
        val nodeTexts = collectVisibleNodeTexts(
            filter = { cs -> hasAnyDigit(cs) },
            region = region,
            scanAllVisibleWindows = true
        )
        if (nodeTexts.isEmpty()) return emptyList()
        val found = LinkedHashSet<String>()
        for (segment in nodeTexts) {
            if (hasTeamCandidateDigits(segment)) {
                found.addAll(CodeExtractor.extractTeamCodes(segment))
            }
        }
        // Also check short adjacent digit nodes concatenated in case a 7-digit UI splits digits across views
        val shortDigitSegments = nodeTexts.filter { it.length <= 16 && !hasTeamCandidateDigits(it) }
        if (shortDigitSegments.size >= 2) {
            for (i in 0 until shortDigitSegments.size - 1) {
                val combined2 = "${shortDigitSegments[i]} ${shortDigitSegments[i + 1]}"
                found.addAll(CodeExtractor.extractTeamCodes(combined2))
            }
        }
        return found.toList()
    }

    private fun collectVisibleNodeTexts(
        filter: (CharSequence) -> Boolean,
        region: NormalizedRegion?,
        scanAllVisibleWindows: Boolean
    ): List<String> {
        val regionRect = region?.let {
            val dm = resources.displayMetrics
            it.toPixelRect(dm.widthPixels, dm.heightPixels)
        }
        val segments = ArrayList<String>(16)
        val tempRect = Rect()

        if (scanAllVisibleWindows) {
            val windowList = try { windows } catch (_: Exception) { null }
            if (!windowList.isNullOrEmpty()) {
                for (win in windowList) {
                    val root = try { win.root } catch (_: Exception) { null } ?: continue
                    if (root.packageName?.toString() == applicationContext.packageName) continue
                    traverseTextNodes(root, segments, filter, regionRect, tempRect, depth = 0, visitedCount = intArrayOf(0))
                }
                if (segments.isNotEmpty()) return segments
            }
        }

        val root = rootInActiveWindow ?: return emptyList()
        if (root.packageName?.toString() == applicationContext.packageName) return emptyList()
        traverseTextNodes(root, segments, filter, regionRect, tempRect, depth = 0, visitedCount = intArrayOf(0))
        return segments
    }

    private fun traverseTextNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<String>,
        filter: (CharSequence) -> Boolean,
        regionRect: Rect?,
        tempRect: Rect,
        depth: Int,
        visitedCount: IntArray
    ) {
        if (depth > MAX_TREE_DEPTH || visitedCount[0] >= MAX_NODES_PER_SCAN) return
        visitedCount[0]++

        try {
            if (depth >= 3 && !node.isVisibleToUser) {
                return
            }

            if (regionRect != null) {
                node.getBoundsInScreen(tempRect)
                if (!tempRect.isEmpty && !Rect.intersects(regionRect, tempRect)) {
                    return
                }
            }

            if (!node.isEditable) {
                val rawText = node.text
                if (rawText != null && filter(rawText)) {
                    out.add(rawText.toString().trim())
                } else {
                    val rawDesc = node.contentDescription
                    if (rawDesc != null && filter(rawDesc)) {
                        out.add(rawDesc.toString().trim())
                    }
                }
            }

            val childCount = node.childCount
            for (i in childCount - 1 downTo 0) {
                if (visitedCount[0] >= MAX_NODES_PER_SCAN) break
                val child = node.getChild(i) ?: continue
                traverseTextNodes(child, out, filter, regionRect, tempRect, depth + 1, visitedCount)
            }
        } catch (_: Throwable) {
        }
    }

    private fun hasAnyDigit(cs: CharSequence): Boolean {
        for (i in 0 until cs.length) {
            if (cs[i] in '0'..'9') return true
        }
        return false
    }

    private fun hasTeamCandidateDigits(cs: CharSequence): Boolean {
        if (cs.length < 7) return false
        var digits = 0
        for (i in 0 until cs.length) {
            if (cs[i] in '0'..'9') {
                digits++
                if (digits >= 7) return true
            }
        }
        return false
    }

    private fun hasCandidateChars(cs: CharSequence, mode: AppCaseMode): Boolean {
        return when (mode) {
            AppCaseMode.MYCODE_G7F -> hasNumericCandidate(cs)
            AppCaseMode.GARENA_CODE -> hasGarenaCandidate(cs)
            AppCaseMode.BOTH -> hasNumericCandidate(cs) || hasGarenaCandidate(cs)
        }
    }

    private fun hasNumericCandidate(cs: CharSequence): Boolean {
        if (cs.length < 15) return false
        var digits = 0
        for (i in 0 until cs.length) {
            if (cs[i] in '0'..'9') {
                digits++
                if (digits >= 15) return true
            }
        }
        return false
    }

    private fun hasGarenaCandidate(cs: CharSequence): Boolean {
        if (cs.length < 12) return false
        var upper = 0
        var digits = 0
        for (i in 0 until cs.length) {
            val ch = cs[i]
            if (ch in 'A'..'Z') {
                upper++
            } else if (ch in '0'..'9') {
                digits++
            }
            if (upper > 0 && digits > 0 && upper + digits >= 12) return true
        }
        return false
    }

    private fun collectAllNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        depth: Int
    ) {
        if (depth > MAX_TREE_DEPTH || out.size >= MAX_NODES_PER_SCAN) return
        out.add(node)
        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (out.size >= MAX_NODES_PER_SCAN) break
            val child = node.getChild(i) ?: continue
            collectAllNodes(child, out, depth + 1)
        }
    }

    companion object {
        private const val MAX_TREE_DEPTH = 32
        private const val MAX_NODES_PER_SCAN = 1500

        private val EXTERNAL_BROWSER_PACKAGES = setOf(
            "com.android.chrome",
            "com.lemurbrowser.exts",
            "com.brave.browser",
            "com.microsoft.emmx",
            "org.mozilla.firefox",
            "com.sec.android.app.sbrowser",
            "com.opera.browser"
        )
    }
}
