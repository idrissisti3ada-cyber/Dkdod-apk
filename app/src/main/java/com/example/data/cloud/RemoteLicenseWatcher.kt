package com.example.data.cloud

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.example.data.preferences.PreferencesRepository
import com.example.data.security.DeviceInfoHelper
import com.example.service.CodeMonitorService
import com.example.service.FloatingBrowserCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class RemoteLicenseWatcher(
    private val appContext: Context,
    private val preferencesRepository: PreferencesRepository,
    private val cloudLicenseRepository: CloudLicenseRepository
) {
    private val watcherScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val deviceId: String by lazy { DeviceInfoHelper.getStableDeviceId(appContext) }
    private val deviceName: String by lazy { DeviceInfoHelper.getDeviceDisplayName() }

    private var watchJob: Job? = null
    private var pollJob: Job? = null

    @Volatile
    private var started = false

    fun start() {
        if (started || !cloudLicenseRepository.isConfigured) return
        started = true

        watchJob = watcherScope.launch {
            preferencesRepository.preferencesFlow
                .map { Triple(it.isUnlocked, it.isAdmin, it.activeKeyId) }
                .distinctUntilChanged()
                .collectLatest { (isUnlocked, isAdmin, activeKeyId) ->
                    val reportedKeyId = if (isUnlocked) activeKeyId else ""
                    val regStatus = cloudLicenseRepository.registerOrHeartbeatDevice(
                        deviceId = deviceId,
                        deviceName = deviceName,
                        activeKeyId = reportedKeyId
                    )
                    if (regStatus == DeviceRegistrationStatus.Blocked) {
                        enforceRemoteLockout(blocked = true, revokedKeyId = null)
                        return@collectLatest
                    } else if (regStatus == DeviceRegistrationStatus.Registered &&
                        preferencesRepository.currentFast().lockReasonBlocked
                    ) {
                        preferencesRepository.clearBlockedLockNotice()
                    }

                    pollJob?.cancel()
                    pollJob = launch {
                        var ticksSinceHeartbeat = 0
                        while (isActive) {
                            delay(2500L)
                            val prefsNow = preferencesRepository.currentFast()
                            val currentKey = if (prefsNow.isUnlocked) prefsNow.activeKeyId else ""
                            val status = cloudLicenseRepository.checkRemoteAccessStatus(
                                deviceId = deviceId,
                                activeKeyId = currentKey,
                                isAdmin = prefsNow.isAdmin
                            )
                            when (status) {
                                ActiveKeyCloudStatus.DeviceBlocked -> {
                                    enforceRemoteLockout(blocked = true, revokedKeyId = null)
                                    break
                                }
                                ActiveKeyCloudStatus.Revoked,
                                ActiveKeyCloudStatus.Deleted,
                                ActiveKeyCloudStatus.Reclaimed -> {
                                    Log.i("RemoteLicenseWatcher", "Key $currentKey status=$status -> locking user out")
                                    enforceRemoteLockout(blocked = false, revokedKeyId = currentKey)
                                    break
                                }
                                ActiveKeyCloudStatus.Active -> {
                                    if (prefsNow.lockReasonBlocked) {
                                        preferencesRepository.clearBlockedLockNotice()
                                    }
                                    ticksSinceHeartbeat++
                                    if (ticksSinceHeartbeat >= 12) { // ~30s heartbeat
                                        ticksSinceHeartbeat = 0
                                        cloudLicenseRepository.sendHeartbeatTimestampOnly(deviceId)
                                    }
                                }
                            }
                        }
                    }
                }
        }
    }

    suspend fun checkImmediately() {
        if (!cloudLicenseRepository.isConfigured) return
        val prefsNow = preferencesRepository.currentFast()
        val currentKey = if (prefsNow.isUnlocked) prefsNow.activeKeyId else ""
        val status = cloudLicenseRepository.checkRemoteAccessStatus(
            deviceId = deviceId,
            activeKeyId = currentKey,
            isAdmin = prefsNow.isAdmin
        )
        when (status) {
            ActiveKeyCloudStatus.DeviceBlocked -> enforceRemoteLockout(blocked = true, revokedKeyId = null)
            ActiveKeyCloudStatus.Revoked,
            ActiveKeyCloudStatus.Deleted,
            ActiveKeyCloudStatus.Reclaimed -> enforceRemoteLockout(blocked = false, revokedKeyId = currentKey)
            ActiveKeyCloudStatus.Active -> {
                if (prefsNow.lockReasonBlocked) {
                    preferencesRepository.clearBlockedLockNotice()
                }
            }
        }
    }

    private suspend fun enforceRemoteLockout(
        blocked: Boolean,
        revokedKeyId: String?
    ) {
        val current = preferencesRepository.currentFast()
        val wasUnlocked = current.isUnlocked
        if (blocked) {
            preferencesRepository.lockSession(expired = false, revoked = false, blocked = true)
        } else if (!revokedKeyId.isNullOrBlank()) {
            preferencesRepository.markKeyRevokedLocally(revokedKeyId)
            cloudLicenseRepository.updateDeviceActiveKey(deviceId, "")
        } else {
            preferencesRepository.lockSession(expired = false, revoked = true, blocked = false)
        }

        mainHandler.post {
            runCatching { CodeMonitorService.stop(appContext) }
            runCatching { FloatingBrowserCoordinator.closeAll(appContext) }
            if (wasUnlocked) {
                val msg = if (blocked) {
                    "This device has been blocked by the admin."
                } else {
                    "Your access key was destroyed by the admin. Enter a new key."
                }
                Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show()
            }
        }
    }
}
