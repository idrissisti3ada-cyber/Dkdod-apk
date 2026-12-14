package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.MyCodeApp
import com.example.R
import com.example.data.preferences.MonitorPreferences
import com.example.domain.AppCaseMode
import com.example.util.ClipboardHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class CodeMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var bubbleManager: FloatingBubbleManager
    private lateinit var teamCodeBubbleManager: TeamCodeBubbleManager
    private var stateJob: Job? = null
    private var eventJob: Job? = null
    private var confirmJob: Job? = null
    private var teamCodeEventJob: Job? = null
    private var expiryJob: Job? = null
    private var continuousMainOcrJob: Job? = null
    private var continuousTeamCodeOcrJob: Job? = null
    private var unlockReceiverRegistered = false

    private val appContainer by lazy { (application as MyCodeApp).container }

    private val screenUnlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_USER_PRESENT || action == Intent.ACTION_SCREEN_ON) {
                val pending = appContainer.captureEngine.peekPendingClipboardCode() ?: return
                bubbleManager.copyViaOverlayFocus(pending)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        ScreenOcrProcessor.warmup()

        FloatingBrowserCoordinator.ensureInitialized(applicationContext) {
            appContainer.captureEngine.notifyConfirmed()
        }

        appContainer.captureEngine.registerFloatingBrowserFocusReleaser {
            if (FloatingBrowserCoordinator.allTabs.value.isNotEmpty()) {
                FloatingBrowserCoordinator.releaseAllKeyboardFocus(applicationContext)
            }
        }

        bubbleManager = FloatingBubbleManager(
            context = this,
            onToggleMonitoring = {
                serviceScope.launch {
                    val current = appContainer.preferencesRepository.current()
                    val nextActive = !current.monitoringActive
                    if (nextActive) {
                        appContainer.captureEngine.activateWaitingSession(current.activeCaseMode)
                    }
                    appContainer.preferencesRepository.setMonitoringActive(nextActive)
                    ClipboardHelper.vibrateShort(this@CodeMonitorService, 30L)
                }
            },
            onDoubleTapOcr = {
                val started = appContainer.captureEngine.requestInstantScreenOcr()
                if (!started) {
                    Toast.makeText(
                        this@CodeMonitorService,
                        "Enable Accessibility permission for Screen OCR",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onTripleTapToggleContinuousOcr = {
                serviceScope.launch {
                    val current = appContainer.preferencesRepository.current()
                    val nextOcr = !current.continuousOcrActive
                    if (nextOcr) {
                        appContainer.captureEngine.activateContinuousOcrSession()
                    }
                    appContainer.preferencesRepository.setContinuousOcrActive(nextOcr)
                    Toast.makeText(
                        this@CodeMonitorService,
                        if (nextOcr) "OCR Watcher Active (waiting for new codes)" else "OCR Watcher Stopped",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onLongPressSelectArea = {
                openMainRegionSelector()
            },
            onBeforeRequestFocus = {
                appContainer.captureEngine.releaseFloatingBrowserFocus()
            },
            onClipboardSynced = {
                appContainer.captureEngine.consumePendingClipboardCode()
            }
        )

        teamCodeBubbleManager = TeamCodeBubbleManager(
            context = this,
            onSingleTapToggleWaiting = {
                serviceScope.launch {
                    val cfg = appContainer.preferencesRepository.current().teamCodeConfig
                    val nextWaiting = !cfg.waitingActive
                    if (nextWaiting) {
                        appContainer.captureEngine.activateTeamCodeWaitingSession()
                    }
                    appContainer.preferencesRepository.setTeamCodeWaitingActive(nextWaiting)
                    ClipboardHelper.vibrateShort(this@CodeMonitorService, 30L)
                }
            },
            onDoubleTapPickCoord = {
                openTeamCodeCoordPicker(slotOverride = null)
            },
            onTripleTapSelectArea = {
                openTeamCodeRegionSelector()
            },
            onLongPressToggleOcrWatcher = {
                serviceScope.launch {
                    val cfg = appContainer.preferencesRepository.current().teamCodeConfig
                    val nextOcr = !cfg.continuousOcrActive
                    if (nextOcr) {
                        appContainer.captureEngine.activateTeamCodeWaitingSession(captureOcrBaseline = true)
                    }
                    appContainer.preferencesRepository.setTeamCodeContinuousOcrActive(nextOcr)
                    Toast.makeText(
                        this@CodeMonitorService,
                        if (nextOcr) "TeamCode OCR Watcher Active" else "TeamCode OCR Watcher Stopped",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )

        appContainer.captureEngine.registerTeamCodeClipboardCopier { code, onCopied ->
            teamCodeBubbleManager.copyInstantAndThen(code) {
                appContainer.captureEngine.consumePendingClipboardCode()
                onCopied()
            }
        }

        registerScreenUnlockReceiver()
        observeStateAndEvents()
    }

    private fun openMainRegionSelector() {
        val currentRegion = appContainer.preferencesRepository.currentFast().mainWatchRegion
        RegionSelectorOverlay.showRegionPicker(
            context = this,
            title = "Select Watch Area",
            initialRegion = currentRegion,
            allowKindSelection = true,
            accentHex = "#38BDF8",
            onSave = { region ->
                serviceScope.launch {
                    appContainer.preferencesRepository.setMainWatchRegion(region)
                    Toast.makeText(
                        this@CodeMonitorService,
                        if (region == null) "Watching Full Screen" else "Area Saved (${region.watcherKind.label})",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )
    }

    private fun openTeamCodeRegionSelector() {
        val currentRegion = appContainer.preferencesRepository.currentFast().teamCodeConfig.watchRegion
        RegionSelectorOverlay.showRegionPicker(
            context = this,
            title = "TeamCode Watch Area",
            initialRegion = currentRegion,
            allowKindSelection = false,
            accentHex = "#C084FC",
            onSave = { region ->
                serviceScope.launch {
                    appContainer.preferencesRepository.setTeamCodeWatchRegion(region)
                    Toast.makeText(
                        this@CodeMonitorService,
                        if (region == null) "TeamCode Watching Full Screen" else "TeamCode Area Saved",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )
    }

    private fun openTeamCodeCoordPicker(slotOverride: Int?) {
        val cfg = appContainer.preferencesRepository.currentFast().teamCodeConfig
        val slotToShow = slotOverride ?: cfg.nextCoordSlotToPick
        RegionSelectorOverlay.showCoordPicker(
            context = this,
            slotNumber = slotToShow,
            existingCoord1 = cfg.coord1,
            existingCoord2 = cfg.coord2,
            onPicked = { coord ->
                serviceScope.launch {
                    val savedSlot = if (slotOverride != null) {
                        appContainer.preferencesRepository.updateTeamCodeCoord(slotOverride, coord)
                        slotOverride
                    } else {
                        appContainer.preferencesRepository.saveTeamCodeCoordPickedFromBubble(coord)
                    }
                    Toast.makeText(
                        this@CodeMonitorService,
                        "Saved Click #$savedSlot (${coord.x.toInt()}, ${coord.y.toInt()})",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_MONITORING -> {
                serviceScope.launch {
                    val current = appContainer.preferencesRepository.current()
                    val nextActive = !current.monitoringActive
                    if (nextActive) {
                        appContainer.captureEngine.activateWaitingSession(current.activeCaseMode)
                    }
                    appContainer.preferencesRepository.setMonitoringActive(nextActive)
                }
            }

            ACTION_SWITCH_CASE -> {
                serviceScope.launch {
                    val current = appContainer.preferencesRepository.current()
                    val nextMode = when (current.activeCaseMode) {
                        AppCaseMode.MYCODE_G7F -> AppCaseMode.GARENA_CODE
                        AppCaseMode.GARENA_CODE -> AppCaseMode.BOTH
                        AppCaseMode.BOTH -> AppCaseMode.MYCODE_G7F
                    }
                    appContainer.preferencesRepository.setActiveCaseMode(nextMode)
                    appContainer.captureEngine.activateWaitingSession(nextMode)
                }
            }

            ACTION_PICK_MAIN_REGION -> {
                openMainRegionSelector()
            }

            ACTION_PICK_TEAMCODE_REGION -> {
                openTeamCodeRegionSelector()
            }

            ACTION_PICK_TEAMCODE_COORD -> {
                val slot = intent.getIntExtra(EXTRA_COORD_SLOT, 0).takeIf { it == 1 || it == 2 }
                openTeamCodeCoordPicker(slotOverride = slot)
            }

            ACTION_STOP_SERVICE -> {
                stopContinuousOcrLoops()
                RegionSelectorOverlay.dismissAll(this)
                bubbleManager.hide()
                teamCodeBubbleManager.hide()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }

        serviceScope.launch {
            val prefs = appContainer.preferencesRepository.current()
            val notif = buildNotification(prefs)
            promoteToForeground(notif)
        }

        return START_STICKY
    }

    private fun observeStateAndEvents() {
        stateJob?.cancel()
        stateJob = serviceScope.launch {
            appContainer.preferencesRepository.preferencesFlow.collect { prefs ->
                if (!prefs.hasValidAccess()) {
                    expiryJob?.cancel()
                    stopContinuousOcrLoops()
                    RegionSelectorOverlay.dismissAll(this@CodeMonitorService)
                    bubbleManager.hide()
                    teamCodeBubbleManager.hide()
                    FloatingBrowserCoordinator.closeAll(this@CodeMonitorService)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }

                scheduleExpiryCheck(prefs)
                syncContinuousOcrLoops(prefs)

                val needMainBubble = prefs.hasAnyAppEnabled || prefs.continuousOcrActive
                val needTeamCodeBubble = prefs.teamCodeConfig.enabled

                if (!needMainBubble && !needTeamCodeBubble) {
                    RegionSelectorOverlay.dismissAll(this@CodeMonitorService)
                    bubbleManager.hide()
                    teamCodeBubbleManager.hide()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }

                promoteToForeground(buildNotification(prefs))

                if (needMainBubble) {
                    bubbleManager.showOrUpdate(
                        active = prefs.monitoringActive,
                        caseMode = prefs.activeCaseMode,
                        continuousOcrActive = prefs.continuousOcrActive,
                        regionSet = prefs.mainWatchRegion != null
                    )
                } else {
                    bubbleManager.hide()
                }

                if (needTeamCodeBubble) {
                    val tc = prefs.teamCodeConfig
                    teamCodeBubbleManager.showOrUpdate(
                        waitingActive = tc.waitingActive,
                        ocrActive = tc.continuousOcrActive,
                        regionSet = tc.watchRegion != null,
                        nextCoordSlotToPick = tc.nextCoordSlotToPick
                    )
                } else {
                    teamCodeBubbleManager.hide()
                }
            }
        }

        eventJob?.cancel()
        eventJob = serviceScope.launch {
            appContainer.captureEngine.capturedEvents.collect { event ->
                val prefs = appContainer.preferencesRepository.currentFast()
                val hasActiveRedeem = prefs.autoRedeemShop2Game &&
                    FloatingBrowserCoordinator.hasActiveRedeemPageFor(event.caseMode)
                bubbleManager.copyInstant(
                    clipboardText = event.clipboardText,
                    showCheckImmediately = !hasActiveRedeem
                )
                if (hasActiveRedeem && event.codes.isNotEmpty()) {
                    FloatingBrowserCoordinator.distributeAndDispatchCodes(
                        context = this@CodeMonitorService,
                        codes = event.codes,
                        mode = event.caseMode,
                        customOrder = prefs.customCodeOrder,
                        distributionMode = prefs.distributionMode,
                        processingSpeed = prefs.processingSpeed,
                        codesAlreadyOrdered = true,
                        alreadyProcessedCodes = emptySet(), // already filtered cleanly by captureEngine when emitted
                        onCodesDispatched = { dispatched ->
                            appContainer.captureEngine.markCodesProcessedInNoRepeat(dispatched)
                        }
                    )
                }
            }
        }

        confirmJob?.cancel()
        confirmJob = serviceScope.launch {
            appContainer.captureEngine.confirmedEvents.collect {
                bubbleManager.showCheckmarkBriefly()
            }
        }

        teamCodeEventJob?.cancel()
        teamCodeEventJob = serviceScope.launch {
            appContainer.captureEngine.teamCodeTriggeredEvents.collect {
                teamCodeBubbleManager.showTriggeredCheckBriefly()
            }
        }
    }

    private fun syncContinuousOcrLoops(prefs: MonitorPreferences) {
        if (prefs.hasValidAccess() && prefs.continuousOcrActive) {
            if (continuousMainOcrJob?.isActive != true) {
                continuousMainOcrJob = serviceScope.launch {
                    while (isActive) {
                        if (!RegionSelectorOverlay.isShowing()) {
                            appContainer.captureEngine.requestContinuousMainOcrScan()
                        }
                        val interval = appContainer.preferencesRepository.currentFast()
                            .processingSpeed.ocrPollIntervalMs
                        delay(interval)
                    }
                }
            }
        } else {
            continuousMainOcrJob?.cancel()
            continuousMainOcrJob = null
        }

        val tc = prefs.teamCodeConfig
        if (prefs.hasValidAccess() && tc.enabled && tc.continuousOcrActive) {
            if (continuousTeamCodeOcrJob?.isActive != true) {
                continuousTeamCodeOcrJob = serviceScope.launch {
                    while (isActive) {
                        if (!RegionSelectorOverlay.isShowing()) {
                            appContainer.captureEngine.requestContinuousTeamCodeOcrScan()
                        }
                        val interval = appContainer.preferencesRepository.currentFast()
                            .processingSpeed.ocrPollIntervalMs.coerceAtMost(350L)
                        delay(interval)
                    }
                }
            }
        } else {
            continuousTeamCodeOcrJob?.cancel()
            continuousTeamCodeOcrJob = null
        }
    }

    private fun stopContinuousOcrLoops() {
        continuousMainOcrJob?.cancel()
        continuousMainOcrJob = null
        continuousTeamCodeOcrJob?.cancel()
        continuousTeamCodeOcrJob = null
    }

    private fun scheduleExpiryCheck(prefs: MonitorPreferences) {
        expiryJob?.cancel()
        if (!prefs.isUnlocked || prefs.isAdmin || prefs.isUnlimitedLicense) return
        val expiry = prefs.expiresAtMillis ?: return

        expiryJob = serviceScope.launch {
            val remaining = expiry - System.currentTimeMillis()
            if (remaining > 0L) {
                delay(remaining)
            }
            appContainer.preferencesRepository.lockSession(expired = true)
            stopContinuousOcrLoops()
            RegionSelectorOverlay.dismissAll(this@CodeMonitorService)
            bubbleManager.hide()
            teamCodeBubbleManager.hide()
            FloatingBrowserCoordinator.closeAll(this@CodeMonitorService)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun promoteToForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(prefs: MonitorPreferences): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CodeMonitorService::class.java).apply {
                action = ACTION_TOGGLE_MONITORING
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val switchCaseIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, CodeMonitorService::class.java).apply {
                action = ACTION_SWITCH_CASE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val modeLabel = when (prefs.activeCaseMode) {
            AppCaseMode.MYCODE_G7F -> "MyCodeG7f (15-16)"
            AppCaseMode.GARENA_CODE -> "garenaCode (12-Char)"
            AppCaseMode.BOTH -> "Both (S2G + Garena)"
        }

        val watchedApps = buildList {
            if (prefs.whatsAppEnabled) add("WhatsApp")
            if (prefs.instagramEnabled) add("Instagram")
            if (prefs.continuousOcrActive) add("OCR Watcher")
            if (prefs.teamCodeConfig.enabled) add("TeamCode")
        }.joinToString(" • ").ifEmpty { "None" }

        val title = if (prefs.monitoringActive || prefs.teamCodeConfig.waitingActive) {
            getString(R.string.notif_title_active)
        } else {
            getString(R.string.notif_title_paused)
        }

        val contentText = "$modeLabel • $watchedApps"
        val toggleLabel = if (prefs.monitoringActive) {
            getString(R.string.notif_action_pause)
        } else {
            getString(R.string.notif_action_resume)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_shield)
            .setContentTitle(title)
            .setContentText(contentText)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, toggleLabel, toggleIntent)
            .addAction(0, getString(R.string.notif_action_switch_case), switchCaseIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_monitor_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_monitor_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun registerScreenUnlockReceiver() {
        if (unlockReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        ContextCompat.registerReceiver(
            this,
            screenUnlockReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        unlockReceiverRegistered = true
    }

    override fun onDestroy() {
        isRunning = false
        stopContinuousOcrLoops()
        if (unlockReceiverRegistered) {
            try {
                unregisterReceiver(screenUnlockReceiver)
            } catch (_: Exception) {
            }
            unlockReceiverRegistered = false
        }
        appContainer.captureEngine.registerFloatingBrowserFocusReleaser(null)
        appContainer.captureEngine.registerTeamCodeClipboardCopier(null)
        RegionSelectorOverlay.dismissAll(this)
        bubbleManager.hide()
        teamCodeBubbleManager.hide()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val CHANNEL_ID = "mycodeg7f_monitor_channel"
        const val NOTIFICATION_ID = 7071
        const val ACTION_SYNC_STATE = "com.example.ACTION_SYNC_STATE"
        const val ACTION_TOGGLE_MONITORING = "com.example.ACTION_TOGGLE_MONITORING"
        const val ACTION_SWITCH_CASE = "com.example.ACTION_SWITCH_CASE"
        const val ACTION_PICK_MAIN_REGION = "com.example.ACTION_PICK_MAIN_REGION"
        const val ACTION_PICK_TEAMCODE_REGION = "com.example.ACTION_PICK_TEAMCODE_REGION"
        const val ACTION_PICK_TEAMCODE_COORD = "com.example.ACTION_PICK_TEAMCODE_COORD"
        const val EXTRA_COORD_SLOT = "extra_coord_slot"
        const val ACTION_STOP_SERVICE = "com.example.ACTION_STOP_SERVICE"

        @Volatile
        private var isRunning = false

        fun startOrSync(context: Context) {
            val intent = Intent(context, CodeMonitorService::class.java).apply {
                action = ACTION_SYNC_STATE
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun openMainRegionPicker(context: Context) {
            val intent = Intent(context, CodeMonitorService::class.java).apply {
                action = ACTION_PICK_MAIN_REGION
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun openTeamCodeRegionPicker(context: Context) {
            val intent = Intent(context, CodeMonitorService::class.java).apply {
                action = ACTION_PICK_TEAMCODE_REGION
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun openTeamCodeCoordPicker(context: Context, slotNumber: Int? = null) {
            val intent = Intent(context, CodeMonitorService::class.java).apply {
                action = ACTION_PICK_TEAMCODE_COORD
                if (slotNumber != null) putExtra(EXTRA_COORD_SLOT, slotNumber)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, CodeMonitorService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
            }
        }
    }
}
