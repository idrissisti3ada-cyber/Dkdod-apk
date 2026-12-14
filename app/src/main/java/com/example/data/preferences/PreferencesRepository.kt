package com.example.data.preferences

import android.content.Context
import com.example.data.security.SecureVault
import com.example.domain.AppCaseMode
import com.example.domain.BrowserProfile
import com.example.domain.CodeDistributionMode
import com.example.domain.GeneratedKeyRecord
import com.example.domain.NormalizedRegion
import com.example.domain.ParsedUserKey
import com.example.domain.ProcessingSpeed
import com.example.domain.RegionWatcherKind
import com.example.domain.ScreenCoord
import com.example.domain.SourceApp
import com.example.domain.TeamCodeConfig
import com.example.util.BrowserHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class MonitorPreferences(
    val activeCaseMode: AppCaseMode = AppCaseMode.MYCODE_G7F,
    val whatsAppEnabled: Boolean = false,
    val instagramEnabled: Boolean = false,
    val monitoringActive: Boolean = true,
    val continuousOcrActive: Boolean = false,
    val mainWatchRegion: NormalizedRegion? = null,
    val customCodeOrder: List<Int> = emptyList(), // e.g. [2, 1, 3]; empty = natural order
    val processingSpeed: ProcessingSpeed = ProcessingSpeed.FAST,
    val distributionMode: CodeDistributionMode = CodeDistributionMode.ONE_PER_PAGE,
    val vibrateOnCopy: Boolean = true,
    val soundOnCopy: Boolean = false,
    val autoStartOnBoot: Boolean = true,
    val setupGuideSeen: Boolean = false,
    val autoRedeemShop2Game: Boolean = true,
    val browserProfiles: List<BrowserProfile> = defaultBrowserProfiles(),
    val teamCodeConfig: TeamCodeConfig = TeamCodeConfig(),
    val isUnlocked: Boolean = false,
    val isAdmin: Boolean = false,
    val isUnlimitedLicense: Boolean = false,
    val activeKeyId: String = "",
    val expiresAtMillis: Long? = null,
    val lockReasonExpired: Boolean = false,
    val lockReasonRevoked: Boolean = false,
    val lockReasonBlocked: Boolean = false,
    val usedKeyIds: Set<String> = emptySet(),
    val revokedKeyIds: Set<String> = emptySet(),
    val generatedKeys: List<GeneratedKeyRecord> = emptyList()
) {
    val hasAnyAppEnabled: Boolean
        get() = whatsAppEnabled || instagramEnabled

    val hasAnyBackgroundServiceNeeded: Boolean
        get() = hasAnyAppEnabled || teamCodeConfig.enabled

    fun isAppEnabled(app: SourceApp): Boolean = when (app) {
        SourceApp.WHATSAPP -> whatsAppEnabled
        SourceApp.INSTAGRAM -> instagramEnabled
        SourceApp.OCR -> true
        SourceApp.TEAM_CODE -> teamCodeConfig.enabled
    }

    fun hasValidAccess(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!isUnlocked) return false
        if (isAdmin || isUnlimitedLicense) return true
        val expiry = expiresAtMillis ?: return false
        return nowMillis < expiry
    }

    fun remainingMillis(nowMillis: Long = System.currentTimeMillis()): Long? {
        if (!isUnlocked || isAdmin || isUnlimitedLicense) return null
        val expiry = expiresAtMillis ?: return 0L
        return (expiry - nowMillis).coerceAtLeast(0L)
    }

    companion object {
        fun defaultBrowserProfiles(): List<BrowserProfile> = listOf(
            BrowserProfile(
                id = "default_0",
                name = "Main Profile",
                slotIndex = 0,
                defaultUrl = BrowserHelper.SHOP2GAME_URL
            ),
            BrowserProfile(
                id = "profile_1",
                name = "Account 2",
                slotIndex = 1,
                defaultUrl = BrowserHelper.SHOP2GAME_URL
            )
        )
    }
}

/**
 * Single encrypted repository storing ALL license state, keys, profiles, watch regions, and TeamCode config
 * inside hardware-backed AES-256-GCM SecureVault (.sys_core.bin), leaving zero plaintext key/pref files on disk.
 */
class PreferencesRepository(private val context: Context) {
    private val vault = SecureVault(context)
    private val writeLock = Any()

    private val _stateFlow: MutableStateFlow<MonitorPreferences>
    val preferencesFlow: Flow<MonitorPreferences>

    init {
        purgeLegacyPlaintextFiles()
        val loaded = decodeFromJson(vault.readStateJson())
        _stateFlow = MutableStateFlow(loaded)
        preferencesFlow = _stateFlow.asStateFlow()
    }

    fun currentFast(): MonitorPreferences = _stateFlow.value

    suspend fun current(): MonitorPreferences = _stateFlow.value

    private fun updateState(transform: (MonitorPreferences) -> MonitorPreferences) {
        synchronized(writeLock) {
            val next = transform(_stateFlow.value)
            _stateFlow.value = next
            vault.writeStateJson(encodeToJson(next))
        }
    }

    suspend fun redeemAdminKey() {
        updateState {
            it.copy(
                isUnlocked = true,
                isAdmin = true,
                isUnlimitedLicense = true,
                activeKeyId = "ADMIN",
                expiresAtMillis = null,
                lockReasonExpired = false,
                lockReasonRevoked = false,
                lockReasonBlocked = false
            )
        }
    }

    suspend fun redeemUserKey(
        parsed: ParsedUserKey,
        nowMillis: Long = System.currentTimeMillis(),
        explicitExpiresAtMillis: Long? = null
    ) {
        val nextExpiry = when {
            parsed.isUnlimited -> null
            explicitExpiresAtMillis != null && explicitExpiresAtMillis > 0L -> explicitExpiresAtMillis
            else -> nowMillis + parsed.durationSeconds * 1000L
        }
        updateState {
            it.copy(
                isUnlocked = true,
                isAdmin = false,
                isUnlimitedLicense = parsed.isUnlimited,
                activeKeyId = parsed.keyId,
                expiresAtMillis = nextExpiry,
                lockReasonExpired = false,
                lockReasonRevoked = false,
                lockReasonBlocked = false,
                usedKeyIds = it.usedKeyIds + parsed.keyId
            )
        }
    }

    suspend fun lockSession(
        expired: Boolean = false,
        revoked: Boolean = false,
        blocked: Boolean = false
    ) {
        updateState {
            it.copy(
                isUnlocked = false,
                isAdmin = false,
                isUnlimitedLicense = false,
                activeKeyId = "",
                expiresAtMillis = null,
                continuousOcrActive = false,
                teamCodeConfig = it.teamCodeConfig.copy(
                    waitingActive = false,
                    continuousOcrActive = false
                ),
                lockReasonExpired = expired,
                lockReasonRevoked = revoked,
                lockReasonBlocked = blocked
            )
        }
    }

    suspend fun clearBlockedLockNotice() {
        updateState {
            if (!it.lockReasonBlocked) it else it.copy(lockReasonBlocked = false)
        }
    }

    suspend fun wipeAllInternalAppData() {
        synchronized(writeLock) {
            _stateFlow.value = MonitorPreferences()
            vault.wipeVaultFile()
            purgeLegacyPlaintextFiles()
        }
    }

    suspend fun saveGeneratedKeyRecord(record: GeneratedKeyRecord) {
        updateState {
            val updated = listOf(record) + it.generatedKeys.filterNot { existing -> existing.keyId == record.keyId }
            it.copy(generatedKeys = updated)
        }
    }

    suspend fun markKeyRevokedLocally(keyId: String) {
        updateState { state ->
            val updated = state.generatedKeys.map {
                if (it.keyId == keyId) it.copy(isRevoked = true) else it
            }
            val shouldLockActive = !state.isAdmin && state.activeKeyId == keyId
            state.copy(
                generatedKeys = updated,
                revokedKeyIds = state.revokedKeyIds + keyId,
                usedKeyIds = state.usedKeyIds + keyId,
                isUnlocked = if (shouldLockActive) false else state.isUnlocked,
                isAdmin = if (shouldLockActive) false else state.isAdmin,
                isUnlimitedLicense = if (shouldLockActive) false else state.isUnlimitedLicense,
                activeKeyId = if (shouldLockActive) "" else state.activeKeyId,
                expiresAtMillis = if (shouldLockActive) null else state.expiresAtMillis,
                continuousOcrActive = if (shouldLockActive) false else state.continuousOcrActive,
                teamCodeConfig = if (shouldLockActive) {
                    state.teamCodeConfig.copy(waitingActive = false, continuousOcrActive = false)
                } else {
                    state.teamCodeConfig
                },
                lockReasonExpired = if (shouldLockActive) false else state.lockReasonExpired,
                lockReasonRevoked = if (shouldLockActive) true else state.lockReasonRevoked
            )
        }
    }

    suspend fun deleteGeneratedKeyRecord(keyId: String) {
        updateState {
            it.copy(generatedKeys = it.generatedKeys.filterNot { existing -> existing.keyId == keyId })
        }
    }

    suspend fun setActiveCaseMode(mode: AppCaseMode) {
        updateState { if (it.activeCaseMode == mode) it else it.copy(activeCaseMode = mode) }
    }

    suspend fun setWhatsAppEnabled(enabled: Boolean) {
        updateState {
            it.copy(
                whatsAppEnabled = enabled,
                monitoringActive = if (enabled) true else it.monitoringActive
            )
        }
    }

    suspend fun setInstagramEnabled(enabled: Boolean) {
        updateState {
            it.copy(
                instagramEnabled = enabled,
                monitoringActive = if (enabled) true else it.monitoringActive
            )
        }
    }

    suspend fun setMonitoringActive(active: Boolean) {
        updateState { it.copy(monitoringActive = active) }
    }

    suspend fun setContinuousOcrActive(active: Boolean) {
        updateState { it.copy(continuousOcrActive = active) }
    }

    suspend fun setMainWatchRegion(region: NormalizedRegion?) {
        updateState { it.copy(mainWatchRegion = region) }
    }

    suspend fun setCustomCodeOrder(order: List<Int>) {
        val cleaned = order.filter { it > 0 }.distinct().take(32)
        updateState { it.copy(customCodeOrder = cleaned) }
    }

    suspend fun setProcessingSpeed(speed: ProcessingSpeed) {
        updateState { if (it.processingSpeed == speed) it else it.copy(processingSpeed = speed) }
    }

    suspend fun setDistributionMode(mode: CodeDistributionMode) {
        updateState { if (it.distributionMode == mode) it else it.copy(distributionMode = mode) }
    }

    suspend fun addBrowserProfile(name: String, defaultUrl: String): BrowserProfile? {
        val cleanName = name.trim().take(32)
        if (cleanName.isBlank()) return null
        var created: BrowserProfile? = null
        updateState { state ->
            val usedSlots = state.browserProfiles.map { it.slotIndex }.toSet()
            val freeSlot = (0..7).firstOrNull { it !in usedSlots } ?: return@updateState state
            val profile = BrowserProfile(
                id = "prof_${freeSlot}_${System.currentTimeMillis()}",
                name = cleanName,
                slotIndex = freeSlot,
                defaultUrl = BrowserHelper.normalizeUrl(defaultUrl)
            )
            created = profile
            state.copy(browserProfiles = state.browserProfiles + profile)
        }
        return created
    }

    suspend fun deleteBrowserProfile(profileId: String) {
        updateState { state ->
            if (state.browserProfiles.size <= 1) return@updateState state
            state.copy(browserProfiles = state.browserProfiles.filterNot { it.id == profileId })
        }
    }

    suspend fun setTeamCodeEnabled(enabled: Boolean) {
        updateState {
            it.copy(
                teamCodeConfig = it.teamCodeConfig.copy(
                    enabled = enabled,
                    waitingActive = if (!enabled) false else it.teamCodeConfig.waitingActive,
                    continuousOcrActive = if (!enabled) false else it.teamCodeConfig.continuousOcrActive
                )
            )
        }
    }

    suspend fun setTeamCodeWaitingActive(active: Boolean) {
        updateState {
            it.copy(teamCodeConfig = it.teamCodeConfig.copy(waitingActive = active))
        }
    }

    suspend fun setTeamCodeContinuousOcrActive(active: Boolean) {
        updateState {
            it.copy(teamCodeConfig = it.teamCodeConfig.copy(continuousOcrActive = active))
        }
    }

    suspend fun saveTeamCodeCoordPickedFromBubble(coord: ScreenCoord): Int {
        var savedSlot = 1
        updateState { state ->
            val cfg = state.teamCodeConfig
            val slot = if (cfg.nextCoordSlotToPick == 2) 2 else 1
            savedSlot = slot
            val nextCfg = if (slot == 1) {
                cfg.copy(coord1 = coord, nextCoordSlotToPick = 2)
            } else {
                cfg.copy(coord2 = coord, nextCoordSlotToPick = 1)
            }
            state.copy(teamCodeConfig = nextCfg)
        }
        return savedSlot
    }

    suspend fun updateTeamCodeCoord(slot: Int, coord: ScreenCoord?) {
        updateState { state ->
            val cfg = state.teamCodeConfig
            val nextCfg = when (slot) {
                1 -> cfg.copy(coord1 = coord, nextCoordSlotToPick = if (coord == null) 1 else 2)
                2 -> cfg.copy(coord2 = coord)
                else -> cfg
            }
            state.copy(teamCodeConfig = nextCfg)
        }
    }

    suspend fun setTeamCodeCopyToClickDelay(delayMs: Long) {
        val clamped = delayMs.coerceIn(0L, 3000L)
        updateState {
            it.copy(teamCodeConfig = it.teamCodeConfig.copy(copyToClickDelayMs = clamped))
        }
    }

    suspend fun setTeamCodeTapDelay(delayMs: Long) {
        val clamped = delayMs.coerceIn(0L, 3000L)
        updateState {
            it.copy(teamCodeConfig = it.teamCodeConfig.copy(tapDelayMs = clamped))
        }
    }

    suspend fun setTeamCodeWatchRegion(region: NormalizedRegion?) {
        updateState {
            it.copy(teamCodeConfig = it.teamCodeConfig.copy(watchRegion = region))
        }
    }

    suspend fun setVibrateOnCopy(enabled: Boolean) {
        updateState { it.copy(vibrateOnCopy = enabled) }
    }

    suspend fun setSoundOnCopy(enabled: Boolean) {
        updateState { it.copy(soundOnCopy = enabled) }
    }

    suspend fun setAutoStartOnBoot(enabled: Boolean) {
        updateState { it.copy(autoStartOnBoot = enabled) }
    }

    suspend fun setAutoRedeemShop2Game(enabled: Boolean) {
        updateState { it.copy(autoRedeemShop2Game = enabled) }
    }

    suspend fun markSetupGuideSeen() {
        updateState { it.copy(setupGuideSeen = true) }
    }

    private fun purgeLegacyPlaintextFiles() {
        runCatching {
            val appCtx = context.applicationContext
            File(appCtx.filesDir, "datastore").deleteRecursively()
            File(appCtx.applicationInfo.dataDir, "datastore").deleteRecursively()
            val prefsDir = File(appCtx.applicationInfo.dataDir, "shared_prefs")
            prefsDir.listFiles()?.forEach { file ->
                if (!file.name.contains("WebView", ignoreCase = true) &&
                    !file.name.contains("chromium", ignoreCase = true)
                ) {
                    file.delete()
                }
            }
        }
    }

    private fun encodeToJson(s: MonitorPreferences): JSONObject {
        return JSONObject().apply {
            put("activeCaseMode", s.activeCaseMode.id)
            put("whatsAppEnabled", s.whatsAppEnabled)
            put("instagramEnabled", s.instagramEnabled)
            put("monitoringActive", s.monitoringActive)
            put("continuousOcrActive", s.continuousOcrActive)
            s.mainWatchRegion?.let { put("mainWatchRegion", encodeRegion(it)) }
            put("customCodeOrder", JSONArray(s.customCodeOrder))
            put("processingSpeed", s.processingSpeed.id)
            put("distributionMode", s.distributionMode.id)
            put("vibrateOnCopy", s.vibrateOnCopy)
            put("soundOnCopy", s.soundOnCopy)
            put("autoStartOnBoot", s.autoStartOnBoot)
            put("setupGuideSeen", s.setupGuideSeen)
            put("autoRedeemShop2Game", s.autoRedeemShop2Game)
            put("browserProfiles", encodeProfiles(s.browserProfiles))
            put("teamCodeConfig", encodeTeamCode(s.teamCodeConfig))
            put("isUnlocked", s.isUnlocked)
            put("isAdmin", s.isAdmin)
            put("isUnlimitedLicense", s.isUnlimitedLicense)
            put("activeKeyId", s.activeKeyId)
            put("expiresAtMillis", s.expiresAtMillis ?: -1L)
            put("lockReasonExpired", s.lockReasonExpired)
            put("lockReasonRevoked", s.lockReasonRevoked)
            put("lockReasonBlocked", s.lockReasonBlocked)
            put("usedKeyIds", JSONArray(s.usedKeyIds.toList()))
            put("revokedKeyIds", JSONArray(s.revokedKeyIds.toList()))
            put("generatedKeys", encodeGeneratedKeys(s.generatedKeys))
        }
    }

    private fun decodeFromJson(obj: JSONObject): MonitorPreferences {
        if (obj.length() == 0) return MonitorPreferences()
        val rawExpiry = obj.optLong("expiresAtMillis", -1L)
        val usedArr = obj.optJSONArray("usedKeyIds")
        val usedSet = LinkedHashSet<String>()
        if (usedArr != null) {
            for (i in 0 until usedArr.length()) {
                val id = usedArr.optString(i)
                if (id.isNotBlank()) usedSet.add(id)
            }
        }
        val revokedArr = obj.optJSONArray("revokedKeyIds")
        val revokedSet = LinkedHashSet<String>()
        if (revokedArr != null) {
            for (i in 0 until revokedArr.length()) {
                val id = revokedArr.optString(i)
                if (id.isNotBlank()) revokedSet.add(id)
            }
        }
        val orderArr = obj.optJSONArray("customCodeOrder")
        val orderList = ArrayList<Int>()
        if (orderArr != null) {
            for (i in 0 until orderArr.length()) {
                val v = orderArr.optInt(i, -1)
                if (v > 0) orderList.add(v)
            }
        }

        val profiles = decodeProfiles(obj.optJSONArray("browserProfiles"))
            .ifEmpty { MonitorPreferences.defaultBrowserProfiles() }

        return MonitorPreferences(
            activeCaseMode = AppCaseMode.fromId(obj.optString("activeCaseMode")),
            whatsAppEnabled = obj.optBoolean("whatsAppEnabled", false),
            instagramEnabled = obj.optBoolean("instagramEnabled", false),
            monitoringActive = obj.optBoolean("monitoringActive", true),
            continuousOcrActive = obj.optBoolean("continuousOcrActive", false),
            mainWatchRegion = decodeRegion(obj.optJSONObject("mainWatchRegion")),
            customCodeOrder = orderList,
            processingSpeed = ProcessingSpeed.fromId(obj.optString("processingSpeed")),
            distributionMode = CodeDistributionMode.fromId(obj.optString("distributionMode")),
            vibrateOnCopy = obj.optBoolean("vibrateOnCopy", true),
            soundOnCopy = obj.optBoolean("soundOnCopy", false),
            autoStartOnBoot = obj.optBoolean("autoStartOnBoot", true),
            setupGuideSeen = obj.optBoolean("setupGuideSeen", false),
            autoRedeemShop2Game = obj.optBoolean("autoRedeemShop2Game", true),
            browserProfiles = profiles,
            teamCodeConfig = decodeTeamCode(obj.optJSONObject("teamCodeConfig")),
            isUnlocked = obj.optBoolean("isUnlocked", false),
            isAdmin = obj.optBoolean("isAdmin", false),
            isUnlimitedLicense = obj.optBoolean("isUnlimitedLicense", false),
            activeKeyId = obj.optString("activeKeyId", ""),
            expiresAtMillis = if (rawExpiry > 0L) rawExpiry else null,
            lockReasonExpired = obj.optBoolean("lockReasonExpired", false),
            lockReasonRevoked = obj.optBoolean("lockReasonRevoked", false),
            lockReasonBlocked = obj.optBoolean("lockReasonBlocked", false),
            usedKeyIds = usedSet,
            revokedKeyIds = revokedSet,
            generatedKeys = decodeGeneratedKeys(obj.optJSONArray("generatedKeys"))
        )
    }

    private fun encodeRegion(r: NormalizedRegion): JSONObject = JSONObject().apply {
        put("left", r.left.toDouble())
        put("top", r.top.toDouble())
        put("right", r.right.toDouble())
        put("bottom", r.bottom.toDouble())
        put("kind", r.watcherKind.id)
    }

    private fun decodeRegion(obj: JSONObject?): NormalizedRegion? {
        if (obj == null) return null
        val r = NormalizedRegion(
            left = obj.optDouble("left", 0.0).toFloat(),
            top = obj.optDouble("top", 0.0).toFloat(),
            right = obj.optDouble("right", 0.0).toFloat(),
            bottom = obj.optDouble("bottom", 0.0).toFloat(),
            watcherKind = RegionWatcherKind.fromId(obj.optString("kind"))
        )
        return if (r.isValid()) r else null
    }

    private fun encodeProfiles(profiles: List<BrowserProfile>): JSONArray {
        val arr = JSONArray()
        for (p in profiles) {
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("slotIndex", p.slotIndex)
                put("defaultUrl", p.defaultUrl)
            })
        }
        return arr
    }

    private fun decodeProfiles(arr: JSONArray?): List<BrowserProfile> {
        if (arr == null) return emptyList()
        val list = ArrayList<BrowserProfile>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id")
            val name = obj.optString("name")
            if (id.isBlank() || name.isBlank()) continue
            list.add(
                BrowserProfile(
                    id = id,
                    name = name,
                    slotIndex = obj.optInt("slotIndex", 0).coerceIn(0, 7),
                    defaultUrl = obj.optString("defaultUrl", BrowserHelper.SHOP2GAME_URL)
                )
            )
        }
        return list
    }

    private fun encodeTeamCode(t: TeamCodeConfig): JSONObject = JSONObject().apply {
        put("enabled", t.enabled)
        put("waitingActive", t.waitingActive)
        put("continuousOcrActive", t.continuousOcrActive)
        t.coord1?.let {
            put("c1x", it.x.toDouble())
            put("c1y", it.y.toDouble())
        }
        t.coord2?.let {
            put("c2x", it.x.toDouble())
            put("c2y", it.y.toDouble())
        }
        put("nextCoordSlotToPick", t.nextCoordSlotToPick)
        put("copyToClickDelayMs", t.copyToClickDelayMs)
        put("tapDelayMs", t.tapDelayMs)
        t.watchRegion?.let { put("watchRegion", encodeRegion(it)) }
    }

    private fun decodeTeamCode(obj: JSONObject?): TeamCodeConfig {
        if (obj == null) return TeamCodeConfig()
        val c1 = if (obj.has("c1x") && obj.has("c1y")) {
            ScreenCoord(obj.optDouble("c1x").toFloat(), obj.optDouble("c1y").toFloat())
        } else null
        val c2 = if (obj.has("c2x") && obj.has("c2y")) {
            ScreenCoord(obj.optDouble("c2x").toFloat(), obj.optDouble("c2y").toFloat())
        } else null
        return TeamCodeConfig(
            enabled = obj.optBoolean("enabled", false),
            waitingActive = obj.optBoolean("waitingActive", false),
            continuousOcrActive = obj.optBoolean("continuousOcrActive", false),
            coord1 = c1,
            coord2 = c2,
            nextCoordSlotToPick = obj.optInt("nextCoordSlotToPick", 1).coerceIn(1, 2),
            copyToClickDelayMs = obj.optLong("copyToClickDelayMs", 0L).coerceIn(0L, 3000L),
            tapDelayMs = obj.optLong("tapDelayMs", 20L).coerceIn(0L, 3000L),
            watchRegion = decodeRegion(obj.optJSONObject("watchRegion"))
        )
    }

    private fun encodeGeneratedKeys(list: List<GeneratedKeyRecord>): JSONArray {
        val arr = JSONArray()
        for (item in list.take(60)) {
            arr.put(JSONObject().apply {
                put("key", item.key)
                put("keyId", item.keyId)
                put("label", item.label)
                put("durationSeconds", item.durationSeconds)
                put("createdAtMillis", item.createdAtMillis)
                put("isRevoked", item.isRevoked)
                put("claimedByDeviceId", item.claimedByDeviceId)
            })
        }
        return arr
    }

    private fun decodeGeneratedKeys(arr: JSONArray?): List<GeneratedKeyRecord> {
        if (arr == null) return emptyList()
        val list = ArrayList<GeneratedKeyRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val key = obj.optString("key")
            val keyId = obj.optString("keyId")
            if (key.isBlank() || keyId.isBlank()) continue
            list.add(
                GeneratedKeyRecord(
                    key = key,
                    keyId = keyId,
                    label = obj.optString("label"),
                    durationSeconds = obj.optLong("durationSeconds", 0L),
                    createdAtMillis = obj.optLong("createdAtMillis", 0L),
                    isRevoked = obj.optBoolean("isRevoked", false),
                    claimedByDeviceId = obj.optString("claimedByDeviceId", "")
                )
            )
        }
        return list
    }
}
