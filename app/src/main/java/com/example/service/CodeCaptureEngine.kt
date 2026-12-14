package com.example.service

import android.content.Context
import com.example.data.preferences.PreferencesRepository
import com.example.domain.AppCaseMode
import com.example.domain.CodeDistributionMode
import com.example.domain.CodeExtractor
import com.example.domain.PageDistributionPlanner
import com.example.domain.ScreenCoord
import com.example.domain.SourceApp
import com.example.util.ClipboardHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class CapturedCodeEvent(
    val codes: List<String>,
    val clipboardText: String,
    val sourceApp: SourceApp,
    val caseMode: AppCaseMode,
    val senderTitle: String,
    val timestampMillis: Long
)

class CodeCaptureEngine(
    private val appContext: Context,
    private val preferencesRepository: PreferencesRepository
) {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _capturedEvents = MutableSharedFlow<CapturedCodeEvent>(extraBufferCapacity = 64)
    val capturedEvents: SharedFlow<CapturedCodeEvent> = _capturedEvents.asSharedFlow()

    private val _confirmedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    val confirmedEvents: SharedFlow<Unit> = _confirmedEvents.asSharedFlow()

    private val _teamCodeTriggeredEvents = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val teamCodeTriggeredEvents: SharedFlow<String> = _teamCodeTriggeredEvents.asSharedFlow()

    private val _noRepeatProcessedCount = MutableStateFlow(0)
    val noRepeatProcessedCount: StateFlow<Int> = _noRepeatProcessedCount.asStateFlow()

    private val pendingClipboardCode = AtomicReference<String?>(null)

    // Existing screen/notification baseline at activation
    private val baselineIgnoredKeys = ConcurrentHashMap.newKeySet<String>()
    // Session-level seen keys for Continuous OCR Watcher (prevents re-spamming static screen codes)
    private val continuousOcrSessionSeenKeys = ConcurrentHashMap.newKeySet<String>()
    // Session-level seen keys for Accessibility screen reads (prevents re-spamming static WhatsApp/IG screens)
    private val activeScreenSessionSeenKeys = ConcurrentHashMap.newKeySet<String>()
    // Persistent across triggers while FILL_ALL_NO_REPEAT is used (resettable manually or on wipe/mode change if desired)
    private val noRepeatProcessedCodes = ConcurrentHashMap.newKeySet<String>()
    // Cooldown map for live incoming notifications
    private val recentNotificationTimestamps = ConcurrentHashMap<String, Long>()

    private val continuousOcrNeedsBaseline = AtomicBoolean(false)
    private val teamCodeOcrNeedsBaseline = AtomicBoolean(false)

    private val teamCodeBaselineKeys = ConcurrentHashMap.newKeySet<String>()
    private val teamCodeSessionSeenKeys = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var screenBaselineProvider: ((AppCaseMode) -> List<String>)? = null

    @Volatile
    private var teamCodeBaselineProvider: (() -> List<String>)? = null

    @Volatile
    private var notificationBaselineProvider: ((AppCaseMode) -> List<String>)? = null

    @Volatile
    private var scanHashResetter: (() -> Unit)? = null

    @Volatile
    private var externalBrowserAutoRedeemHandler: ((String, AppCaseMode) -> Unit)? = null

    @Volatile
    private var screenOcrHandler: (() -> Unit)? = null

    @Volatile
    private var continuousMainOcrHandler: (() -> Unit)? = null

    @Volatile
    private var continuousTeamCodeOcrHandler: (() -> Unit)? = null

    @Volatile
    private var teamCodeGestureHandler: ((ScreenCoord, ScreenCoord?, Long, Long, (Boolean) -> Unit) -> Unit)? = null

    @Volatile
    private var teamCodeClipboardCopier: ((String, () -> Unit) -> Unit)? = null

    @Volatile
    private var floatingBrowserFocusReleaser: (() -> Unit)? = null

    fun registerScreenBaselineProvider(provider: ((AppCaseMode) -> List<String>)?) {
        screenBaselineProvider = provider
    }

    fun registerTeamCodeBaselineProvider(provider: (() -> List<String>)?) {
        teamCodeBaselineProvider = provider
    }

    fun registerNotificationBaselineProvider(provider: ((AppCaseMode) -> List<String>)?) {
        notificationBaselineProvider = provider
    }

    fun registerScanHashResetter(resetter: (() -> Unit)?) {
        scanHashResetter = resetter
    }

    fun registerExternalBrowserAutoRedeemHandler(handler: ((String, AppCaseMode) -> Unit)?) {
        externalBrowserAutoRedeemHandler = handler
    }

    fun registerScreenOcrHandler(handler: (() -> Unit)?) {
        screenOcrHandler = handler
    }

    fun registerContinuousMainOcrHandler(handler: (() -> Unit)?) {
        continuousMainOcrHandler = handler
    }

    fun registerContinuousTeamCodeOcrHandler(handler: (() -> Unit)?) {
        continuousTeamCodeOcrHandler = handler
    }

    fun registerTeamCodeGestureHandler(handler: ((ScreenCoord, ScreenCoord?, Long, Long, (Boolean) -> Unit) -> Unit)?) {
        teamCodeGestureHandler = handler
    }

    fun registerTeamCodeClipboardCopier(copier: ((String, () -> Unit) -> Unit)?) {
        teamCodeClipboardCopier = copier
    }

    fun registerFloatingBrowserFocusReleaser(releaser: (() -> Unit)?) {
        floatingBrowserFocusReleaser = releaser
    }

    fun releaseFloatingBrowserFocus() {
        runCatching { floatingBrowserFocusReleaser?.invoke() }
    }

    fun requestInstantScreenOcr(): Boolean {
        val handler = screenOcrHandler ?: return false
        handler.invoke()
        return true
    }

    fun requestContinuousMainOcrScan(): Boolean {
        val handler = continuousMainOcrHandler ?: return false
        handler.invoke()
        return true
    }

    fun requestContinuousTeamCodeOcrScan(): Boolean {
        val handler = continuousTeamCodeOcrHandler ?: return false
        handler.invoke()
        return true
    }

    fun testTeamCodeGesture(): Boolean {
        val cfg = preferencesRepository.currentFast().teamCodeConfig
        val c1 = cfg.coord1 ?: return false
        val handler = teamCodeGestureHandler ?: return false
        handler.invoke(c1, cfg.coord2, cfg.copyToClickDelayMs, cfg.tapDelayMs) {}
        return true
    }

    fun notifyConfirmed() {
        _confirmedEvents.tryEmit(Unit)
    }

    fun clearNoRepeatHistory() {
        noRepeatProcessedCodes.clear()
        _noRepeatProcessedCount.value = 0
    }

    fun markCodesProcessedInNoRepeat(codes: Collection<String>) {
        if (codes.isEmpty()) return
        noRepeatProcessedCodes.addAll(codes)
        _noRepeatProcessedCount.value = noRepeatProcessedCodes.size
    }

    fun snapshotNoRepeatProcessedCodes(): Set<String> = noRepeatProcessedCodes.toSet()

    /**
     * Snapshots codes already visible on screen or in active notifications when the user
     * starts/resumes monitoring or switches modes, so pre-existing codes are ignored.
     */
    fun activateWaitingSession(modeOverride: AppCaseMode? = null) {
        val mode = modeOverride ?: preferencesRepository.currentFast().activeCaseMode
        baselineIgnoredKeys.clear()
        activeScreenSessionSeenKeys.clear()
        recentNotificationTimestamps.clear()
        runCatching { scanHashResetter?.invoke() }
        runCatching {
            screenBaselineProvider?.invoke(mode)?.forEach {
                val key = keyFor(mode, it)
                baselineIgnoredKeys.add(key)
                activeScreenSessionSeenKeys.add(key)
            }
        }
        runCatching {
            notificationBaselineProvider?.invoke(mode)?.forEach {
                baselineIgnoredKeys.add(keyFor(mode, it))
            }
        }
    }

    /**
     * Starts a clean Continuous OCR Watcher session:
     * 1) Records currently visible Accessibility codes immediately.
     * 2) Marks [continuousOcrNeedsBaseline] so the very first OCR bitmap scan captures
     *    all pre-existing screen codes into [continuousOcrSessionSeenKeys] WITHOUT triggering!
     * Only codes that appear AFTER activation will be processed, once per code.
     */
    fun activateContinuousOcrSession() {
        val mode = preferencesRepository.currentFast().activeCaseMode
        continuousOcrSessionSeenKeys.clear()
        baselineIgnoredKeys.clear()
        continuousOcrNeedsBaseline.set(true)
        runCatching {
            screenBaselineProvider?.invoke(mode)?.forEach {
                val key = keyFor(mode, it)
                baselineIgnoredKeys.add(key)
                continuousOcrSessionSeenKeys.add(key)
            }
        }
        // Trigger immediate silent baseline OCR shot if service is connected
        runCatching { continuousMainOcrHandler?.invoke() }
    }

    fun activateTeamCodeWaitingSession(captureOcrBaseline: Boolean = false) {
        teamCodeBaselineKeys.clear()
        teamCodeSessionSeenKeys.clear()
        runCatching { scanHashResetter?.invoke() }
        runCatching {
            teamCodeBaselineProvider?.invoke()?.forEach {
                teamCodeBaselineKeys.add(it)
                teamCodeSessionSeenKeys.add(it)
            }
        }
        val tcOcrOn = captureOcrBaseline || preferencesRepository.currentFast().teamCodeConfig.continuousOcrActive
        teamCodeOcrNeedsBaseline.set(tcOcrOn)
        if (tcOcrOn) {
            runCatching { continuousTeamCodeOcrHandler?.invoke() }
        }
    }

    fun processIncomingNotification(
        packageName: String,
        senderTitle: String,
        combinedText: String
    ) {
        processTextSegments(
            packageName = packageName,
            senderTitle = senderTitle,
            nodeTexts = listOf(combinedText),
            fromLiveNotification = true
        )
    }

    fun processScreenNodes(
        packageName: String,
        senderTitle: String,
        nodeTexts: List<String>
    ) {
        processTextSegments(
            packageName = packageName,
            senderTitle = senderTitle,
            nodeTexts = nodeTexts,
            fromLiveNotification = false
        )
    }

    private fun processTextSegments(
        packageName: String,
        senderTitle: String,
        nodeTexts: List<String>,
        fromLiveNotification: Boolean
    ) {
        val sourceApp = SourceApp.fromPackageName(packageName) ?: return
        if (nodeTexts.isEmpty()) return

        val prefs = preferencesRepository.currentFast()
        if (!prefs.hasValidAccess() || !prefs.monitoringActive || !prefs.isAppEnabled(sourceApp)) {
            return
        }
        val mode = prefs.activeCaseMode

        val extracted = LinkedHashSet<String>()
        for (segment in nodeTexts) {
            if (segment.isNotBlank()) {
                extracted.addAll(CodeExtractor.extractCodes(segment, mode))
            }
        }
        if (extracted.isEmpty()) return

        dispatchFilteredMainCodes(
            candidates = extracted.toList(),
            mode = mode,
            sourceApp = sourceApp,
            senderTitle = senderTitle,
            fromLiveNotification = fromLiveNotification
        )
    }

    /**
     * Continuous OCR Watcher:
     * - On first scan after activation ([continuousOcrNeedsBaseline]), absorbs pre-existing screen
     *   codes into baseline without firing.
     * - Afterwards, emits ONLY newly appearing codes once per continuous OCR session (zero spamming).
     */
    fun submitContinuousOcrCodes(
        rawCodes: List<String>,
        mode: AppCaseMode = preferencesRepository.currentFast().activeCaseMode
    ) {
        val prefs = preferencesRepository.currentFast()
        if (!prefs.hasValidAccess() || !prefs.continuousOcrActive) return

        val distinct = rawCodes.distinct()
        if (continuousOcrNeedsBaseline.compareAndSet(true, false)) {
            for (code in distinct) {
                val key = keyFor(mode, code)
                baselineIgnoredKeys.add(key)
                continuousOcrSessionSeenKeys.add(key)
            }
            return
        }

        if (distinct.isEmpty()) return
        dispatchFilteredMainCodes(
            candidates = distinct,
            mode = mode,
            sourceApp = SourceApp.OCR,
            senderTitle = "OCR Watcher",
            fromLiveNotification = false
        )
    }

    /**
     * Double-tap Instant Screen OCR: immediately copies & distributes on demand.
     * Still avoids repeating codes if FILL_ALL_NO_REPEAT is enabled and already processed,
     * OR lets user force single-shot? Wait: instant double-tap manual OCR is explicitly triggered
     * by the user right now, unless FILL_ALL_NO_REPEAT explicitly protects against duplicate processing.
     */
    fun submitManualOcrCodes(
        rawCodes: List<String>,
        mode: AppCaseMode = preferencesRepository.currentFast().activeCaseMode
    ) {
        if (rawCodes.isEmpty()) return
        val prefs = preferencesRepository.currentFast()
        val nowMillis = System.currentTimeMillis()
        if (!prefs.hasValidAccess(nowMillis)) return

        val filtered = if (prefs.distributionMode == CodeDistributionMode.FILL_ALL_NO_REPEAT) {
            rawCodes.distinct().filter { it !in noRepeatProcessedCodes }
        } else {
            rawCodes.distinct()
        }
        if (filtered.isEmpty()) return

        // Reorder ONCE here; FloatingBrowserCoordinator must NOT reorder a second time!
        val orderedCodes = PageDistributionPlanner.reorderCodes(
            codes = filtered,
            customOrder = prefs.customCodeOrder
        )
        emitCapturedEvent(
            orderedCodes = orderedCodes,
            mode = mode,
            sourceApp = SourceApp.OCR,
            senderTitle = "Screen OCR",
            nowMillis = nowMillis
        )
    }

    private fun dispatchFilteredMainCodes(
        candidates: List<String>,
        mode: AppCaseMode,
        sourceApp: SourceApp,
        senderTitle: String,
        fromLiveNotification: Boolean
    ) {
        val prefs = preferencesRepository.currentFast()
        val nowMillis = System.currentTimeMillis()
        pruneExpiredNotificationCodes(nowMillis)

        val newlyCaptured = ArrayList<String>(candidates.size)
        for (code in candidates) {
            if (prefs.distributionMode == CodeDistributionMode.FILL_ALL_NO_REPEAT &&
                code in noRepeatProcessedCodes
            ) {
                continue
            }

            val key = keyFor(mode, code)
            if (sourceApp == SourceApp.OCR) {
                if (baselineIgnoredKeys.contains(key)) continue
                if (!continuousOcrSessionSeenKeys.add(key)) continue
                newlyCaptured.add(code)
            } else if (fromLiveNotification) {
                // Live incoming notifications allow re-arrival only after 15s cooldown (unless No-Repeat mode)
                baselineIgnoredKeys.remove(key)
                val lastSeen = recentNotificationTimestamps[key]
                if (lastSeen == null || (nowMillis - lastSeen) >= NOTIFICATION_COOLDOWN_MS) {
                    recentNotificationTimestamps[key] = nowMillis
                    activeScreenSessionSeenKeys.add(key)
                    newlyCaptured.add(code)
                }
            } else {
                // Accessibility live screen watch: never re-spam static text already seen in this session
                if (baselineIgnoredKeys.contains(key)) continue
                if (!activeScreenSessionSeenKeys.add(key)) continue
                newlyCaptured.add(code)
            }
        }

        if (newlyCaptured.isEmpty()) return

        // Reorder ONCE here according to user's priority order
        val orderedCodes = PageDistributionPlanner.reorderCodes(
            codes = newlyCaptured,
            customOrder = prefs.customCodeOrder
        )
        emitCapturedEvent(
            orderedCodes = orderedCodes,
            mode = mode,
            sourceApp = sourceApp,
            senderTitle = senderTitle,
            nowMillis = nowMillis
        )
    }

    private fun emitCapturedEvent(
        orderedCodes: List<String>,
        mode: AppCaseMode,
        sourceApp: SourceApp,
        senderTitle: String,
        nowMillis: Long
    ) {
        val prefs = preferencesRepository.currentFast()
        val clipboardPayload = orderedCodes.joinToString(separator = "\n")
        pendingClipboardCode.set(clipboardPayload)

        if (prefs.distributionMode == CodeDistributionMode.FILL_ALL_NO_REPEAT) {
            noRepeatProcessedCodes.addAll(orderedCodes)
            _noRepeatProcessedCount.value = noRepeatProcessedCodes.size
        }

        // Prevent continuous OCR from immediately re-capturing a code that just appeared
        for (code in orderedCodes) {
            continuousOcrSessionSeenKeys.add(keyFor(mode, code))
        }

        _capturedEvents.tryEmit(
            CapturedCodeEvent(
                codes = orderedCodes,
                clipboardText = clipboardPayload,
                sourceApp = sourceApp,
                caseMode = mode,
                senderTitle = senderTitle,
                timestampMillis = nowMillis
            )
        )

        if (prefs.autoRedeemShop2Game) {
            val firstCode = orderedCodes.first()
            val resolvedMode = if (mode == AppCaseMode.BOTH) {
                CodeExtractor.classifyCodeTargetMode(firstCode) ?: AppCaseMode.MYCODE_G7F
            } else {
                mode
            }
            externalBrowserAutoRedeemHandler?.invoke(firstCode, resolvedMode)
        }

        ClipboardHelper.triggerFeedback(
            context = appContext,
            vibrate = prefs.vibrateOnCopy,
            sound = prefs.soundOnCopy
        )
    }

    /**
     * Independent TeamCode pipeline: completely decoupled from Shop2Game/Garena notification rules.
     * - Ignores pre-existing codes captured at activation (both Accessibility & initial OCR scan).
     * - Triggers once per newly appearing 7-digit code in the session, then dispatches Coord #1 & #2.
     */
    fun processTeamCodeCandidates(
        rawCodes: List<String>,
        fromOcr: Boolean
    ) {
        val prefs = preferencesRepository.currentFast()
        val cfg = prefs.teamCodeConfig
        val nowMillis = System.currentTimeMillis()
        if (!prefs.hasValidAccess(nowMillis) || !cfg.enabled) return
        if (fromOcr && !cfg.continuousOcrActive) return
        if (!fromOcr && !cfg.waitingActive) return

        val validDistinct = rawCodes.distinct().filter { CodeExtractor.isValidTeamCode(it) }

        if (fromOcr && teamCodeOcrNeedsBaseline.compareAndSet(true, false)) {
            teamCodeBaselineKeys.addAll(validDistinct)
            teamCodeSessionSeenKeys.addAll(validDistinct)
            return
        }

        if (validDistinct.isEmpty()) return

        var selectedCode: String? = null
        for (code in validDistinct) {
            if (teamCodeBaselineKeys.contains(code)) continue
            if (teamCodeSessionSeenKeys.add(code)) {
                selectedCode = code
                break
            }
        }
        val codeToProcess = selectedCode ?: return

        pendingClipboardCode.set(codeToProcess)
        _teamCodeTriggeredEvents.tryEmit(codeToProcess)

        val copyDelayMs = cfg.copyToClickDelayMs
        val tapDelayMs = cfg.tapDelayMs
        val c1 = cfg.coord1
        val c2 = cfg.coord2

        val dispatchTapsAfterCopy = {
            if (c1 != null) {
                teamCodeGestureHandler?.invoke(c1, c2, copyDelayMs, tapDelayMs) {}
            }
        }

        val copier = teamCodeClipboardCopier
        if (copier != null) {
            copier.invoke(codeToProcess) {
                dispatchTapsAfterCopy()
            }
        } else {
            ClipboardHelper.copyToClipboard(appContext, codeToProcess)
            dispatchTapsAfterCopy()
        }

        ClipboardHelper.triggerFeedback(
            context = appContext,
            vibrate = prefs.vibrateOnCopy,
            sound = prefs.soundOnCopy
        )
    }

    private fun pruneExpiredNotificationCodes(nowMillis: Long) {
        if (recentNotificationTimestamps.size < 24) return
        val iterator = recentNotificationTimestamps.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (nowMillis - entry.value >= NOTIFICATION_COOLDOWN_MS) {
                iterator.remove()
            }
        }
        if (recentNotificationTimestamps.size > 128) {
            recentNotificationTimestamps.clear()
        }
    }

    fun consumePendingClipboardCode(): String? = pendingClipboardCode.getAndSet(null)

    fun peekPendingClipboardCode(): String? = pendingClipboardCode.get()

    private fun keyFor(mode: AppCaseMode, code: String): String = "${mode.id}:$code"

    companion object {
        private const val NOTIFICATION_COOLDOWN_MS = 15_000L
    }
}
