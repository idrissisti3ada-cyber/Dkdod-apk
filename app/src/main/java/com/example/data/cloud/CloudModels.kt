package com.example.data.cloud

data class CloudDeviceRecord(
    val id: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val blocked: Boolean = false,
    val activeKeyId: String = "",
    val appVersion: String = "",
    val androidVersion: String = "",
    val lastSeenAtMillis: Long = 0L,
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L
)

data class CloudAccessKeyRecord(
    val id: String = "",
    val keyCode: String = "",
    val label: String = "",
    val durationSeconds: Long = 0L,
    val unlimited: Boolean = false,
    val revoked: Boolean = false,
    val usedByDeviceId: String = "",
    val expiresAtMillis: Long = 0L,
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L
)

sealed interface DeviceRegistrationStatus {
    data object Registered : DeviceRegistrationStatus
    data object Blocked : DeviceRegistrationStatus
    data object NotConfigured : DeviceRegistrationStatus
    data class Error(val message: String) : DeviceRegistrationStatus
}

sealed interface KeyClaimResult {
    data class Success(val expiresAtMillis: Long) : KeyClaimResult
    data object AlreadyUsed : KeyClaimResult
    data object Revoked : KeyClaimResult
    data object NotFoundOrDeleted : KeyClaimResult
    data object DeviceBlocked : KeyClaimResult
    data object NotConfigured : KeyClaimResult
    data class Error(val message: String) : KeyClaimResult
}

sealed interface ActiveKeyCloudStatus {
    data object Active : ActiveKeyCloudStatus
    data object Revoked : ActiveKeyCloudStatus
    data object Deleted : ActiveKeyCloudStatus
    data object Reclaimed : ActiveKeyCloudStatus
    data object DeviceBlocked : ActiveKeyCloudStatus
}

sealed interface CloudStreamState<out T> {
    data object Loading : CloudStreamState<Nothing>
    data class Success<T>(val data: T) : CloudStreamState<T>
    data class Error(val message: String) : CloudStreamState<Nothing>
}
