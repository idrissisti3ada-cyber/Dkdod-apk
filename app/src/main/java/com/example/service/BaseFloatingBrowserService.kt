package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.webkit.WebView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.domain.AppCaseMode
import com.example.domain.ProcessingSpeed
import com.example.util.BrowserHelper
import org.json.JSONArray

abstract class BaseFloatingBrowserService(
    protected val slotIndex: Int
) : Service() {

    private lateinit var browserManager: FloatingBrowserManager

    override fun onCreate() {
        super.onCreate()
        if (slotIndex > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                WebView.setDataDirectorySuffix("web_p$slotIndex")
            }
        }
        createNotificationChannel()

        browserManager = FloatingBrowserManager(
            context = this,
            slotIndex = slotIndex,
            onTabsChanged = { tabs ->
                reportTabs(tabs)
                if (tabs.isNotEmpty()) {
                    promoteToForeground(buildNotification(tabs.size))
                }
            },
            onAllTabsClosed = {
                reportTabs(emptyList())
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            },
            onPageConfirmed = {
                if (slotIndex == 0) {
                    (applicationContext as? com.example.MyCodeApp)?.container?.captureEngine?.notifyConfirmed()
                } else {
                    sendBroadcast(
                        Intent(FloatingBrowserCoordinator.ACTION_SLOT_CONFIRMED).apply {
                            setPackage(packageName)
                        }
                    )
                }
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteToForeground(buildNotification(browserManager.currentTabs().size))

        when (intent?.action) {
            ACTION_OPEN_BROWSER -> {
                val url = intent.getStringExtra(EXTRA_URL) ?: BrowserHelper.DEFAULT_REDEEM_URL
                val profilePkg = intent.getStringExtra(EXTRA_PROFILE_PACKAGE)
                val profileLabel = intent.getStringExtra(EXTRA_PROFILE_LABEL) ?: "Profile ${slotIndex + 1}"
                val opened = browserManager.openNewPage(
                    initialUrl = url,
                    browserProfilePackage = profilePkg,
                    browserProfileLabel = profileLabel
                )
                if (opened == null && browserManager.currentTabs().isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }

            ACTION_REDEEM_ALLOCATIONS -> {
                val json = intent.getStringExtra(EXTRA_ALLOCATIONS_JSON) ?: "[]"
                runCatching {
                    val arr = JSONArray(json)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val tabId = obj.optInt("tabId", -1)
                        val code = obj.optString("code", "")
                        val mode = AppCaseMode.fromId(obj.optString("mode"))
                        val speed = ProcessingSpeed.fromId(obj.optString("speed"))
                        if (tabId != -1 && code.isNotBlank()) {
                            browserManager.redeemPageDirect(tabId, code, mode, speed)
                        }
                    }
                }
            }

            ACTION_RESTORE_TAB -> {
                val tabId = intent.getIntExtra(EXTRA_TAB_ID, -1)
                if (tabId != -1) browserManager.restoreOrFocusPage(tabId)
            }

            ACTION_MINIMIZE_TAB -> {
                val tabId = intent.getIntExtra(EXTRA_TAB_ID, -1)
                if (tabId != -1) browserManager.minimizePage(tabId)
            }

            ACTION_CLOSE_TAB -> {
                val tabId = intent.getIntExtra(EXTRA_TAB_ID, -1)
                if (tabId != -1) browserManager.closePage(tabId)
            }

            ACTION_RELEASE_FOCUS -> {
                browserManager.releaseAllKeyboardFocus()
            }

            ACTION_CLOSE_ALL -> {
                browserManager.closeAllPages()
            }

            ACTION_CLOSE_AND_WIPE -> {
                browserManager.wipeWebViewDataAndCloseAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun reportTabs(tabs: List<FloatingBrowserTabInfo>) {
        if (slotIndex == 0) {
            FloatingBrowserCoordinator.updateSlotTabsDirect(slotIndex, tabs)
        } else {
            val payload = FloatingBrowserCoordinator.encodeTabsJson(tabs)
            sendBroadcast(
                Intent(FloatingBrowserCoordinator.ACTION_SLOT_TABS_REPORT).apply {
                    setPackage(packageName)
                    putExtra(FloatingBrowserCoordinator.EXTRA_SLOT_INDEX, slotIndex)
                    putExtra(FloatingBrowserCoordinator.EXTRA_TABS_JSON, payload)
                }
            )
        }
    }

    private fun promoteToForeground(notification: Notification) {
        val notifId = NOTIFICATION_BASE_ID + slotIndex
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                notifId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(notifId, notification)
        }
    }

    private fun buildNotification(tabCount: Int): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            10 + slotIndex,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val closeAllIntent = PendingIntent.getService(
            this,
            30 + slotIndex,
            Intent(this, this::class.java).apply {
                action = ACTION_CLOSE_ALL
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val profileTag = if (slotIndex == 0) "Main Profile" else "Profile ${slotIndex + 1}"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_shield)
            .setContentTitle("MyCode Hub • $profileTag")
            .setContentText("$tabCount browser window(s) active • Isolated session")
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Close", closeAllIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_browser_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.channel_browser_desc)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        browserManager.closeAllPages()
        reportTabs(emptyList())
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "mycodeg7f_browser_channel"
        private const val NOTIFICATION_BASE_ID = 7080

        const val ACTION_OPEN_BROWSER = "com.example.ACTION_OPEN_BROWSER"
        const val ACTION_REDEEM_ALLOCATIONS = "com.example.ACTION_REDEEM_ALLOCATIONS"
        const val ACTION_RESTORE_TAB = "com.example.ACTION_RESTORE_TAB"
        const val ACTION_MINIMIZE_TAB = "com.example.ACTION_MINIMIZE_TAB"
        const val ACTION_CLOSE_TAB = "com.example.ACTION_CLOSE_TAB"
        const val ACTION_RELEASE_FOCUS = "com.example.ACTION_RELEASE_FOCUS"
        const val ACTION_CLOSE_ALL = "com.example.ACTION_CLOSE_ALL"
        const val ACTION_CLOSE_AND_WIPE = "com.example.ACTION_CLOSE_AND_WIPE"

        const val EXTRA_URL = "extra_url"
        const val EXTRA_PROFILE_PACKAGE = "extra_profile_package"
        const val EXTRA_PROFILE_LABEL = "extra_profile_label"
        const val EXTRA_TAB_ID = "extra_tab_id"
        const val EXTRA_ALLOCATIONS_JSON = "extra_allocations_json"
    }
}
