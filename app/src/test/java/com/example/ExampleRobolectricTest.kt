package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.preferences.PreferencesRepository
import com.example.data.security.SecureVault
import com.example.domain.AccessKeyManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("MyCode Hub", appName)
  }

  @Test
  fun `secure vault merges encrypted state into single sealed binary and wipes on tampering`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val vault = SecureVault(context)
    vault.wipeVaultFile()

    val secretKey = AccessKeyManager.generateUserKey(3600L, "ClientTest")
    val payload = JSONObject().apply {
      put("secretKey", secretKey.key)
      put("note", "sensitive-config-merged")
    }
    vault.writeStateJson(payload)

    val vaultFile = File(context.noBackupFilesDir, ".sys_core.bin")
    assertTrue(vaultFile.exists())

    // Raw binary file must not leak plaintext key or field names
    val rawText = String(vaultFile.readBytes(), Charsets.ISO_8859_1)
    assertFalse(rawText.contains(secretKey.key))
    assertFalse(rawText.contains("sensitive-config-merged"))

    // Decrypted read restores exact values
    val restored = vault.readStateJson()
    assertEquals(secretKey.key, restored.getString("secretKey"))

    // Modifying a single ciphertext byte triggers HMAC/GCM failure & self-wipe
    val bytes = vaultFile.readBytes()
    bytes[bytes.size - 10] = (bytes[bytes.size - 10].toInt() xor 0xFF).toByte()
    vaultFile.writeBytes(bytes)

    val afterTamper = vault.readStateJson()
    assertEquals(0, afterTamper.length())
    assertFalse(vaultFile.exists())
  }

  @Test
  fun `preferences repository merges keys and profiles into single vault with zero plaintext files`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = PreferencesRepository(context)
    repo.wipeAllInternalAppData()

    val record = AccessKeyManager.generateUserKey(durationSeconds = 0L, label = "VIP")
    repo.saveGeneratedKeyRecord(record)
    repo.markKeyRevokedLocally(record.keyId)

    val reloaded = PreferencesRepository(context).current()
    assertTrue(record.keyId in reloaded.revokedKeyIds)
    assertFalse(File(context.filesDir, "datastore").exists())
  }

  @Test
  fun `destroying active user key immediately locks session and sets lockReasonRevoked`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = PreferencesRepository(context)
    repo.wipeAllInternalAppData()

    val record = AccessKeyManager.generateUserKey(durationSeconds = 3600L, label = "Client")
    val parsed = AccessKeyManager.parseAndVerifyUserKey(record.key)!!
    repo.redeemUserKey(parsed, nowMillis = 10_000L)
    repo.setContinuousOcrActive(true)
    repo.setTeamCodeEnabled(true)
    repo.setTeamCodeWaitingActive(true)

    assertTrue(repo.current().hasValidAccess(10_500L))
    assertEquals(record.keyId, repo.current().activeKeyId)

    repo.markKeyRevokedLocally(record.keyId)
    val locked = repo.current()
    assertFalse(locked.isUnlocked)
    assertFalse(locked.hasValidAccess(10_500L))
    assertTrue(locked.lockReasonRevoked)
    assertEquals("", locked.activeKeyId)
    assertFalse(locked.continuousOcrActive)
    assertFalse(locked.teamCodeConfig.waitingActive)
    assertTrue(record.keyId in locked.revokedKeyIds)
  }

  @Test
  fun `preferences repository persists zero 10 20ms teamcode delays speed and distribution mode`(): Unit = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = PreferencesRepository(context)
    repo.wipeAllInternalAppData()

    for (copyDelayMs in com.example.domain.TeamCodeConfig.COPY_TO_CLICK_DELAY_OPTIONS) {
      repo.setTeamCodeCopyToClickDelay(copyDelayMs)
      val reloaded = PreferencesRepository(context).current()
      assertEquals(copyDelayMs, reloaded.teamCodeConfig.copyToClickDelayMs)
    }

    for (delayMs in listOf(0L, 10L, 20L)) {
      repo.setTeamCodeTapDelay(delayMs)
      val reloaded = PreferencesRepository(context).current()
      assertEquals(delayMs, reloaded.teamCodeConfig.tapDelayMs)
    }

    repo.setProcessingSpeed(com.example.domain.ProcessingSpeed.ULTRA_FAST)
    repo.setDistributionMode(com.example.domain.CodeDistributionMode.FILL_ALL_NO_REPEAT)
    val saved = PreferencesRepository(context).current()
    assertEquals(com.example.domain.ProcessingSpeed.ULTRA_FAST, saved.processingSpeed)
    assertEquals(com.example.domain.CodeDistributionMode.FILL_ALL_NO_REPEAT, saved.distributionMode)
  }

  @Test
  fun `capture engine ignores baseline OCR codes prevents static spam and enforces priority and no-repeat`(): Unit = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = PreferencesRepository(context)
    repo.wipeAllInternalAppData()

    repo.redeemAdminKey()
    repo.setContinuousOcrActive(true)
    repo.setCustomCodeOrder(listOf(2, 1))
    repo.setDistributionMode(com.example.domain.CodeDistributionMode.FILL_ALL_NO_REPEAT)

    val engine = com.example.service.CodeCaptureEngine(context, repo)
    val capturedBatches = mutableListOf<List<String>>()
    val collectJob = CoroutineScope(Dispatchers.Unconfined).launch {
      engine.capturedEvents.collect { capturedBatches.add(it.codes) }
    }

    // Activate OCR session -> first scan captures baseline ONLY (must NOT emit)
    engine.activateContinuousOcrSession()
    engine.submitContinuousOcrCodes(listOf("PREEXISTING1", "PREEXISTING2"), com.example.domain.AppCaseMode.GARENA_CODE)
    assertTrue(capturedBatches.isEmpty())

    // Subsequent scan sees baseline + 2 new codes -> emits ONLY new codes, ordered [2, 1]
    engine.submitContinuousOcrCodes(
      listOf("PREEXISTING1", "SH19JD73AAA1", "SH19JD73BBB2"),
      com.example.domain.AppCaseMode.GARENA_CODE
    )
    assertEquals(1, capturedBatches.size)
    assertEquals(listOf("SH19JD73BBB2", "SH19JD73AAA1"), capturedBatches[0])
    assertEquals(2, engine.noRepeatProcessedCount.value)

    // Re-scanning the exact same screen again must NOT spam
    engine.submitContinuousOcrCodes(
      listOf("PREEXISTING1", "SH19JD73AAA1", "SH19JD73BBB2"),
      com.example.domain.AppCaseMode.GARENA_CODE
    )
    assertEquals(1, capturedBatches.size)

    // Manual OCR in FILL_ALL_NO_REPEAT also skips already processed codes until history cleared
    engine.submitManualOcrCodes(listOf("SH19JD73AAA1"), com.example.domain.AppCaseMode.GARENA_CODE)
    assertEquals(1, capturedBatches.size)

    engine.clearNoRepeatHistory()
    assertEquals(0, engine.noRepeatProcessedCount.value)
    engine.submitManualOcrCodes(listOf("SH19JD73AAA1"), com.example.domain.AppCaseMode.GARENA_CODE)
    assertEquals(2, capturedBatches.size)

    collectJob.cancel()
  }

  @Test
  fun `teamcode OCR and non-OCR copy first then dispatch copyToClickDelayMs and tapDelayMs accurately`(): Unit = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = PreferencesRepository(context)
    repo.wipeAllInternalAppData()

    repo.redeemAdminKey()
    repo.setTeamCodeEnabled(true)
    repo.setTeamCodeWaitingActive(true)
    repo.setTeamCodeContinuousOcrActive(true)
    repo.updateTeamCodeCoord(1, com.example.domain.ScreenCoord(100f, 200f))
    repo.updateTeamCodeCoord(2, com.example.domain.ScreenCoord(300f, 400f))
    repo.setTeamCodeCopyToClickDelay(50L)
    repo.setTeamCodeTapDelay(10L)

    val engine = com.example.service.CodeCaptureEngine(context, repo)
    val callSequence = mutableListOf<String>()
    var dispatchedCopyDelay: Long? = null
    var dispatchedTapDelay: Long? = null
    var dispatchedCount = 0

    engine.registerTeamCodeClipboardCopier { code, onCopied ->
      com.example.util.ClipboardHelper.copyToClipboard(context, code)
      callSequence.add("copy:$code")
      onCopied()
    }
    engine.registerTeamCodeGestureHandler { _, _, copyDelayMs, tapDelayMs, onDone ->
      dispatchedCount++
      dispatchedCopyDelay = copyDelayMs
      dispatchedTapDelay = tapDelayMs
      callSequence.add("tap:$copyDelayMs:$tapDelayMs")
      onDone(true)
    }

    engine.activateTeamCodeWaitingSession(captureOcrBaseline = true)
    // Baseline scan has an old 7-digit code on screen -> ignored
    engine.processTeamCodeCandidates(listOf("1112223"), fromOcr = true)
    assertEquals(0, dispatchedCount)

    // New 7-digit OCR code appears -> copies BEFORE dispatching gesture with 50ms copy delay & 10ms tap delay
    engine.processTeamCodeCandidates(listOf("1112223", "7654321"), fromOcr = true)
    assertEquals(1, dispatchedCount)
    assertEquals(50L, dispatchedCopyDelay)
    assertEquals(10L, dispatchedTapDelay)
    assertEquals(listOf("copy:7654321", "tap:50:10"), callSequence)
    assertEquals("7654321", com.example.util.ClipboardHelper.getCurrentClipboardText(context))

    // Re-scanning static screen does not re-tap
    engine.processTeamCodeCandidates(listOf("7654321"), fromOcr = true)
    assertEquals(1, dispatchedCount)

    // Non-OCR new code with 100ms copy delay
    repo.setTeamCodeCopyToClickDelay(100L)
    repo.setTeamCodeTapDelay(0L)
    engine.processTeamCodeCandidates(listOf("8899776"), fromOcr = false)
    assertEquals(2, dispatchedCount)
    assertEquals(100L, dispatchedCopyDelay)
    assertEquals(0L, dispatchedTapDelay)
    assertEquals("8899776", com.example.util.ClipboardHelper.getCurrentClipboardText(context))
  }

  @Test
  fun `clipboard helper copyAndVerifyDirect copies smoothly and verifies text`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertTrue(com.example.util.ClipboardHelper.copyAndVerifyDirect(context, "9988776"))
    assertEquals("9988776", com.example.util.ClipboardHelper.getCurrentClipboardText(context))
    assertFalse(com.example.util.ClipboardHelper.copyToClipboard(context, ""))
  }

  @Test
  fun `bilingual tutorial catalog covers every category in both English and Arabic`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertTrue(context.getString(R.string.guide_button_label).isNotBlank())
    assertTrue(context.getString(R.string.tutorial_settings_title).isNotBlank())

    val categoriesWithEntries = com.example.ui.components.TutorialCatalog.entries.map { it.category }.toSet()
    val requiredCategories = com.example.ui.components.TutorialCategory.entries
      .filter { it != com.example.ui.components.TutorialCategory.ALL }
      .toSet()
    assertEquals(requiredCategories, categoriesWithEntries)

    com.example.ui.components.TutorialCatalog.entries.forEach { entry ->
      assertTrue(entry.titleEn.isNotBlank())
      assertTrue(entry.titleAr.isNotBlank())
      assertTrue(entry.stepsEn.isNotEmpty())
      assertTrue(entry.stepsAr.isNotEmpty())
    }
  }

  @Test
  fun `cloud license repository gracefully reports NotConfigured when secrets are placeholders`() = runBlocking {
    val unconfigured = com.example.data.cloud.CloudLicenseRepository(
      baseUrl = "https://YOUR_PROJECT_ID.supabase.co",
      apiKey = "YOUR_SUPABASE_ANON_KEY"
    )
    assertFalse(unconfigured.isConfigured)

    val parsed = AccessKeyManager.parseAndVerifyUserKey(
      AccessKeyManager.generateUserKey(3600L, "Test").key
    )!!
    assertEquals(
      com.example.data.cloud.DeviceRegistrationStatus.NotConfigured,
      unconfigured.registerOrHeartbeatDevice("dev1", "Phone", "")
    )
    assertEquals(
      com.example.data.cloud.KeyClaimResult.NotConfigured,
      unconfigured.claimUserKey(parsed, "dev1", 1_000L)
    )
    assertEquals(
      com.example.data.cloud.ActiveKeyCloudStatus.Active,
      unconfigured.checkRemoteAccessStatus("dev1", parsed.keyId, isAdmin = false)
    )
  }

  @Test
  fun `cloud license repository registers device claims key destroys key and lists devices`() = runBlocking {
    val devicesJson = """[
      {
        "device_id":"dev_2",
        "device_name":"Pixel 9",
        "app_version":"1.0",
        "android_version":"Android 15 (SDK 35)",
        "active_key_id":"KEY_ABC",
        "blocked":false,
        "last_seen_at":"2026-12-14T18:00:00Z",
        "created_at":"2026-12-14T17:00:00Z",
        "updated_at":"2026-12-14T18:00:00Z"
      }
    ]"""

    var keyRevoked = false
    val interceptor = okhttp3.Interceptor { chain ->
      val req = chain.request()
      val url = req.url.toString()
      val method = req.method
      val bodyText = when {
        url.contains("/rest/v1/devices") && method == "GET" && url.contains("select=blocked,active_key_id") ->
          """[{"blocked":false,"active_key_id":"KEY_ABC"}]"""
        url.contains("/rest/v1/devices") && method == "GET" && url.contains("select=blocked") ->
          """[{"blocked":false}]"""
        url.contains("/rest/v1/devices") && method == "GET" ->
          devicesJson
        url.contains("/rest/v1/access_keys") && method == "GET" && url.contains("select=revoked,used_by_device_id") ->
          """[{"revoked":$keyRevoked,"used_by_device_id":"dev_2"}]"""
        url.contains("/rest/v1/access_keys") && method == "GET" && url.contains("select=key_id") ->
          """[{"key_id":"KEY_ABC"}]"""
        url.contains("/rest/v1/access_keys") && method == "GET" ->
          """[{"key_id":"KEY_ABC","key_code":"MCH-TEST","label":"VIP","duration_seconds":3600,"unlimited":false,"revoked":$keyRevoked,"used_by_device_id":"","expires_at_millis":0}]"""
        url.contains("/rest/v1/access_keys") && method == "PATCH" && url.contains("used_by_device_id=eq.") ->
          """[{"key_id":"KEY_ABC"}]"""
        url.contains("/rest/v1/access_keys") && method == "PATCH" -> {
          keyRevoked = true
          "[]"
        }
        else -> "[]"
      }
      okhttp3.Response.Builder()
        .request(req)
        .protocol(okhttp3.Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(okhttp3.ResponseBody.create(null, bodyText))
        .build()
    }

    val client = okhttp3.OkHttpClient.Builder().addInterceptor(interceptor).build()
    val repo = com.example.data.cloud.CloudLicenseRepository(
      baseUrl = "https://demo123.supabase.co",
      apiKey = "anon_real_key_example",
      client = client
    )
    assertTrue(repo.isConfigured)

    val devicesState = repo.fetchDevicesOnceForAdmin()
    assertTrue(devicesState is com.example.data.cloud.CloudStreamState.Success)
    val devices = (devicesState as com.example.data.cloud.CloudStreamState.Success).data
    assertEquals(1, devices.size)
    assertEquals("Pixel 9", devices[0].deviceName)
    assertEquals("KEY_ABC", devices[0].activeKeyId)

    // Before destroy -> Active
    assertEquals(
      com.example.data.cloud.ActiveKeyCloudStatus.Active,
      repo.checkRemoteAccessStatus("dev_2", "KEY_ABC", isAdmin = false)
    )

    // Admin destroys key -> status flips to Revoked for user device
    assertTrue(repo.destroyAccessKeyInCloud("KEY_ABC").isSuccess)
    assertEquals(
      com.example.data.cloud.ActiveKeyCloudStatus.Revoked,
      repo.checkRemoteAccessStatus("dev_2", "KEY_ABC", isAdmin = false)
    )
  }
}
