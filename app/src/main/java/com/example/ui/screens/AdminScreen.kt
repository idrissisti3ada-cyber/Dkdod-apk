package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.GppBad
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.cloud.CloudAccessKeyRecord
import com.example.data.cloud.CloudDeviceRecord
import com.example.data.cloud.CloudLicenseRepository
import com.example.data.cloud.CloudStreamState
import com.example.domain.AccessKeyManager
import com.example.domain.GeneratedKeyRecord
import com.example.ui.MainUiState
import com.example.ui.theme.WarningAmber
import com.example.util.ClipboardHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AdminSectionTab(val label: String) {
    KEYS("Keys Vault"),
    DEVICES("Devices")
}

private enum class DurationPreset(val label: String, val seconds: Long) {
    MIN_15("15 Min", 15L * 60L),
    HOUR_1("1 Hour", 3_600L),
    HOUR_6("6 Hours", 6L * 3_600L),
    DAY_1("24 Hours", 86_400L),
    DAY_3("3 Days", 3L * 86_400L),
    DAY_7("7 Days", 7L * 86_400L),
    DAY_30("30 Days", 30L * 86_400L),
    UNLIMITED("Unlimited", 0L),
    CUSTOM("Custom", -1L)
}

private enum class CustomUnit(val label: String, val multiplierSeconds: Long) {
    MINUTES("Minutes", 60L),
    HOURS("Hours", 3_600L),
    DAYS("Days", 86_400L)
}

private data class MergedKeyItem(
    val keyId: String,
    val keyCode: String,
    val label: String,
    val durationSeconds: Long,
    val isDestroyed: Boolean,
    val isUsed: Boolean,
    val usedByDeviceId: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdminScreen(
    uiState: MainUiState,
    devicesState: CloudStreamState<List<CloudDeviceRecord>>,
    cloudKeysState: CloudStreamState<List<CloudAccessKeyRecord>>,
    deviceName: String,
    deviceId: String,
    onGenerateKey: (durationSeconds: Long, label: String) -> Unit,
    onCopyKey: (String) -> Unit,
    onDestroyKey: (keyId: String) -> Unit,
    onDeleteKey: (keyId: String) -> Unit,
    onToggleBlockDevice: (CloudDeviceRecord) -> Unit,
    onDestroyDeviceKey: (CloudDeviceRecord) -> Unit,
    onDeleteDevice: (CloudDeviceRecord) -> Unit,
    onRefreshCloudData: () -> Unit,
    onWipeVaultAndExit: () -> Unit,
    onLockApp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var activeTab by remember { mutableStateOf(AdminSectionTab.KEYS) }
    var selectedPreset by remember { mutableStateOf(DurationPreset.DAY_1) }
    var customAmountText by remember { mutableStateOf("2") }
    var customUnit by remember { mutableStateOf(CustomUnit.HOURS) }
    var userLabel by remember { mutableStateOf("") }

    val resolvedDurationSeconds: Long? = when (selectedPreset) {
        DurationPreset.CUSTOM -> {
            val amount = customAmountText.trim().toLongOrNull()
            if (amount != null && amount > 0L) {
                (amount * customUnit.multiplierSeconds).coerceAtMost(0xFFFFFFFFL)
            } else {
                null
            }
        }
        else -> selectedPreset.seconds
    }

    val cloudKeysList = (cloudKeysState as? CloudStreamState.Success)?.data.orEmpty()
    val mergedKeys = remember(
        uiState.preferences.generatedKeys,
        cloudKeysList,
        uiState.preferences.revokedKeyIds,
        uiState.preferences.usedKeyIds
    ) {
        mergeKeys(
            localKeys = uiState.preferences.generatedKeys,
            cloudKeys = cloudKeysList,
            localRevokedIds = uiState.preferences.revokedKeyIds,
            localUsedIds = uiState.preferences.usedKeyIds
        )
    }
    val keyLabelById = remember(mergedKeys) {
        mergedKeys.associate { it.keyId to it.label }
    }

    val devicesList = (devicesState as? CloudStreamState.Success)?.data.orEmpty()
    val deviceNameById = remember(devicesList) {
        devicesList.associate { it.deviceId to it.deviceName }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Admin Header Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AdminPanelSettings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(30.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.admin_page_title),
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = stringResource(R.string.admin_page_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onLockApp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("admin_lock_app_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Lock App (Return to Key Screen)")
                        }
                    }
                }
            }

            if (!uiState.isCloudConfigured) {
                item {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = WarningAmber.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudOff,
                                    contentDescription = null,
                                    tint = WarningAmber
                                )
                                Text(
                                    text = "Cloud Sync Not Configured",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = "Add SUPABASE_URL and SUPABASE_ANON_KEY in AI Studio Secrets, then run the SQL schema in your Supabase SQL Editor so downloaded devices and remote key destruction sync across all phones without Google Sign-In.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilledTonalButton(
                                onClick = {
                                    ClipboardHelper.copyToClipboard(
                                        context,
                                        CloudLicenseRepository.SUPABASE_SETUP_SQL
                                    )
                                    Toast.makeText(
                                        context,
                                        "Supabase SQL schema copied!",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("copy_supabase_sql_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Copy Supabase SQL Schema")
                            }
                        }
                    }
                }
            }

            // Tab Switcher: Keys Vault vs Downloaded Devices
            item {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    AdminSectionTab.entries.forEachIndexed { index, tab ->
                        val countSuffix = when (tab) {
                            AdminSectionTab.KEYS -> " (${mergedKeys.size})"
                            AdminSectionTab.DEVICES -> " (${devicesList.size})"
                        }
                        SegmentedButton(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = AdminSectionTab.entries.size
                            ),
                            icon = {
                                Icon(
                                    imageVector = if (tab == AdminSectionTab.KEYS) Icons.Rounded.Key else Icons.Rounded.Devices,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            modifier = Modifier.testTag("admin_tab_${tab.name.lowercase()}")
                        ) {
                            Text(
                                text = "${tab.label}$countSuffix",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (activeTab == AdminSectionTab.KEYS) {
                // Key Generator Card
                item {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        tonalElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary
                                )
                                Text(text = "Choose Key Duration", style = MaterialTheme.typography.titleMedium)
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DurationPreset.entries.forEach { preset ->
                                    FilterChip(
                                        selected = selectedPreset == preset,
                                        onClick = { selectedPreset = preset },
                                        label = { Text(preset.label) },
                                        modifier = Modifier.testTag("duration_preset_${preset.name}")
                                    )
                                }
                            }

                            if (selectedPreset == DurationPreset.CUSTOM) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = customAmountText,
                                        onValueChange = { next ->
                                            if (next.all { it.isDigit() } && next.length <= 5) {
                                                customAmountText = next
                                            }
                                        },
                                        label = { Text("Duration") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("custom_duration_input")
                                    )
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        CustomUnit.entries.forEach { unit ->
                                            FilterChip(
                                                selected = customUnit == unit,
                                                onClick = { customUnit = unit },
                                                label = { Text(unit.label) }
                                            )
                                        }
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = userLabel,
                                onValueChange = { userLabel = it },
                                label = { Text("User Note (Optional)") },
                                placeholder = { Text("e.g. Client 1") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_user_label_input")
                            )

                            Button(
                                onClick = {
                                    val sec = resolvedDurationSeconds
                                    if (sec == null) {
                                        Toast.makeText(context, "Enter a valid custom duration", Toast.LENGTH_SHORT).show()
                                    } else {
                                        onGenerateKey(sec, userLabel)
                                        val toastText = if (uiState.isCloudConfigured) {
                                            "Key generated, synced & copied!"
                                        } else {
                                            "Key generated & copied!"
                                        }
                                        Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                enabled = resolvedDurationSeconds != null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("generate_user_key_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Key,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = when {
                                        resolvedDurationSeconds == 0L -> "Generate Unlimited Key"
                                        resolvedDurationSeconds != null -> "Generate ${AccessKeyManager.formatDurationLabel(resolvedDurationSeconds)} Key"
                                        else -> "Generate Key"
                                    }
                                )
                            }
                        }
                    }
                }

                // Latest Generated Key Highlight
                uiState.latestGeneratedKey?.let { latest ->
                    item {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.secondary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "New Single-Use Key Ready (${AccessKeyManager.formatDurationLabel(latest.durationSeconds)})",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = latest.key,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                                FilledTonalButton(
                                    onClick = {
                                        onCopyKey(latest.key)
                                        Toast.makeText(context, "Copied key!", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("copy_latest_generated_key")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Copy Key")
                                }
                            }
                        }
                    }
                }

                // Issued Keys History & Remote Key Destruction
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Issued Keys (${mergedKeys.size})",
                            style = MaterialTheme.typography.titleLarge
                        )
                        if (cloudKeysState is CloudStreamState.Loading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    }
                }

                if (cloudKeysState is CloudStreamState.Error) {
                    item {
                        CloudErrorCard(message = cloudKeysState.message)
                    }
                }

                if (mergedKeys.isEmpty()) {
                    item {
                        EmptyStateCard("No user keys generated yet.")
                    }
                } else {
                    items(
                        items = mergedKeys,
                        key = { it.keyId }
                    ) { item ->
                        val claimedDeviceName = if (item.usedByDeviceId.isNotBlank()) {
                            deviceNameById[item.usedByDeviceId].orEmpty()
                        } else {
                            ""
                        }
                        GeneratedKeyRow(
                            item = item,
                            claimedDeviceName = claimedDeviceName,
                            onCopy = {
                                onCopyKey(item.keyCode)
                                Toast.makeText(context, "Copied key!", Toast.LENGTH_SHORT).show()
                            },
                            onDestroy = { onDestroyKey(item.keyId) },
                            onDelete = { onDeleteKey(item.keyId) }
                        )
                    }
                }
            } else {
                // Downloaded & Registered Devices Tab
                item {
                    val activeCount = devicesList.count { it.activeKeyId.isNotBlank() && !it.blocked }
                    val blockedCount = devicesList.count { it.blocked }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Downloaded Devices (${devicesList.size})",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "$activeCount with active key • $blockedCount blocked",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (devicesState is CloudStreamState.Loading) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                IconButton(
                                    onClick = onRefreshCloudData,
                                    modifier = Modifier.testTag("admin_refresh_devices_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Refresh devices"
                                    )
                                }
                            }
                        }
                    }
                }

                when (devicesState) {
                    is CloudStreamState.Loading -> {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    }

                    is CloudStreamState.Error -> {
                        item {
                            CloudErrorCard(message = devicesState.message)
                        }
                    }

                    is CloudStreamState.Success -> {
                        if (devicesState.data.isEmpty()) {
                            item {
                                EmptyStateCard("No devices registered yet. Open the app on any device to see it appear here.")
                            }
                        } else {
                            items(
                                items = devicesState.data,
                                key = { it.deviceId.ifBlank { it.id } }
                            ) { device ->
                                DeviceRecordCard(
                                    device = device,
                                    isCurrentDevice = device.deviceId == deviceId,
                                    activeKeyLabel = keyLabelById[device.activeKeyId].orEmpty(),
                                    onDestroyActiveKey = { onDestroyDeviceKey(device) },
                                    onToggleBlock = { onToggleBlockDevice(device) },
                                    onDelete = { onDeleteDevice(device) }
                                )
                            }
                        }
                    }
                }
            }

            // Encrypted Merged Vault Status Card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.EnhancedEncryption,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Hardware-Bound Encrypted Vault",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = "$deviceName • $deviceId",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "SEALED",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Local preferences and vault keys live inside a single .sys_core.bin vault with dual AES-256-GCM envelopes and HMAC-SHA256 verification. Cloud revocation and device status sync live via cloud REST.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Button(
                            onClick = onWipeVaultAndExit,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_wipe_vault_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GppBad,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Wipe Encrypted Vault & Exit")
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

private fun mergeKeys(
    localKeys: List<GeneratedKeyRecord>,
    cloudKeys: List<CloudAccessKeyRecord>,
    localRevokedIds: Set<String>,
    localUsedIds: Set<String>
): List<MergedKeyItem> {
    val localById = localKeys.associateBy { it.keyId }
    val seen = LinkedHashSet<String>()
    val result = ArrayList<MergedKeyItem>(cloudKeys.size + localKeys.size)

    for (cloud in cloudKeys) {
        if (cloud.id.isBlank()) continue
        seen.add(cloud.id)
        val local = localById[cloud.id]
        val isDestroyed = cloud.revoked || (local?.isRevoked == true) || cloud.id in localRevokedIds
        val isUsed = isDestroyed || cloud.usedByDeviceId.isNotBlank() || cloud.id in localUsedIds
        result.add(
            MergedKeyItem(
                keyId = cloud.id,
                keyCode = cloud.keyCode.ifBlank { local?.key.orEmpty() },
                label = cloud.label.ifBlank { local?.label.orEmpty() },
                durationSeconds = cloud.durationSeconds,
                isDestroyed = isDestroyed,
                isUsed = isUsed,
                usedByDeviceId = cloud.usedByDeviceId
            )
        )
    }

    for (local in localKeys) {
        if (local.keyId in seen) continue
        val isDestroyed = local.isRevoked || local.keyId in localRevokedIds
        val isUsed = isDestroyed || local.keyId in localUsedIds || local.claimedByDeviceId.isNotBlank()
        result.add(
            MergedKeyItem(
                keyId = local.keyId,
                keyCode = local.key,
                label = local.label,
                durationSeconds = local.durationSeconds,
                isDestroyed = isDestroyed,
                isUsed = isUsed,
                usedByDeviceId = local.claimedByDeviceId
            )
        )
    }
    return result
}

@Composable
private fun GeneratedKeyRow(
    item: MergedKeyItem,
    claimedDeviceName: String,
    onCopy: () -> Unit,
    onDestroy: () -> Unit,
    onDelete: () -> Unit
) {
    val statusBadge = when {
        item.isDestroyed -> "DESTROYED"
        item.isUsed -> "USED"
        else -> "READY"
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (item.isDestroyed) MaterialTheme.colorScheme.error.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
        ),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (item.label.isNotBlank()) {
                                "${item.label} • ${AccessKeyManager.formatDurationLabel(item.durationSeconds)}"
                            } else {
                                "Single-Use • ${AccessKeyManager.formatDurationLabel(item.durationSeconds)}"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Surface(
                            shape = CircleShape,
                            color = when {
                                item.isDestroyed -> MaterialTheme.colorScheme.errorContainer
                                item.isUsed -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.primaryContainer
                            }
                        ) {
                            Text(
                                text = statusBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    item.isDestroyed -> MaterialTheme.colorScheme.error
                                    item.isUsed -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    if (item.keyCode.isNotBlank()) {
                        Text(
                            text = item.keyCode,
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (item.usedByDeviceId.isNotBlank()) {
                        val claimedText = if (claimedDeviceName.isNotBlank()) {
                            "Claimed by $claimedDeviceName (${item.usedByDeviceId.take(10)})"
                        } else {
                            "Claimed by ${item.usedByDeviceId}"
                        }
                        Text(
                            text = claimedText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (item.keyCode.isNotBlank()) {
                    IconButton(onClick = onCopy) {
                        Icon(imageVector = Icons.Rounded.ContentCopy, contentDescription = "Copy key")
                    }
                }
                if (!item.isDestroyed) {
                    IconButton(
                        onClick = onDestroy,
                        modifier = Modifier.testTag("destroy_key_${item.keyId}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GppBad,
                            contentDescription = "Destroy key",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove key",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceRecordCard(
    device: CloudDeviceRecord,
    isCurrentDevice: Boolean,
    activeKeyLabel: String,
    onDestroyActiveKey: () -> Unit,
    onToggleBlock: () -> Unit,
    onDelete: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()) }
    val seenMillis = when {
        device.lastSeenAtMillis > 0L -> device.lastSeenAtMillis
        device.updatedAtMillis > 0L -> device.updatedAtMillis
        device.createdAtMillis > 0L -> device.createdAtMillis
        else -> 0L
    }
    val seenLabel = if (seenMillis > 0L) formatter.format(Date(seenMillis)) else "Just now"
    val hasActiveUserKey = device.activeKeyId.isNotBlank() && device.activeKeyId != "ADMIN"

    val statusText = when {
        device.blocked -> "BLOCKED"
        device.activeKeyId == "ADMIN" -> "ADMIN"
        hasActiveUserKey -> "ACTIVE KEY"
        else -> "NO KEY"
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (device.blocked) MaterialTheme.colorScheme.error.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant
        ),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhoneAndroid,
                    contentDescription = null,
                    tint = if (device.blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = device.deviceName.ifBlank { "Android Device" },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isCurrentDevice) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    text = "YOU",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = when {
                        device.blocked -> MaterialTheme.colorScheme.errorContainer
                        device.activeKeyId.isNotBlank() -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            device.blocked -> MaterialTheme.colorScheme.error
                            device.activeKeyId.isNotBlank() -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = buildString {
                    append("ID: ${device.deviceId}")
                    if (device.androidVersion.isNotBlank()) append(" • ${device.androidVersion}")
                    if (device.appVersion.isNotBlank()) append(" • v${device.appVersion}")
                    append(" • Seen $seenLabel")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (hasActiveUserKey) {
                val keyDesc = if (activeKeyLabel.isNotBlank()) {
                    "Active Key: $activeKeyLabel (${device.activeKeyId.take(10)})"
                } else {
                    "Active Key ID: ${device.activeKeyId}"
                }
                Text(
                    text = keyDesc,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasActiveUserKey && !device.blocked) {
                    FilledTonalButton(
                        onClick = onDestroyActiveKey,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("kick_device_${device.deviceId}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GppBad,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Destroy Key", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                OutlinedButton(
                    onClick = onToggleBlock,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("block_device_${device.deviceId}")
                ) {
                    Icon(
                        imageVector = if (device.blocked) Icons.Rounded.CheckCircle else Icons.Rounded.Block,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (device.blocked) "Unblock" else "Block",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_device_${device.deviceId}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Remove device record",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyStateCard(message: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
    }
}

@Composable
private fun CloudErrorCard(message: String) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
