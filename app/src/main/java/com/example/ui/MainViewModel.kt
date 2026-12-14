package com.example.ui

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.MyCodeApp
import com.example.data.cloud.CloudAccessKeyRecord
import com.example.data.cloud.CloudDeviceRecord
import com.example.data.cloud.CloudStreamState
import com.example.data.cloud.DeviceRegistrationStatus
import com.example.data.cloud.KeyClaimResult
import com.example.data.preferences.MonitorPreferences
import com.example.data.security.DeviceInfoHelper
import com.example.domain.AccessKeyManager
import com.example.domain.AppCaseMode
import com.example.domain.CodeDistributionMode
import com.example.domain.GeneratedKeyRecord
import com.example.domain.KeyValidationResult
import com.example.domain.ProcessingSpeed
import com.example.domain.ScreenCoord
import com.example.domain.SourceApp
import com.example.service.CodeMonitorService
import com.example.service.FloatingBrowserCoordinator
import com.example.service.FloatingBrowserTabInfo
import com.example.util.BrowserHelper
import com.example.util.ClipboardHelper
import com.example.util.InstalledBrowserInfo
import com.example.util.PermissionHelper
import com.example.util.PermissionStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MainUiState(
    val preferences: MonitorPreferences = MonitorPreferences(),
    val permissionStatus: PermissionStatus = PermissionStatus(),
    val whatsAppInstalled: Boolean = false,
    val instagramInstalled: Boolean = false,
    val showSetupWizard: Boolean = false,
    val openBrowserTabs: List<FloatingBrowserTabInfo> = emptyList(),
    val installedBrowsers: List<InstalledBrowserInfo> = emptyList(),
    val keyInputError: String? = null,
    val isSubmittingKey: Boolean = false,
    val latestGeneratedKey: GeneratedKeyRecord? = null,
    val shouldSilentExit: Boolean = false,
    val nowMillis: Long = System.currentTimeMillis(),
    val noRepeatProcessedCount: Int = 0,
    val isCloudConfigured: Boolean = false
) {
    val hasValidAccess: Boolean
        get() = preferences.hasValidAccess(nowMillis) && !shouldSilentExit

    val remainingMillis: Long?
        get() = preferences.remainingMillis(nowMillis)
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Application = application
    private val container = (application as MyCodeApp).container
    private val preferencesRepo = container.preferencesRepository
    private val cloudLicenseRepository = container.cloudLicenseRepository
    private val remoteLicenseWatcher = container.remoteLicenseWatcher

    val deviceId: String = DeviceInfoHelper.getStableDeviceId(application)
    val deviceName: String = DeviceInfoHelper.getDeviceDisplayName()

    private val permissionStatusFlow = MutableStateFlow(PermissionHelper.getStatus(application))
    private val showWizardFlow = MutableStateFlow(false)
    private val installedAppsFlow = MutableStateFlow(checkInstalledApps(application))
    private val installedBrowsersFlow = MutableStateFlow(BrowserHelper.getInstalledBrowsers(application))
    private val keyInputErrorFlow = MutableStateFlow<String?>(null)
    private val isSubmittingKeyFlow = MutableStateFlow(false)
    private val latestGeneratedKeyFlow = MutableStateFlow<GeneratedKeyRecord?>(null)
    private val shouldSilentExitFlow = MutableStateFlow(false)
    private val nowMillisFlow = MutableStateFlow(System.currentTimeMillis())
    private val adminRefreshTick = MutableStateFlow(0)

    private var expiryTickerJob: Job? = null

    @Volatile
    private var wipeInProgress = false

    val uiState: StateFlow<MainUiState> = combine(
        preferencesRepo.preferencesFlow,
        permissionStatusFlow,
        installedAppsFlow,
        showWizardFlow,
        FloatingBrowserCoordinator.allTabs,
        installedBrowsersFlow,
        keyInputErrorFlow,
        isSubmittingKeyFlow,
        latestGeneratedKeyFlow,
        shouldSilentExitFlow,
        nowMillisFlow,
        container.captureEngine.noRepeatProcessedCount
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        MainUiState(
            preferences = values[0] as MonitorPreferences,
            permissionStatus = values[1] as PermissionStatus,
            whatsAppInstalled = (values[2] as Pair<Boolean, Boolean>).first,
            instagramInstalled = (values[2] as Pair<Boolean, Boolean>).second,
            showSetupWizard = values[3] as Boolean,
            openBrowserTabs = values[4] as List<FloatingBrowserTabInfo>,
            installedBrowsers = values[5] as List<InstalledBrowserInfo>,
            keyInputError = values[6] as String?,
            isSubmittingKey = values[7] as Boolean,
            latestGeneratedKey = values[8] as GeneratedKeyRecord?,
            shouldSilentExit = values[9] as Boolean,
            nowMillis = values[10] as Long,
            noRepeatProcessedCount = values[11] as Int,
            isCloudConfigured = cloudLicenseRepository.isConfigured
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = MainUiState(
            preferences = preferencesRepo.currentFast(),
            permissionStatus = PermissionHelper.getStatus(application),
            installedBrowsers = installedBrowsersFlow.value,
            isCloudConfigured = cloudLicenseRepository.isConfigured
        )
    )

    val adminDevicesState: StateFlow<CloudStreamState<List<CloudDeviceRecord>>> =
        combine(
            preferencesRepo.preferencesFlow
                .map { it.isUnlocked && it.isAdmin }
                .distinctUntilChanged(),
            adminRefreshTick
        ) { isAdmin, _ -> isAdmin }
            .flatMapLatest { isAdmin ->
                if (!isAdmin) {
                    flowOf(CloudStreamState.Success(emptyList()))
                } else {
                    cloudLicenseRepository.observeAllDevicesForAdmin()
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = CloudStreamState.Loading
            )

    val adminKeysState: StateFlow<CloudStreamState<List<CloudAccessKeyRecord>>> =
        combine(
            preferencesRepo.preferencesFlow
                .map { it.isUnlocked && it.isAdmin }
                .distinctUntilChanged(),
            adminRefreshTick
        ) { isAdmin, _ -> isAdmin }
            .flatMapLatest { isAdmin ->
                if (!isAdmin) {
                    flowOf(CloudStreamState.Success(emptyList()))
                } else {
                    cloudLicenseRepository.observeAllKeysForAdmin()
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = CloudStreamState.Loading
            )

    init {
        FloatingBrowserCoordinator.ensureInitialized(application) {
            container.captureEngine.notifyConfirmed()
        }

        viewModelScope.launch {
            val prefs = preferencesRepo.current()
            val now = System.currentTimeMillis()
            nowMillisFlow.value = now

            val regStatus = cloudLicenseRepository.registerOrHeartbeatDevice(
                deviceId = deviceId,
                deviceName = deviceName,
                activeKeyId = if (prefs.isUnlocked) prefs.activeKeyId else ""
            )
            if (regStatus == DeviceRegistrationStatus.Blocked) {
                preferencesRepo.lockSession(expired = false, revoked = false, blocked = true)
                CodeMonitorService.stop(appContext)
                FloatingBrowserCoordinator.closeAll(appContext)
                return@launch
            }

            remoteLicenseWatcher.checkImmediately()

            val postCheckPrefs = preferencesRepo.current()
            if (postCheckPrefs.isUnlocked && !postCheckPrefs.hasValidAccess(now)) {
                handleSessionExpired()
            } else {
                val perms = PermissionHelper.getStatus(appContext)
                if (postCheckPrefs.hasValidAccess(now) && !postCheckPrefs.setupGuideSeen && !perms.allCoreGranted) {
                    showWizardFlow.value = true
                }
                syncServiceWithPreferences(postCheckPrefs)
            }
        }

        viewModelScope.launch {
            preferencesRepo.preferencesFlow.collect { prefs ->
                updateExpiryTicker(prefs)
            }
        }
    }

    private fun updateExpiryTicker(prefs: MonitorPreferences) {
        expiryTickerJob?.cancel()
        if (!prefs.isUnlocked || prefs.isAdmin || prefs.isUnlimitedLicense || prefs.expiresAtMillis == null) {
            return
        }
        expiryTickerJob = viewModelScope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                nowMillisFlow.value = now
                if (!prefs.hasValidAccess(now)) {
                    handleSessionExpired()
                    break
                }
                delay(1000L)
            }
        }
    }

    private suspend fun handleSessionExpired() {
        preferencesRepo.lockSession(expired = true, revoked = false, blocked = false)
        cloudLicenseRepository.updateDeviceActiveKey(deviceId, "")
        CodeMonitorService.stop(appContext)
        FloatingBrowserCoordinator.closeAll(appContext)
    }

    fun submitAccessKey(rawKey: String) {
        if (isSubmittingKeyFlow.value) return
        viewModelScope.launch {
            val trimmed = rawKey.trim()
            if (trimmed.isEmpty()) {
                keyInputErrorFlow.value = "Please enter an access key."
                return@launch
            }

            isSubmittingKeyFlow.value = true
            try {
                if (cloudLicenseRepository.isDeviceBlocked(deviceId)) {
                    preferencesRepo.lockSession(blocked = true)
                    keyInputErrorFlow.value = "This device has been blocked by the admin."
                    return@launch
                }

                val current = preferencesRepo.current()
                when (val result = AccessKeyManager.validateKey(trimmed, current.usedKeyIds, current.revokedKeyIds)) {
                    KeyValidationResult.AdminSuccess -> {
                        keyInputErrorFlow.value = null
                        preferencesRepo.redeemAdminKey()
                        cloudLicenseRepository.registerOrHeartbeatDevice(
                            deviceId = deviceId,
                            deviceName = deviceName,
                            activeKeyId = "ADMIN"
                        )
                        val updated = preferencesRepo.current()
                        nowMillisFlow.value = System.currentTimeMillis()
                        if (!updated.setupGuideSeen && !permissionStatusFlow.value.allCoreGranted) {
                            showWizardFlow.value = true
                        }
                        syncServiceWithPreferences(updated)
                    }

                    is KeyValidationResult.UserSuccess -> {
                        val now = System.currentTimeMillis()
                        when (val claim = cloudLicenseRepository.claimUserKey(result.parsed, deviceId, now)) {
                            is KeyClaimResult.Success -> {
                                keyInputErrorFlow.value = null
                                nowMillisFlow.value = now
                                preferencesRepo.redeemUserKey(
                                    parsed = result.parsed,
                                    nowMillis = now,
                                    explicitExpiresAtMillis = if (claim.expiresAtMillis > 0L) claim.expiresAtMillis else null
                                )
                                val updated = preferencesRepo.current()
                                if (!updated.setupGuideSeen && !permissionStatusFlow.value.allCoreGranted) {
                                    showWizardFlow.value = true
                                }
                                syncServiceWithPreferences(updated)
                            }

                            KeyClaimResult.NotConfigured -> {
                                // Graceful local single-use fallback until Supabase Secrets are set
                                keyInputErrorFlow.value = null
                                nowMillisFlow.value = now
                                preferencesRepo.redeemUserKey(
                                    parsed = result.parsed,
                                    nowMillis = now
                                )
                                val updated = preferencesRepo.current()
                                if (!updated.setupGuideSeen && !permissionStatusFlow.value.allCoreGranted) {
                                    showWizardFlow.value = true
                                }
                                syncServiceWithPreferences(updated)
                            }

                            KeyClaimResult.Revoked -> {
                                preferencesRepo.markKeyRevokedLocally(result.parsed.keyId)
                                keyInputErrorFlow.value = "This key has been destroyed by the admin."
                            }

                            KeyClaimResult.AlreadyUsed -> {
                                keyInputErrorFlow.value =
                                    "This single-use key has already been used. Ask the admin for a new key."
                            }

                            KeyClaimResult.NotFoundOrDeleted -> {
                                keyInputErrorFlow.value =
                                    "Key not recognized or was deleted by the admin."
                            }

                            KeyClaimResult.DeviceBlocked -> {
                                preferencesRepo.lockSession(blocked = true)
                                keyInputErrorFlow.value = "This device has been blocked by the admin."
                            }

                            is KeyClaimResult.Error -> {
                                keyInputErrorFlow.value = claim.message
                            }
                        }
                    }

                    KeyValidationResult.Revoked -> {
                        keyInputErrorFlow.value = "This key has been destroyed."
                    }

                    KeyValidationResult.AlreadyUsed -> {
                        keyInputErrorFlow.value =
                            "This user key has already been used once. Ask the admin for a new key."
                    }

                    KeyValidationResult.InvalidFormat -> {
                        keyInputErrorFlow.value = "Invalid key. Check the key and try again."
                    }
                }
            } finally {
                isSubmittingKeyFlow.value = false
            }
        }
    }

    fun clearKeyInputError() {
        if (keyInputErrorFlow.value != null) {
            keyInputErrorFlow.value = null
        }
    }

    fun lockApp() {
        viewModelScope.launch {
            keyInputErrorFlow.value = null
            preferencesRepo.lockSession(expired = false, revoked = false, blocked = false)
            cloudLicenseRepository.updateDeviceActiveKey(deviceId, "")
            CodeMonitorService.stop(appContext)
            FloatingBrowserCoordinator.closeAll(appContext)
        }
    }

    fun wipeVaultAndExit() {
        if (wipeInProgress) return
        wipeInProgress = true
        viewModelScope.launch {
            cloudLicenseRepository.updateDeviceActiveKey(deviceId, "")
            CodeMonitorService.stop(appContext)
            FloatingBrowserCoordinator.closeAllAndWipe(appContext)
            preferencesRepo.wipeAllInternalAppData()
            shouldSilentExitFlow.value = true
        }
    }

    fun refreshAdminCloudData() {
        adminRefreshTick.value = adminRefreshTick.value + 1
    }

    // Admin key actions stored inside the single encrypted vault & synced to Supabase REST
    fun generateUserKey(durationSeconds: Long, label: String) {
        viewModelScope.launch {
            val record = AccessKeyManager.generateUserKey(
                durationSeconds = durationSeconds,
                label = label
            )
            latestGeneratedKeyFlow.value = record
            preferencesRepo.saveGeneratedKeyRecord(record)
            ClipboardHelper.copyToClipboard(appContext, record.key)
            if (cloudLicenseRepository.isConfigured) {
                val cloudResult = cloudLicenseRepository.createAccessKeyInCloud(record)
                if (cloudResult.isFailure) {
                    Toast.makeText(
                        appContext,
                        cloudResult.exceptionOrNull()?.localizedMessage ?: "Cloud key sync failed",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    refreshAdminCloudData()
                }
            }
        }
    }

    fun copyKeyToClipboard(key: String) {
        ClipboardHelper.copyToClipboard(appContext, key)
    }

    fun destroyKeyInVault(keyId: String) {
        viewModelScope.launch {
            val localFallback = preferencesRepo.current().generatedKeys.firstOrNull { it.keyId == keyId }
            preferencesRepo.markKeyRevokedLocally(keyId)
            if (!cloudLicenseRepository.isConfigured) {
                Toast.makeText(
                    appContext,
                    "Key destroyed locally (add Supabase Secrets for remote kick-out)",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }
            val cloudRes = cloudLicenseRepository.destroyAccessKeyInCloud(keyId, localFallback)
            val msg = if (cloudRes.isSuccess) {
                refreshAdminCloudData()
                "Key destroyed — user kicked out"
            } else {
                cloudRes.exceptionOrNull()?.localizedMessage ?: "Failed to destroy key in cloud"
            }
            Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun deleteGeneratedKey(keyId: String) {
        viewModelScope.launch {
            if (latestGeneratedKeyFlow.value?.keyId == keyId) {
                latestGeneratedKeyFlow.value = null
            }
            val cloudRes = cloudLicenseRepository.deleteAccessKeyInCloud(keyId)
            preferencesRepo.deleteGeneratedKeyRecord(keyId)
            if (cloudRes.isFailure) {
                Toast.makeText(
                    appContext,
                    cloudRes.exceptionOrNull()?.localizedMessage ?: "Failed to remove key from cloud",
                    Toast.LENGTH_SHORT
                ).show()
            } else if (cloudLicenseRepository.isConfigured) {
                refreshAdminCloudData()
            }
        }
    }

    fun toggleBlockDevice(device: CloudDeviceRecord) {
        viewModelScope.launch {
            val nextBlocked = !device.blocked
            val res = cloudLicenseRepository.setDeviceBlocked(device, nextBlocked)
            val msg = if (res.isSuccess) {
                refreshAdminCloudData()
                if (nextBlocked) "${device.deviceName} blocked & kicked out" else "${device.deviceName} unblocked"
            } else {
                res.exceptionOrNull()?.localizedMessage ?: "Failed to update device block status"
            }
            Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun destroyActiveKeyOnDevice(device: CloudDeviceRecord) {
        val keyId = device.activeKeyId
        if (keyId.isBlank() || keyId == "ADMIN") return
        destroyKeyInVault(keyId)
    }

    fun deleteDeviceRecord(device: CloudDeviceRecord) {
        viewModelScope.launch {
            val res = cloudLicenseRepository.deleteDeviceRecord(device.deviceId)
            if (res.isSuccess) {
                refreshAdminCloudData()
            } else {
                Toast.makeText(
                    appContext,
                    res.exceptionOrNull()?.localizedMessage ?: "Failed to remove device",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    fun refreshPermissions() {
        val status = PermissionHelper.getStatus(appContext)
        permissionStatusFlow.value = status
        installedAppsFlow.value = checkInstalledApps(appContext)
        installedBrowsersFlow.value = BrowserHelper.getInstalledBrowsers(appContext)

        viewModelScope.launch {
            remoteLicenseWatcher.checkImmediately()
            val prefs = preferencesRepo.current()
            val now = System.currentTimeMillis()
            nowMillisFlow.value = now
            if (prefs.isUnlocked && !prefs.hasValidAccess(now)) {
                handleSessionExpired()
            } else {
                syncServiceWithPreferences(prefs)
            }
        }
    }

    fun selectCaseMode(mode: AppCaseMode) {
        viewModelScope.launch {
            val current = preferencesRepo.current()
            if (current.activeCaseMode != mode) {
                preferencesRepo.setActiveCaseMode(mode)
                container.captureEngine.activateWaitingSession(mode)
            }
        }
    }

    fun toggleWhatsApp() {
        viewModelScope.launch {
            val current = preferencesRepo.current()
            val next = !current.whatsAppEnabled
            if (next) {
                container.captureEngine.activateWaitingSession(current.activeCaseMode)
            }
            preferencesRepo.setWhatsAppEnabled(next)
            val updated = preferencesRepo.current()
            syncServiceWithPreferences(updated)
            if (next && !permissionStatusFlow.value.allCoreGranted) {
                showWizardFlow.value = true
            }
        }
    }

    fun toggleInstagram() {
        viewModelScope.launch {
            val current = preferencesRepo.current()
            val next = !current.instagramEnabled
            if (next) {
                container.captureEngine.activateWaitingSession(current.activeCaseMode)
            }
            preferencesRepo.setInstagramEnabled(next)
            val updated = preferencesRepo.current()
            syncServiceWithPreferences(updated)
            if (next && !permissionStatusFlow.value.allCoreGranted) {
                showWizardFlow.value = true
            }
        }
    }

    fun toggleMonitoringActive() {
        viewModelScope.launch {
            val current = preferencesRepo.current()
            val nextActive = !current.monitoringActive
            if (nextActive) {
                container.captureEngine.activateWaitingSession(current.activeCaseMode)
            }
            preferencesRepo.setMonitoringActive(nextActive)
        }
    }

    fun toggleContinuousOcr() {
        viewModelScope.launch {
            val current = preferencesRepo.current()
            val next = !current.continuousOcrActive
            if (next) {
                container.captureEngine.activateContinuousOcrSession()
            }
            preferencesRepo.setContinuousOcrActive(next)
            val updated = preferencesRepo.current()
            syncServiceWithPreferences(updated)
            if (next && !permissionStatusFlow.value.allCoreGranted) {
                showWizardFlow.value = true
            }
        }
    }

    fun openMainRegionPicker() {
        if (!PermissionHelper.hasOverlayPermission(appContext)) {
            showWizardFlow.value = true
            return
        }
        CodeMonitorService.openMainRegionPicker(appContext)
    }

    fun clearMainRegion() {
        viewModelScope.launch {
            preferencesRepo.setMainWatchRegion(null)
        }
    }

    fun setCustomCodeOrder(order: List<Int>) {
        viewModelScope.launch {
            preferencesRepo.setCustomCodeOrder(order)
        }
    }

    fun setProcessingSpeed(speed: ProcessingSpeed) {
        viewModelScope.launch {
            preferencesRepo.setProcessingSpeed(speed)
        }
    }

    fun setDistributionMode(mode: CodeDistributionMode) {
        viewModelScope.launch {
            preferencesRepo.setDistributionMode(mode)
        }
    }

    fun clearNoRepeatHistory() {
        container.captureEngine.clearNoRepeatHistory()
    }

    // TeamCode actions
    fun toggleTeamCodeEnabled() {
        viewModelScope.launch {
            val current = preferencesRepo.current().teamCodeConfig
            val next = !current.enabled
            preferencesRepo.setTeamCodeEnabled(next)
            val updated = preferencesRepo.current()
            syncServiceWithPreferences(updated)
            if (next && !permissionStatusFlow.value.allCoreGranted) {
                showWizardFlow.value = true
            }
        }
    }

    fun toggleTeamCodeWaiting() {
        viewModelScope.launch {
            val cfg = preferencesRepo.current().teamCodeConfig
            val next = !cfg.waitingActive
            if (next) {
                container.captureEngine.activateTeamCodeWaitingSession()
            }
            preferencesRepo.setTeamCodeWaitingActive(next)
        }
    }

    fun toggleTeamCodeOcrWatcher() {
        viewModelScope.launch {
            val cfg = preferencesRepo.current().teamCodeConfig
            val next = !cfg.continuousOcrActive
            if (next) {
                container.captureEngine.activateTeamCodeWaitingSession(captureOcrBaseline = true)
            }
            preferencesRepo.setTeamCodeContinuousOcrActive(next)
        }
    }

    fun openTeamCodeCoordPicker(slotNumber: Int) {
        if (!PermissionHelper.hasOverlayPermission(appContext)) {
            showWizardFlow.value = true
            return
        }
        CodeMonitorService.openTeamCodeCoordPicker(appContext, slotNumber)
    }

    fun updateTeamCodeCoord(slotNumber: Int, coord: ScreenCoord?) {
        viewModelScope.launch {
            preferencesRepo.updateTeamCodeCoord(slotNumber, coord)
        }
    }

    fun setTeamCodeCopyToClickDelay(delayMs: Long) {
        viewModelScope.launch {
            preferencesRepo.setTeamCodeCopyToClickDelay(delayMs)
        }
    }

    fun setTeamCodeTapDelay(delayMs: Long) {
        viewModelScope.launch {
            preferencesRepo.setTeamCodeTapDelay(delayMs)
        }
    }

    fun testTeamCodeTapSequence() {
        val ok = container.captureEngine.testTeamCodeGesture()
        if (!ok) {
            Toast.makeText(
                appContext,
                "Enable Accessibility permission & set Click #1 first",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun openTeamCodeRegionPicker() {
        if (!PermissionHelper.hasOverlayPermission(appContext)) {
            showWizardFlow.value = true
            return
        }
        CodeMonitorService.openTeamCodeRegionPicker(appContext)
    }

    fun clearTeamCodeRegion() {
        viewModelScope.launch {
            preferencesRepo.setTeamCodeWatchRegion(null)
        }
    }

    // Multi-profile Floating Browsers
    fun openFloatingBrowser(
        url: String = BrowserHelper.DEFAULT_REDEEM_URL,
        slotIndex: Int = 0,
        profilePackage: String? = null,
        profileLabel: String = "Main Profile"
    ) {
        if (!PermissionHelper.hasOverlayPermission(appContext)) {
            showWizardFlow.value = true
            return
        }
        FloatingBrowserCoordinator.openFloatingBrowser(
            context = appContext,
            url = url,
            slotIndex = slotIndex,
            profilePackage = profilePackage,
            profileLabel = profileLabel
        )
    }

    fun addBrowserProfile(name: String, defaultUrl: String) {
        viewModelScope.launch {
            preferencesRepo.addBrowserProfile(name, defaultUrl)
        }
    }

    fun deleteBrowserProfile(profileId: String) {
        viewModelScope.launch {
            preferencesRepo.deleteBrowserProfile(profileId)
        }
    }

    fun launchPhoneBrowser(packageName: String, url: String) {
        BrowserHelper.launchExternalBrowser(appContext, packageName, url)
    }

    fun restoreBrowserTab(slotIndex: Int, tabId: Int) {
        FloatingBrowserCoordinator.restoreTab(appContext, slotIndex, tabId)
    }

    fun minimizeBrowserTab(slotIndex: Int, tabId: Int) {
        FloatingBrowserCoordinator.minimizeTab(appContext, slotIndex, tabId)
    }

    fun closeBrowserTab(slotIndex: Int, tabId: Int) {
        FloatingBrowserCoordinator.closeTab(appContext, slotIndex, tabId)
    }

    fun closeAllBrowserTabs() {
        FloatingBrowserCoordinator.closeAll(appContext)
    }

    fun setVibrateOnCopy(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setVibrateOnCopy(enabled) }
    }

    fun setSoundOnCopy(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setSoundOnCopy(enabled) }
    }

    fun setAutoStartOnBoot(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setAutoStartOnBoot(enabled) }
    }

    fun setAutoRedeemShop2Game(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setAutoRedeemShop2Game(enabled) }
    }

    fun openSetupWizard() {
        showWizardFlow.value = true
    }

    fun dismissSetupWizard() {
        showWizardFlow.value = false
        viewModelScope.launch {
            preferencesRepo.markSetupGuideSeen()
        }
    }

    private fun syncServiceWithPreferences(prefs: MonitorPreferences) {
        if (prefs.hasValidAccess(nowMillisFlow.value) &&
            (prefs.hasAnyBackgroundServiceNeeded || prefs.continuousOcrActive)
        ) {
            CodeMonitorService.startOrSync(appContext)
        } else {
            CodeMonitorService.stop(appContext)
        }
    }

    private fun checkInstalledApps(context: Application): Pair<Boolean, Boolean> {
        val hasWa = SourceApp.WHATSAPP.packages.any { PermissionHelper.isPackageInstalled(context, it) }
        val hasIg = SourceApp.INSTAGRAM.packages.any { PermissionHelper.isPackageInstalled(context, it) }
        return hasWa to hasIg
    }
}
