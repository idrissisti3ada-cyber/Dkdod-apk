package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.domain.AppCaseMode
import com.example.domain.CodeDistributionMode
import com.example.domain.CodeExtractor
import com.example.domain.PageDistributionPlanner
import com.example.domain.ProcessingSpeed
import com.example.util.BrowserHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates floating browser instances across isolated profile processes (slots 0..7)
 * so multiple Shop2Game / Garena accounts stay logged in and process codes simultaneously.
 */
object FloatingBrowserCoordinator {

    const val ACTION_SLOT_TABS_REPORT = "com.example.ACTION_SLOT_TABS_REPORT"
    const val ACTION_SLOT_CONFIRMED = "com.example.ACTION_SLOT_CONFIRMED"
    const val EXTRA_SLOT_INDEX = "extra_slot_index"
    const val EXTRA_TABS_JSON = "extra_tabs_json"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val tabsBySlot = ConcurrentHashMap<Int, List<FloatingBrowserTabInfo>>()
    private val _allTabs = MutableStateFlow<List<FloatingBrowserTabInfo>>(emptyList())
    val allTabs: StateFlow<List<FloatingBrowserTabInfo>> = _allTabs.asStateFlow()

    @Volatile
    private var receiverRegistered = false

    @Volatile
    private var onConfirmedCallback: (() -> Unit)? = null

    @Volatile
    private var lastShop2GameCompositeKey: Int? = null

    @Volatile
    private var lastGarenaCompositeKey: Int? = null

    fun ensureInitialized(appContext: Context, onConfirmed: () -> Unit) {
        onConfirmedCallback = onConfirmed
        if (receiverRegistered) return
        synchronized(this) {
            if (receiverRegistered) return
            val filter = IntentFilter().apply {
                addAction(ACTION_SLOT_TABS_REPORT)
                addAction(ACTION_SLOT_CONFIRMED)
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    when (intent?.action) {
                        ACTION_SLOT_TABS_REPORT -> {
                            val slot = intent.getIntExtra(EXTRA_SLOT_INDEX, 0).coerceIn(0, 7)
                            val json = intent.getStringExtra(EXTRA_TABS_JSON) ?: "[]"
                            updateSlotTabsFromJson(slot, json)
                        }
                        ACTION_SLOT_CONFIRMED -> {
                            onConfirmedCallback?.invoke()
                        }
                    }
                }
            }
            ContextCompat.registerReceiver(
                appContext.applicationContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
    }

    fun updateSlotTabsDirect(slotIndex: Int, tabs: List<FloatingBrowserTabInfo>) {
        if (tabs.isEmpty()) {
            tabsBySlot.remove(slotIndex)
        } else {
            tabsBySlot[slotIndex] = tabs
        }
        rebuildSnapshot()
    }

    private fun updateSlotTabsFromJson(slotIndex: Int, json: String) {
        val list = decodeTabsJson(json)
        updateSlotTabsDirect(slotIndex, list)
    }

    private fun rebuildSnapshot() {
        val merged = tabsBySlot.entries
            .sortedBy { it.key }
            .flatMap { it.value }
        _allTabs.value = merged
        val browserRects = merged.mapNotNull { tab ->
            val r = Rect(tab.boundsLeft, tab.boundsTop, tab.boundsRight, tab.boundsBottom)
            if (r.width() > 4 && r.height() > 4) ("${tab.slotIndex}_${tab.id}" to r) else null
        }
        OverlayBoundsRegistry.replacePrefixedRects("browser_", browserRects)
    }

    fun hasActiveRedeemPageFor(mode: AppCaseMode): Boolean {
        val tabs = _allTabs.value
        return when (mode) {
            AppCaseMode.MYCODE_G7F -> tabs.any { it.isShop2Game }
            AppCaseMode.GARENA_CODE -> tabs.any { it.isGarenaReward }
            AppCaseMode.BOTH -> tabs.any { it.isShop2Game || it.isGarenaReward }
        }
    }

    fun serviceClassForSlot(slotIndex: Int): Class<out BaseFloatingBrowserService> {
        return when (slotIndex.coerceIn(0, 7)) {
            0 -> FloatingBrowserService::class.java
            1 -> FloatingBrowserSlot1Service::class.java
            2 -> FloatingBrowserSlot2Service::class.java
            3 -> FloatingBrowserSlot3Service::class.java
            4 -> FloatingBrowserSlot4Service::class.java
            5 -> FloatingBrowserSlot5Service::class.java
            6 -> FloatingBrowserSlot6Service::class.java
            else -> FloatingBrowserSlot7Service::class.java
        }
    }

    fun openFloatingBrowser(
        context: Context,
        url: String = BrowserHelper.DEFAULT_REDEEM_URL,
        slotIndex: Int = 0,
        profilePackage: String? = null,
        profileLabel: String = "Main Profile"
    ) {
        val clampedSlot = slotIndex.coerceIn(0, 7)
        val intent = Intent(context, serviceClassForSlot(clampedSlot)).apply {
            action = BaseFloatingBrowserService.ACTION_OPEN_BROWSER
            putExtra(BaseFloatingBrowserService.EXTRA_URL, url)
            putExtra(BaseFloatingBrowserService.EXTRA_PROFILE_PACKAGE, profilePackage)
            putExtra(BaseFloatingBrowserService.EXTRA_PROFILE_LABEL, profileLabel)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun restoreTab(context: Context, slotIndex: Int, tabId: Int) {
        if (tabsBySlot[slotIndex].isNullOrEmpty()) return
        context.startService(
            Intent(context, serviceClassForSlot(slotIndex)).apply {
                action = BaseFloatingBrowserService.ACTION_RESTORE_TAB
                putExtra(BaseFloatingBrowserService.EXTRA_TAB_ID, tabId)
            }
        )
    }

    fun minimizeTab(context: Context, slotIndex: Int, tabId: Int) {
        if (tabsBySlot[slotIndex].isNullOrEmpty()) return
        context.startService(
            Intent(context, serviceClassForSlot(slotIndex)).apply {
                action = BaseFloatingBrowserService.ACTION_MINIMIZE_TAB
                putExtra(BaseFloatingBrowserService.EXTRA_TAB_ID, tabId)
            }
        )
    }

    fun closeTab(context: Context, slotIndex: Int, tabId: Int) {
        if (tabsBySlot[slotIndex].isNullOrEmpty()) return
        context.startService(
            Intent(context, serviceClassForSlot(slotIndex)).apply {
                action = BaseFloatingBrowserService.ACTION_CLOSE_TAB
                putExtra(BaseFloatingBrowserService.EXTRA_TAB_ID, tabId)
            }
        )
    }

    fun closeAll(context: Context) {
        val activeSlots = tabsBySlot.keys.toList()
        for (slot in activeSlots) {
            runCatching {
                context.startService(
                    Intent(context, serviceClassForSlot(slot)).apply {
                        action = BaseFloatingBrowserService.ACTION_CLOSE_ALL
                    }
                )
            }
        }
    }

    fun closeAllAndWipe(context: Context) {
        for (slot in 0..7) {
            runCatching {
                context.startService(
                    Intent(context, serviceClassForSlot(slot)).apply {
                        action = BaseFloatingBrowserService.ACTION_CLOSE_AND_WIPE
                    }
                )
            }
        }
        tabsBySlot.clear()
        _allTabs.value = emptyList()
        OverlayBoundsRegistry.replacePrefixedRects("browser_", emptyList())
    }

    fun releaseAllKeyboardFocus(context: Context) {
        val activeSlots = tabsBySlot.keys.toList()
        for (slot in activeSlots) {
            runCatching {
                context.startService(
                    Intent(context, serviceClassForSlot(slot)).apply {
                        action = BaseFloatingBrowserService.ACTION_RELEASE_FOCUS
                    }
                )
            }
        }
    }

    /**
     * Globally distributes incoming codes across ALL open isolated floating profile pages.
     * - Expects [codes] in final priority order when [codesAlreadyOrdered] is true (avoids double-permutation!).
     * - Supports both [CodeDistributionMode.ONE_PER_PAGE] and [CodeDistributionMode.FILL_ALL_NO_REPEAT].
     * - Passes [processingSpeed] to browser JS confirm routines & staggered wave timing.
     */
    fun distributeAndDispatchCodes(
        context: Context,
        codes: List<String>,
        mode: AppCaseMode,
        customOrder: List<Int>,
        distributionMode: CodeDistributionMode = CodeDistributionMode.ONE_PER_PAGE,
        processingSpeed: ProcessingSpeed = ProcessingSpeed.FAST,
        codesAlreadyOrdered: Boolean = true,
        alreadyProcessedCodes: Set<String> = emptySet(),
        onCodesDispatched: ((List<String>) -> Unit)? = null
    ) {
        val tabs = _allTabs.value
        if (codes.isEmpty() || tabs.isEmpty()) return

        val orderedCodes = if (codesAlreadyOrdered) {
            codes
        } else {
            PageDistributionPlanner.reorderCodes(codes, customOrder)
        }

        // waveIndex -> slotIndex -> list of (tabId, code, targetMode)
        val allocByWaveAndSlot = LinkedHashMap<Int, LinkedHashMap<Int, MutableList<Triple<Int, String, AppCaseMode>>>>()
        val dispatchedCodes = ArrayList<String>(orderedCodes.size)

        fun planForTarget(targetCodes: List<String>, targetMode: AppCaseMode) {
            if (targetCodes.isEmpty()) return
            val eligible = tabs.filter { tab ->
                when (targetMode) {
                    AppCaseMode.MYCODE_G7F -> tab.isShop2Game
                    AppCaseMode.GARENA_CODE -> tab.isGarenaReward
                    AppCaseMode.BOTH -> tab.isShop2Game || tab.isGarenaReward
                }
            }.map { tab ->
                val compositeKey = (tab.slotIndex * 10_000) + tab.id
                compositeKey to tab
            }
            if (eligible.isEmpty()) return

            val lastKey = when (targetMode) {
                AppCaseMode.GARENA_CODE -> lastGarenaCompositeKey
                else -> lastShop2GameCompositeKey
            }
            val plan = PageDistributionPlanner.distribute(
                codes = targetCodes,
                eligiblePages = eligible,
                lastProcessedPageId = lastKey,
                customOrder = emptyList(), // already ordered above
                distributionMode = distributionMode,
                alreadyProcessedCodes = alreadyProcessedCodes,
                preferFirstPageForMultiCodeBatch = customOrder.isNotEmpty() || targetCodes.size > 1
            )
            when (targetMode) {
                AppCaseMode.GARENA_CODE -> lastGarenaCompositeKey = plan.nextLastProcessedPageId
                else -> lastShop2GameCompositeKey = plan.nextLastProcessedPageId
            }
            for (alloc in plan.allocations) {
                dispatchedCodes.add(alloc.code)
                val bySlot = allocByWaveAndSlot.getOrPut(alloc.waveIndex) { LinkedHashMap() }
                val list = bySlot.getOrPut(alloc.page.slotIndex) { ArrayList() }
                list.add(Triple(alloc.page.id, alloc.code, targetMode))
            }
        }

        if (mode == AppCaseMode.BOTH) {
            val s2gCodes = orderedCodes.filter { CodeExtractor.isValidNumericCode(it) }
            val garenaCodes = orderedCodes.filter { CodeExtractor.isValidGarenaCode(it) }
            planForTarget(s2gCodes, AppCaseMode.MYCODE_G7F)
            planForTarget(garenaCodes, AppCaseMode.GARENA_CODE)
        } else {
            planForTarget(orderedCodes, mode)
        }

        if (dispatchedCodes.isNotEmpty()) {
            onCodesDispatched?.invoke(dispatchedCodes)
        }

        val appCtx = context.applicationContext
        for ((waveIndex, allocBySlot) in allocByWaveAndSlot) {
            val sendWave = Runnable {
                for ((slot, items) in allocBySlot) {
                    val payload = JSONArray().apply {
                        for ((tabId, code, targetMode) in items) {
                            put(JSONObject().apply {
                                put("tabId", tabId)
                                put("code", code)
                                put("mode", targetMode.id)
                                put("speed", processingSpeed.id)
                            })
                        }
                    }.toString()

                    runCatching {
                        appCtx.startService(
                            Intent(appCtx, serviceClassForSlot(slot)).apply {
                                action = BaseFloatingBrowserService.ACTION_REDEEM_ALLOCATIONS
                                putExtra(BaseFloatingBrowserService.EXTRA_ALLOCATIONS_JSON, payload)
                            }
                        )
                    }
                }
            }
            if (waveIndex == 0) {
                sendWave.run()
            } else {
                mainHandler.postDelayed(sendWave, waveIndex * processingSpeed.batchWaveStaggerMs)
            }
        }
    }

    fun encodeTabsJson(tabs: List<FloatingBrowserTabInfo>): String {
        val arr = JSONArray()
        for (t in tabs) {
            arr.put(JSONObject().apply {
                put("id", t.id)
                put("slotIndex", t.slotIndex)
                put("url", t.url)
                put("title", t.title)
                put("profileName", t.profileName)
                put("isMinimized", t.isMinimizedToBubble)
                put("isConfirmed", t.isConfirmed)
                put("isShop2Game", t.isShop2Game)
                put("isGarenaReward", t.isGarenaReward)
                put("bL", t.boundsLeft)
                put("bT", t.boundsTop)
                put("bR", t.boundsRight)
                put("bB", t.boundsBottom)
            })
        }
        return arr.toString()
    }

    fun decodeTabsJson(json: String): List<FloatingBrowserTabInfo> {
        return runCatching {
            val arr = JSONArray(json)
            val list = ArrayList<FloatingBrowserTabInfo>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                list.add(
                    FloatingBrowserTabInfo(
                        id = obj.optInt("id"),
                        slotIndex = obj.optInt("slotIndex"),
                        url = obj.optString("url"),
                        title = obj.optString("title"),
                        profileName = obj.optString("profileName"),
                        isMinimizedToBubble = obj.optBoolean("isMinimized"),
                        isConfirmed = obj.optBoolean("isConfirmed"),
                        isShop2Game = obj.optBoolean("isShop2Game"),
                        isGarenaReward = obj.optBoolean("isGarenaReward"),
                        boundsLeft = obj.optInt("bL", 0),
                        boundsTop = obj.optInt("bT", 0),
                        boundsRight = obj.optInt("bR", 0),
                        boundsBottom = obj.optInt("bB", 0)
                    )
                )
            }
            list
        }.getOrDefault(emptyList())
    }
}
