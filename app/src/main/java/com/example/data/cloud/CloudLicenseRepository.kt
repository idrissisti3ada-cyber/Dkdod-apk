package com.example.data.cloud

import android.os.Build
import android.util.Log
import com.example.BuildConfig
import com.example.domain.GeneratedKeyRecord
import com.example.domain.ParsedUserKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class CloudLicenseRepository(
    private val baseUrl: String = BuildConfig.SUPABASE_URL,
    private val apiKey: String = BuildConfig.SUPABASE_ANON_KEY,
    private val client: OkHttpClient = defaultOkHttpClient()
) {
    private val normalizedBaseUrl: String = baseUrl.trim().trimEnd('/')
    private val normalizedApiKey: String = apiKey.trim()

    val isConfigured: Boolean
        get() = normalizedBaseUrl.startsWith("https://") &&
            !normalizedBaseUrl.contains("YOUR_PROJECT_ID", ignoreCase = true) &&
            normalizedApiKey.isNotEmpty() &&
            !normalizedApiKey.startsWith("YOUR_", ignoreCase = true)

    private val refreshTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    fun triggerAdminRefresh() {
        refreshTrigger.tryEmit(Unit)
    }

    suspend fun isDeviceBlocked(deviceId: String): Boolean = withContext(Dispatchers.IO) {
        if (!isConfigured || deviceId.isBlank()) return@withContext false
        try {
            val url = "$normalizedBaseUrl/rest/v1/devices?device_id=eq.${enc(deviceId)}&select=blocked"
            val body = executeGet(url) ?: return@withContext false
            val arr = JSONArray(body)
            arr.length() > 0 && arr.optJSONObject(0)?.optBoolean("blocked", false) == true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "isDeviceBlocked check warning: ${e.message}")
            false
        }
    }

    suspend fun registerOrHeartbeatDevice(
        deviceId: String,
        deviceName: String,
        activeKeyId: String,
        appVersion: String = currentAppVersionLabel(),
        androidVersion: String = currentAndroidVersionLabel()
    ): DeviceRegistrationStatus = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext DeviceRegistrationStatus.NotConfigured
        if (deviceId.isBlank()) return@withContext DeviceRegistrationStatus.Error("Blank deviceId")

        try {
            val existingBody = executeGet("$normalizedBaseUrl/rest/v1/devices?device_id=eq.${enc(deviceId)}&select=device_id,blocked")
            val existingArr = if (existingBody != null) JSONArray(existingBody) else JSONArray()
            val nowIso = formatIsoUtc(System.currentTimeMillis())
            val cleanName = deviceName.trim().take(100).ifBlank { "Android Device" }
            val cleanKeyId = activeKeyId.trim().take(64)
            val cleanAppVer = appVersion.trim().take(32)
            val cleanAndroidVer = androidVersion.trim().take(48)

            if (existingArr.length() > 0) {
                val row = existingArr.optJSONObject(0)
                if (row?.optBoolean("blocked", false) == true) {
                    return@withContext DeviceRegistrationStatus.Blocked
                }
                val patchJson = JSONObject().apply {
                    put("device_name", cleanName)
                    put("app_version", cleanAppVer)
                    put("android_version", cleanAndroidVer)
                    put("active_key_id", cleanKeyId)
                    put("last_seen_at", nowIso)
                    put("updated_at", nowIso)
                }
                executePatch("$normalizedBaseUrl/rest/v1/devices?device_id=eq.${enc(deviceId)}", patchJson)
            } else {
                val createJson = JSONObject().apply {
                    put("device_id", deviceId)
                    put("device_name", cleanName)
                    put("app_version", cleanAppVer)
                    put("android_version", cleanAndroidVer)
                    put("active_key_id", cleanKeyId)
                    put("blocked", false)
                    put("last_seen_at", nowIso)
                    put("created_at", nowIso)
                    put("updated_at", nowIso)
                }
                executePost(
                    "$normalizedBaseUrl/rest/v1/devices?on_conflict=device_id",
                    createJson,
                    prefer = "resolution=merge-duplicates,return=minimal"
                )
            }
            DeviceRegistrationStatus.Registered
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "registerOrHeartbeatDevice failed", e)
            DeviceRegistrationStatus.Error(e.localizedMessage ?: "Failed to sync device")
        }
    }

    suspend fun updateDeviceActiveKey(deviceId: String, activeKeyId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || deviceId.isBlank()) return@withContext Result.success(Unit)
            try {
                val nowIso = formatIsoUtc(System.currentTimeMillis())
                val patchJson = JSONObject().apply {
                    put("active_key_id", activeKeyId.trim().take(64))
                    put("last_seen_at", nowIso)
                    put("updated_at", nowIso)
                }
                executePatch("$normalizedBaseUrl/rest/v1/devices?device_id=eq.${enc(deviceId)}", patchJson)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "updateDeviceActiveKey warning: ${e.message}")
                Result.failure(e)
            }
        }

    suspend fun sendHeartbeatTimestampOnly(deviceId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || deviceId.isBlank()) return@withContext Result.success(Unit)
            try {
                val nowIso = formatIsoUtc(System.currentTimeMillis())
                val patchJson = JSONObject().apply {
                    put("last_seen_at", nowIso)
                    put("updated_at", nowIso)
                }
                executePatch("$normalizedBaseUrl/rest/v1/devices?device_id=eq.${enc(deviceId)}", patchJson)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun claimUserKey(
        parsed: ParsedUserKey,
        deviceId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): KeyClaimResult = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext KeyClaimResult.NotConfigured
        if (deviceId.isBlank()) return@withContext KeyClaimResult.Error("Missing device identifier.")

        try {
            if (isDeviceBlocked(deviceId)) {
                return@withContext KeyClaimResult.DeviceBlocked
            }

            val keyQuery = "$normalizedBaseUrl/rest/v1/access_keys?key_id=eq.${enc(parsed.keyId)}&select=*"
            val keyBody = executeGet(keyQuery) ?: return@withContext KeyClaimResult.Error("Unable to reach server.")
            val keyArr = JSONArray(keyBody)
            if (keyArr.length() == 0) {
                return@withContext KeyClaimResult.NotFoundOrDeleted
            }

            val row = keyArr.getJSONObject(0)
            if (row.optBoolean("revoked", false)) {
                return@withContext KeyClaimResult.Revoked
            }
            if (row.optString("used_by_device_id", "").isNotBlank()) {
                return@withContext KeyClaimResult.AlreadyUsed
            }

            val expiresAtMillis = if (parsed.isUnlimited) {
                0L
            } else {
                nowMillis + parsed.durationSeconds * 1000L
            }
            val nowIso = formatIsoUtc(nowMillis)
            val claimPatch = JSONObject().apply {
                put("used_by_device_id", deviceId.take(64))
                put("expires_at_millis", expiresAtMillis)
                put("updated_at", nowIso)
            }

            // Conditional PATCH guarantees single-use even under concurrent claims
            val claimedResponse = executePatch(
                url = "$normalizedBaseUrl/rest/v1/access_keys?key_id=eq.${enc(parsed.keyId)}&revoked=eq.false&used_by_device_id=eq.",
                json = claimPatch,
                prefer = "return=representation"
            )
            val claimedArr = JSONArray(claimedResponse)
            if (claimedArr.length() == 0) {
                // Re-read to provide accurate error reason
                val recheckBody = executeGet(keyQuery)
                val recheckArr = if (recheckBody != null) JSONArray(recheckBody) else JSONArray()
                val recheckRow = recheckArr.optJSONObject(0)
                return@withContext when {
                    recheckRow == null -> KeyClaimResult.NotFoundOrDeleted
                    recheckRow.optBoolean("revoked", false) -> KeyClaimResult.Revoked
                    else -> KeyClaimResult.AlreadyUsed
                }
            }

            updateDeviceActiveKey(deviceId, parsed.keyId)
            KeyClaimResult.Success(expiresAtMillis)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "claimUserKey failed", e)
            KeyClaimResult.Error(e.localizedMessage ?: "Failed to verify key with server.")
        }
    }

    suspend fun createAccessKeyInCloud(record: GeneratedKeyRecord): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured) {
                return@withContext Result.failure(IllegalStateException("Cloud backend not configured in Secrets"))
            }
            try {
                val nowIso = formatIsoUtc(System.currentTimeMillis())
                val payload = JSONObject().apply {
                    put("key_id", record.keyId)
                    put("key_code", record.key.take(64))
                    put("label", record.label.trim().take(80))
                    put("duration_seconds", record.durationSeconds.coerceAtLeast(0L))
                    put("unlimited", record.durationSeconds == 0L)
                    put("revoked", record.isRevoked)
                    put("used_by_device_id", record.claimedByDeviceId.take(64))
                    put("expires_at_millis", 0L)
                    put("created_at", nowIso)
                    put("updated_at", nowIso)
                }
                executePost(
                    "$normalizedBaseUrl/rest/v1/access_keys?on_conflict=key_id",
                    payload,
                    prefer = "resolution=merge-duplicates,return=minimal"
                )
                refreshTrigger.tryEmit(Unit)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "createAccessKeyInCloud failed", e)
                Result.failure(e)
            }
        }

    suspend fun destroyAccessKeyInCloud(
        keyId: String,
        fallbackRecord: GeneratedKeyRecord? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud backend not configured in Secrets"))
        }
        try {
            val nowIso = formatIsoUtc(System.currentTimeMillis())
            val existingBody = executeGet("$normalizedBaseUrl/rest/v1/access_keys?key_id=eq.${enc(keyId)}&select=key_id")
            val existingArr = if (existingBody != null) JSONArray(existingBody) else JSONArray()

            if (existingArr.length() > 0) {
                val patch = JSONObject().apply {
                    put("revoked", true)
                    put("updated_at", nowIso)
                }
                executePatch("$normalizedBaseUrl/rest/v1/access_keys?key_id=eq.${enc(keyId)}", patch)
            } else if (fallbackRecord != null) {
                val payload = JSONObject().apply {
                    put("key_id", fallbackRecord.keyId)
                    put("key_code", fallbackRecord.key.take(64))
                    put("label", fallbackRecord.label.trim().take(80))
                    put("duration_seconds", fallbackRecord.durationSeconds.coerceAtLeast(0L))
                    put("unlimited", fallbackRecord.durationSeconds == 0L)
                    put("revoked", true)
                    put("used_by_device_id", fallbackRecord.claimedByDeviceId.take(64))
                    put("expires_at_millis", 0L)
                    put("created_at", nowIso)
                    put("updated_at", nowIso)
                }
                executePost(
                    "$normalizedBaseUrl/rest/v1/access_keys?on_conflict=key_id",
                    payload,
                    prefer = "resolution=merge-duplicates,return=minimal"
                )
            }

            // Clear active_key_id on any device currently using this key
            val clearDevicePatch = JSONObject().apply {
                put("active_key_id", "")
                put("updated_at", nowIso)
            }
            executePatch("$normalizedBaseUrl/rest/v1/devices?active_key_id=eq.${enc(keyId)}", clearDevicePatch)
            refreshTrigger.tryEmit(Unit)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "destroyAccessKeyInCloud failed", e)
            Result.failure(e)
        }
    }

    suspend fun deleteAccessKeyInCloud(keyId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext Result.success(Unit)
        try {
            val nowIso = formatIsoUtc(System.currentTimeMillis())
            executeDelete("$normalizedBaseUrl/rest/v1/access_keys?key_id=eq.${enc(keyId)}")
            val clearDevicePatch = JSONObject().apply {
                put("active_key_id", "")
                put("updated_at", nowIso)
            }
            executePatch("$normalizedBaseUrl/rest/v1/devices?active_key_id=eq.${enc(keyId)}", clearDevicePatch)
            refreshTrigger.tryEmit(Unit)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "deleteAccessKeyInCloud failed", e)
            Result.failure(e)
        }
    }

    suspend fun setDeviceBlocked(device: CloudDeviceRecord, blocked: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured) {
                return@withContext Result.failure(IllegalStateException("Cloud backend not configured"))
            }
            try {
                val nowIso = formatIsoUtc(System.currentTimeMillis())
                val patch = JSONObject().apply {
                    put("blocked", blocked)
                    if (blocked) put("active_key_id", "")
                    put("updated_at", nowIso)
                }
                executePatch("$normalizedBaseUrl/rest/v1/devices?device_id=eq.${enc(device.deviceId)}", patch)
                refreshTrigger.tryEmit(Unit)
                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "setDeviceBlocked failed", e)
                Result.failure(e)
            }
        }

    suspend fun deleteDeviceRecord(deviceId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext Result.failure(IllegalStateException("Cloud backend not configured"))
        }
        try {
            executeDelete("$normalizedBaseUrl/rest/v1/devices?device_id=eq.${enc(deviceId)}")
            refreshTrigger.tryEmit(Unit)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "deleteDeviceRecord failed", e)
            Result.failure(e)
        }
    }

    /**
     * Single lightweight poll called periodically by RemoteLicenseWatcher & on Activity resume
     * to enforce immediate kick-out when an active user key is destroyed or a device is blocked.
     */
    suspend fun checkRemoteAccessStatus(
        deviceId: String,
        activeKeyId: String,
        isAdmin: Boolean
    ): ActiveKeyCloudStatus = withContext(Dispatchers.IO) {
        if (!isConfigured || deviceId.isBlank()) return@withContext ActiveKeyCloudStatus.Active
        try {
            val devBody = executeGet("$normalizedBaseUrl/rest/v1/devices?device_id=eq.${enc(deviceId)}&select=blocked,active_key_id")
                ?: return@withContext ActiveKeyCloudStatus.Active
            val devArr = JSONArray(devBody)
            if (devArr.length() > 0) {
                val devRow = devArr.getJSONObject(0)
                if (devRow.optBoolean("blocked", false)) {
                    return@withContext ActiveKeyCloudStatus.DeviceBlocked
                }
            }

            if (!isAdmin && activeKeyId.isNotBlank() && activeKeyId != "ADMIN") {
                val keyBody = executeGet("$normalizedBaseUrl/rest/v1/access_keys?key_id=eq.${enc(activeKeyId)}&select=revoked,used_by_device_id")
                    ?: return@withContext ActiveKeyCloudStatus.Active
                val keyArr = JSONArray(keyBody)
                if (keyArr.length() == 0) {
                    return@withContext ActiveKeyCloudStatus.Deleted
                }
                val keyRow = keyArr.getJSONObject(0)
                if (keyRow.optBoolean("revoked", false)) {
                    return@withContext ActiveKeyCloudStatus.Revoked
                }
                val claimedBy = keyRow.optString("used_by_device_id", "")
                if (claimedBy.isNotBlank() && claimedBy != deviceId) {
                    return@withContext ActiveKeyCloudStatus.Reclaimed
                }
            }
            ActiveKeyCloudStatus.Active
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Network offline hiccup should not falsely kick out an active key; only confirmed revocation/block locks
            Log.d(TAG, "checkRemoteAccessStatus transient network error: ${e.message}")
            ActiveKeyCloudStatus.Active
        }
    }

    fun observeAllDevicesForAdmin(): Flow<CloudStreamState<List<CloudDeviceRecord>>> = flow {
        if (!isConfigured) {
            emit(CloudStreamState.Error("Cloud sync not configured yet. Add SUPABASE_URL & SUPABASE_ANON_KEY in AI Studio Secrets."))
            return@flow
        }
        emit(CloudStreamState.Loading)
        while (true) {
            try {
                val body = executeGet("$normalizedBaseUrl/rest/v1/devices?select=*&order=last_seen_at.desc")
                if (body != null) {
                    emit(CloudStreamState.Success(parseDevicesArray(JSONArray(body))))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(CloudStreamState.Error(e.localizedMessage ?: "Failed to load devices"))
            }
            delay(3000L)
        }
    }.flowOn(Dispatchers.IO)

    fun observeAllKeysForAdmin(): Flow<CloudStreamState<List<CloudAccessKeyRecord>>> = flow {
        if (!isConfigured) {
            emit(CloudStreamState.Success(emptyList()))
            return@flow
        }
        emit(CloudStreamState.Loading)
        while (true) {
            try {
                val body = executeGet("$normalizedBaseUrl/rest/v1/access_keys?select=*&order=created_at.desc")
                if (body != null) {
                    emit(CloudStreamState.Success(parseAccessKeysArray(JSONArray(body))))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(CloudStreamState.Error(e.localizedMessage ?: "Failed to load keys"))
            }
            delay(3000L)
        }
    }.flowOn(Dispatchers.IO)

    suspend fun fetchDevicesOnceForAdmin(): CloudStreamState<List<CloudDeviceRecord>> =
        withContext(Dispatchers.IO) {
            if (!isConfigured) {
                return@withContext CloudStreamState.Error("Cloud sync not configured yet.")
            }
            try {
                val body = executeGet("$normalizedBaseUrl/rest/v1/devices?select=*&order=last_seen_at.desc")
                    ?: return@withContext CloudStreamState.Error("Empty response from server")
                CloudStreamState.Success(parseDevicesArray(JSONArray(body)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudStreamState.Error(e.localizedMessage ?: "Failed to refresh devices")
            }
        }

    suspend fun fetchKeysOnceForAdmin(): CloudStreamState<List<CloudAccessKeyRecord>> =
        withContext(Dispatchers.IO) {
            if (!isConfigured) return@withContext CloudStreamState.Success(emptyList())
            try {
                val body = executeGet("$normalizedBaseUrl/rest/v1/access_keys?select=*&order=created_at.desc")
                    ?: return@withContext CloudStreamState.Error("Empty response")
                CloudStreamState.Success(parseAccessKeysArray(JSONArray(body)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CloudStreamState.Error(e.localizedMessage ?: "Failed to refresh keys")
            }
        }

    private fun executeGet(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("apikey", normalizedApiKey)
            .header("Authorization", "Bearer $normalizedApiKey")
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: $respBody")
            }
            return respBody
        }
    }

    private fun executePost(
        url: String,
        json: JSONObject,
        prefer: String = "return=minimal"
    ): String {
        val body = json.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url(url)
            .post(body)
            .header("apikey", normalizedApiKey)
            .header("Authorization", "Bearer $normalizedApiKey")
            .header("Content-Type", "application/json")
            .header("Prefer", prefer)
            .build()
        client.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: $respBody")
            }
            return respBody
        }
    }

    private fun executePatch(
        url: String,
        json: JSONObject,
        prefer: String = "return=minimal"
    ): String {
        val body = json.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder()
            .url(url)
            .patch(body)
            .header("apikey", normalizedApiKey)
            .header("Authorization", "Bearer $normalizedApiKey")
            .header("Content-Type", "application/json")
            .header("Prefer", prefer)
            .build()
        client.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: $respBody")
            }
            return respBody
        }
    }

    private fun executeDelete(url: String): String {
        val req = Request.Builder()
            .url(url)
            .delete()
            .header("apikey", normalizedApiKey)
            .header("Authorization", "Bearer $normalizedApiKey")
            .build()
        client.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: $respBody")
            }
            return respBody
        }
    }

    private fun parseDevicesArray(arr: JSONArray): List<CloudDeviceRecord> {
        val list = ArrayList<CloudDeviceRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val devId = o.optString("device_id", "")
            if (devId.isBlank()) continue
            list.add(
                CloudDeviceRecord(
                    id = devId,
                    deviceId = devId,
                    deviceName = o.optString("device_name", "Android Device"),
                    blocked = o.optBoolean("blocked", false),
                    activeKeyId = o.optString("active_key_id", ""),
                    appVersion = o.optString("app_version", ""),
                    androidVersion = o.optString("android_version", ""),
                    lastSeenAtMillis = parseIsoMillis(o.optString("last_seen_at", "")),
                    createdAtMillis = parseIsoMillis(o.optString("created_at", "")),
                    updatedAtMillis = parseIsoMillis(o.optString("updated_at", ""))
                )
            )
        }
        return list
    }

    private fun parseAccessKeysArray(arr: JSONArray): List<CloudAccessKeyRecord> {
        val list = ArrayList<CloudAccessKeyRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val keyId = o.optString("key_id", "")
            if (keyId.isBlank()) continue
            list.add(
                CloudAccessKeyRecord(
                    id = keyId,
                    keyCode = o.optString("key_code", ""),
                    label = o.optString("label", ""),
                    durationSeconds = o.optLong("duration_seconds", 0L),
                    unlimited = o.optBoolean("unlimited", false),
                    revoked = o.optBoolean("revoked", false),
                    usedByDeviceId = o.optString("used_by_device_id", ""),
                    expiresAtMillis = o.optLong("expires_at_millis", 0L),
                    createdAtMillis = parseIsoMillis(o.optString("created_at", "")),
                    updatedAtMillis = parseIsoMillis(o.optString("updated_at", ""))
                )
            )
        }
        return list
    }

    companion object {
        private const val TAG = "CloudLicenseRepo"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        const val SUPABASE_SETUP_SQL = """CREATE TABLE IF NOT EXISTS public.devices (
  device_id TEXT PRIMARY KEY,
  device_name TEXT NOT NULL DEFAULT 'Android Device',
  app_version TEXT NOT NULL DEFAULT '',
  android_version TEXT NOT NULL DEFAULT '',
  active_key_id TEXT NOT NULL DEFAULT '',
  blocked BOOLEAN NOT NULL DEFAULT FALSE,
  last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS public.access_keys (
  key_id TEXT PRIMARY KEY,
  key_code TEXT NOT NULL,
  label TEXT NOT NULL DEFAULT '',
  duration_seconds BIGINT NOT NULL DEFAULT 0,
  unlimited BOOLEAN NOT NULL DEFAULT FALSE,
  revoked BOOLEAN NOT NULL DEFAULT FALSE,
  used_by_device_id TEXT NOT NULL DEFAULT '',
  expires_at_millis BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

ALTER TABLE public.devices DISABLE ROW LEVEL SECURITY;
ALTER TABLE public.access_keys DISABLE ROW LEVEL SECURITY;"""

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .build()

        fun currentAndroidVersionLabel(): String =
            "Android ${Build.VERSION.RELEASE ?: "?"} (SDK ${Build.VERSION.SDK_INT})".take(48)

        fun currentAppVersionLabel(): String =
            BuildConfig.VERSION_NAME.take(32)

        private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

        private fun formatIsoUtc(millis: Long): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            return fmt.format(Date(millis))
        }

        private fun parseIsoMillis(raw: String): Long {
            if (raw.isBlank()) return 0L
            // Normalize ISO-8601 fractional digits & Z/+00:00 for API 24 compatibility
            val normalized = raw
                .replace(Regex("\\.\\d+"), "")
                .replace("Z", "+0000")
                .replace(Regex("([+-]\\d{2}):(\\d{2})$"), "$1$2")
            return runCatching {
                val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
                fmt.parse(normalized)?.time ?: 0L
            }.getOrDefault(0L)
        }
    }
}
