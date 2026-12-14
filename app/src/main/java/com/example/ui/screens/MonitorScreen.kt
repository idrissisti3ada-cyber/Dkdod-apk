package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.AppCaseMode
import com.example.domain.CodeDistributionMode
import com.example.domain.NormalizedRegion
import com.example.domain.ProcessingSpeed
import com.example.ui.MainUiState
import com.example.ui.theme.InstagramRose
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WhatsAppGreen

@Composable
fun MonitorScreen(
    uiState: MainUiState,
    onSelectCaseMode: (AppCaseMode) -> Unit,
    onSelectSpeed: (ProcessingSpeed) -> Unit,
    onSelectDistributionMode: (CodeDistributionMode) -> Unit,
    onClearNoRepeatHistory: () -> Unit,
    onToggleWhatsApp: () -> Unit,
    onToggleInstagram: () -> Unit,
    onToggleMonitoringActive: () -> Unit,
    onToggleContinuousOcr: () -> Unit,
    onOpenMainRegionPicker: () -> Unit,
    onClearMainRegion: () -> Unit,
    onSetCustomCodeOrder: (List<Int>) -> Unit,
    onOpenSetupGuide: () -> Unit,
    onOpenModeFloatingBrowser: (AppCaseMode) -> Unit,
    onOpenBrowsersTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val prefs = uiState.preferences
    val perms = uiState.permissionStatus
    val activeMode = prefs.activeCaseMode

    val accentPrimary by animateColorAsState(
        targetValue = when (activeMode) {
            AppCaseMode.MYCODE_G7F -> MaterialTheme.colorScheme.primary
            AppCaseMode.GARENA_CODE -> MaterialTheme.colorScheme.secondary
            AppCaseMode.BOTH -> Color(0xFF8B5CF6)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "accent_primary"
    )

    val matchingOpenTabs = uiState.openBrowserTabs.count { tab ->
        when (activeMode) {
            AppCaseMode.MYCODE_G7F -> tab.isShop2Game
            AppCaseMode.GARENA_CODE -> tab.isGarenaReward
            AppCaseMode.BOTH -> tab.isShop2Game || tab.isGarenaReward
        }
    }

    var guideExpanded by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accentPrimary.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(size.width * 0.85f, size.height * 0.06f),
                        radius = size.width * 0.65f
                    ),
                    radius = size.width * 0.65f,
                    center = Offset(size.width * 0.85f, size.height * 0.06f)
                )
            },
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Clean Hero Card: Case Switcher + Live Status + Quick Floating Launch
            item {
                CaseHubHeroCard(
                    activeMode = activeMode,
                    accentColor = accentPrimary,
                    hasAnyWatcherEnabled = prefs.hasAnyAppEnabled || prefs.continuousOcrActive,
                    monitoringActive = prefs.monitoringActive,
                    allPermissionsGranted = perms.allCoreGranted,
                    matchingOpenTabs = matchingOpenTabs,
                    totalOpenTabs = uiState.openBrowserTabs.size,
                    onSelectMode = onSelectCaseMode,
                    onToggleMonitoringActive = onToggleMonitoringActive,
                    onOpenFloatingForCase = {
                        when (activeMode) {
                            AppCaseMode.MYCODE_G7F -> onOpenModeFloatingBrowser(AppCaseMode.MYCODE_G7F)
                            AppCaseMode.GARENA_CODE -> onOpenModeFloatingBrowser(AppCaseMode.GARENA_CODE)
                            AppCaseMode.BOTH -> {
                                onOpenModeFloatingBrowser(AppCaseMode.MYCODE_G7F)
                                onOpenModeFloatingBrowser(AppCaseMode.GARENA_CODE)
                            }
                        }
                    },
                    onOpenBrowsersTab = onOpenBrowsersTab
                )
            }

            if (!perms.allCoreGranted) {
                item {
                    SetupMissingBanner(
                        missingCount = perms.missingCoreCount,
                        onOpenSetupGuide = onOpenSetupGuide
                    )
                }
            }

            // 2. Speed & Page Distribution Engine Card
            item {
                EngineTuningCard(
                    processingSpeed = prefs.processingSpeed,
                    distributionMode = prefs.distributionMode,
                    noRepeatProcessedCount = uiState.noRepeatProcessedCount,
                    accentColor = accentPrimary,
                    onSelectSpeed = onSelectSpeed,
                    onSelectDistributionMode = onSelectDistributionMode,
                    onClearNoRepeatHistory = onClearNoRepeatHistory
                )
            }

            // 3. Target Watchers (WhatsApp, Instagram, Continuous OCR + Area ROI)
            item {
                WatchersAndRegionCard(
                    whatsAppEnabled = prefs.whatsAppEnabled,
                    whatsAppInstalled = uiState.whatsAppInstalled,
                    instagramEnabled = prefs.instagramEnabled,
                    instagramInstalled = uiState.instagramInstalled,
                    continuousOcrActive = prefs.continuousOcrActive,
                    region = prefs.mainWatchRegion,
                    accentColor = accentPrimary,
                    onToggleWhatsApp = onToggleWhatsApp,
                    onToggleInstagram = onToggleInstagram,
                    onToggleContinuousOcr = onToggleContinuousOcr,
                    onPickArea = onOpenMainRegionPicker,
                    onClearArea = onClearMainRegion
                )
            }

            // 4. Code Priority Order Card
            item {
                CustomCodeOrderCard(
                    customOrder = prefs.customCodeOrder,
                    accentColor = accentPrimary,
                    onApplyOrder = onSetCustomCodeOrder
                )
            }

            // 5. Collapsible Bubble Controls & Rules Guide
            item {
                CollapsibleBubbleGuideCard(
                    activeMode = activeMode,
                    accentColor = accentPrimary,
                    expanded = guideExpanded,
                    onToggleExpand = { guideExpanded = !guideExpanded }
                )
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun CaseHubHeroCard(
    activeMode: AppCaseMode,
    accentColor: Color,
    hasAnyWatcherEnabled: Boolean,
    monitoringActive: Boolean,
    allPermissionsGranted: Boolean,
    matchingOpenTabs: Int,
    totalOpenTabs: Int,
    onSelectMode: (AppCaseMode) -> Unit,
    onToggleMonitoringActive: () -> Unit,
    onOpenFloatingForCase: () -> Unit,
    onOpenBrowsersTab: () -> Unit
) {
    val statusColor = when {
        !allPermissionsGranted -> WarningAmber
        hasAnyWatcherEnabled && monitoringActive -> accentColor
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val statusText = when {
        !allPermissionsGranted -> stringResource(R.string.status_setup_needed)
        hasAnyWatcherEnabled && monitoringActive -> stringResource(R.string.status_active)
        hasAnyWatcherEnabled -> stringResource(R.string.status_paused)
        else -> stringResource(R.string.status_idle)
    }

    val caseDescription = when (activeMode) {
        AppCaseMode.MYCODE_G7F -> stringResource(R.string.mycode_g7f_tagline)
        AppCaseMode.GARENA_CODE -> stringResource(R.string.garena_code_tagline)
        AppCaseMode.BOTH -> stringResource(R.string.both_mode_tagline)
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, accentColor.copy(alpha = 0.55f)),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Top Status + Pause/Resume
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = statusColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = statusColor,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (hasAnyWatcherEnabled) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier
                            .clip(CircleShape)
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onToggleMonitoringActive)
                            .testTag("hero_pause_resume_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (monitoringActive) Icons.Rounded.PauseCircle else Icons.Rounded.PlayCircle,
                                contentDescription = if (monitoringActive) "Pause bubble" else "Resume bubble",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (monitoringActive) "Pause" else "Resume",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Clear 3-Way Case Selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Active Case",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CasePillOption(
                            label = "Shop2Game",
                            subLabel = "15–16 Digits",
                            icon = Icons.Rounded.Bolt,
                            selected = activeMode == AppCaseMode.MYCODE_G7F,
                            selectedColor = MaterialTheme.colorScheme.primary,
                            testTag = "mode_switch_mycode_g7f",
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectMode(AppCaseMode.MYCODE_G7F) }
                        )
                        CasePillOption(
                            label = "Garena FF",
                            subLabel = "12-Char",
                            icon = Icons.Rounded.SportsEsports,
                            selected = activeMode == AppCaseMode.GARENA_CODE,
                            selectedColor = MaterialTheme.colorScheme.secondary,
                            testTag = "mode_switch_garena_code",
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectMode(AppCaseMode.GARENA_CODE) }
                        )
                        CasePillOption(
                            label = "Both",
                            subLabel = "Dual Route",
                            icon = Icons.Rounded.AutoAwesome,
                            selected = activeMode == AppCaseMode.BOTH,
                            selectedColor = Color(0xFF7C3AED),
                            testTag = "mode_switch_both",
                            modifier = Modifier.weight(1f),
                            onClick = { onSelectMode(AppCaseMode.BOTH) }
                        )
                    }
                }
                Text(
                    text = caseDescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Quick Floating Window Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onOpenFloatingForCase,
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quick_open_floating_${activeMode.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PictureInPictureAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when (activeMode) {
                            AppCaseMode.MYCODE_G7F -> "Float shop2game"
                            AppCaseMode.GARENA_CODE -> "Float reward.ff"
                            AppCaseMode.BOTH -> "Float Both Pages"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onOpenBrowsersTab,
                    modifier = Modifier.testTag("quick_open_browsers_tab")
                ) {
                    Text(
                        text = if (totalOpenTabs > 0) "Pages ($matchingOpenTabs/$totalOpenTabs)" else "Profiles"
                    )
                }
            }
        }
    }
}

@Composable
private fun CasePillOption(
    label: String,
    subLabel: String,
    icon: ImageVector,
    selected: Boolean,
    selectedColor: Color,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) selectedColor else Color.Transparent,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (selected) Color.White.copy(alpha = 0.86f) else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun EngineTuningCard(
    processingSpeed: ProcessingSpeed,
    distributionMode: CodeDistributionMode,
    noRepeatProcessedCount: Int,
    accentColor: Color,
    onSelectSpeed: (ProcessingSpeed) -> Unit,
    onSelectDistributionMode: (CodeDistributionMode) -> Unit,
    onClearNoRepeatHistory: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Speed Preset
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Processing Speed (S2G & Garena)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProcessingSpeed.entries.forEach { speed ->
                        val selected = processingSpeed == speed
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) accentColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) accentColor else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .minimumInteractiveComponentSize()
                                .clickable { onSelectSpeed(speed) }
                                .testTag("speed_option_${speed.id}")
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = speed.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                Text(
                    text = "${processingSpeed.label}: ${processingSpeed.summary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Distribution Mode
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AllInclusive,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Code Distribution",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (distributionMode == CodeDistributionMode.FILL_ALL_NO_REPEAT && noRepeatProcessedCount > 0) {
                        Surface(
                            shape = CircleShape,
                            color = accentColor.copy(alpha = 0.14f),
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onClearNoRepeatHistory)
                                .testTag("reset_norepeat_history_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "Reset processed history",
                                    tint = accentColor,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "$noRepeatProcessedCount • Reset",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accentColor,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CodeDistributionMode.entries.forEach { mode ->
                        val selected = distributionMode == mode
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) accentColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) accentColor else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .minimumInteractiveComponentSize()
                                .clickable { onSelectDistributionMode(mode) }
                                .testTag("dist_mode_${mode.id}")
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) accentColor else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                Text(
                    text = distributionMode.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun WatchersAndRegionCard(
    whatsAppEnabled: Boolean,
    whatsAppInstalled: Boolean,
    instagramEnabled: Boolean,
    instagramInstalled: Boolean,
    continuousOcrActive: Boolean,
    region: NormalizedRegion?,
    accentColor: Color,
    onToggleWhatsApp: () -> Unit,
    onToggleInstagram: () -> Unit,
    onToggleContinuousOcr: () -> Unit,
    onPickArea: () -> Unit,
    onClearArea: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Watchers & Screen Area",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            CompactWatcherRow(
                title = stringResource(R.string.app_whatsapp_title),
                subtitle = if (whatsAppInstalled) "Installed • Chats & Groups" else "WhatsApp & Business",
                icon = Icons.Rounded.ChatBubble,
                iconTint = WhatsAppGreen,
                checked = whatsAppEnabled,
                testTag = "toggle_whatsapp_card",
                onToggle = onToggleWhatsApp
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            CompactWatcherRow(
                title = stringResource(R.string.app_instagram_title),
                subtitle = if (instagramInstalled) "Installed • DMs & Channels" else "Direct Messages & Channels",
                icon = Icons.Rounded.CameraAlt,
                iconTint = InstagramRose,
                checked = instagramEnabled,
                testTag = "toggle_instagram_card",
                onToggle = onToggleInstagram
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            CompactWatcherRow(
                title = "Continuous OCR Watcher",
                subtitle = "Detects only NEW codes appearing after activation (Triple-tap bubble)",
                icon = Icons.Rounded.CenterFocusStrong,
                iconTint = accentColor,
                checked = continuousOcrActive,
                testTag = "switch_continuous_ocr",
                onToggle = onToggleContinuousOcr
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // ROI Area Selector
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CropFree,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (region == null) {
                            "Watch Area: Full Screen"
                        } else {
                            "Area (${region.watcherKind.label}): ${(region.left * 100).toInt()}%,${(region.top * 100).toInt()}% → ${(region.right * 100).toInt()}%,${(region.bottom * 100).toInt()}%"
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = onPickArea,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pick_main_region_button")
                    ) {
                        Text("Select Watch Area")
                    }
                    if (region != null) {
                        OutlinedButton(
                            onClick = onClearArea,
                            modifier = Modifier.testTag("clear_main_region_button")
                        ) {
                            Text("Full Screen")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactWatcherRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color,
    checked: Boolean,
    testTag: String,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconTint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = { onToggle() },
            modifier = Modifier.minimumInteractiveComponentSize()
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomCodeOrderCard(
    customOrder: List<Int>,
    accentColor: Color,
    onApplyOrder: (List<Int>) -> Unit
) {
    val context = LocalContext.current
    var orderText by remember { mutableStateOf(customOrder.joinToString(", ")) }
    var slotCount by remember { mutableStateOf((customOrder.maxOrNull() ?: 3).coerceIn(2, 12)) }

    LaunchedEffect(customOrder) {
        val formatted = customOrder.joinToString(", ")
        if (formatted.isNotEmpty()) {
            orderText = formatted
        }
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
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
                    imageVector = Icons.Rounded.FormatListNumbered,
                    contentDescription = null,
                    tint = accentColor
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Code Priority Order",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (customOrder.isEmpty()) {
                            "Natural order: Page 1 ← #1, Page 2 ← #2, Page 3 ← #3"
                        } else {
                            customOrder.mapIndexed { pageIdx, codeIdx ->
                                "P${pageIdx + 1} ← #$codeIdx"
                            }.joinToString(" • ")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (customOrder.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else accentColor
                    )
                }
            }

            OutlinedTextField(
                value = orderText,
                onValueChange = { orderText = it },
                label = { Text("Priority order (e.g. 3, 1, 2)") },
                placeholder = { Text("Empty = 1, 2, 3...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_code_order_input")
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Preset count ($slotCount):",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = { if (slotCount > 2) slotCount-- }) { Text("-1") }
                TextButton(onClick = { if (slotCount < 20) slotCount++ }) { Text("+1") }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = customOrder.isEmpty(),
                    onClick = {
                        orderText = ""
                        onApplyOrder(emptyList())
                    },
                    label = { Text("Natural (1..N)") }
                )
                FilterChip(
                    selected = false,
                    onClick = {
                        val rev = (slotCount downTo 1).toList()
                        orderText = rev.joinToString(", ")
                        onApplyOrder(rev)
                    },
                    label = { Text("Reverse ($slotCount..1)") }
                )
                FilterChip(
                    selected = customOrder.isNotEmpty(),
                    onClick = {
                        val parsed = orderText
                            .split(',', ' ', '-', '>')
                            .mapNotNull { it.trim().toIntOrNull() }
                            .filter { it > 0 }
                            .distinct()
                        onApplyOrder(parsed)
                        Toast.makeText(
                            context,
                            if (parsed.isEmpty()) "Reset to natural order" else "Saved priority: ${parsed.joinToString(" → ")}",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    label = { Text("Save Priority") },
                    modifier = Modifier.testTag("save_custom_code_order_button")
                )
            }
        }
    }
}

@Composable
private fun SetupMissingBanner(
    missingCount: Int,
    onOpenSetupGuide: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = WarningAmber.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = WarningAmber
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.setup_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$missingCount permission(s) needed to watch & auto-redeem.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onOpenSetupGuide,
                modifier = Modifier.testTag("open_setup_guide_button")
            ) {
                Text("Setup")
            }
        }
    }
}

@Composable
private fun CollapsibleBubbleGuideCard(
    activeMode: AppCaseMode,
    accentColor: Color,
    expanded: Boolean,
    onToggleExpand: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onToggleExpand)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DocumentScanner,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Bubble Gestures & Case Rules",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                val modeLine = when (activeMode) {
                    AppCaseMode.MYCODE_G7F -> "• MyCodeG7f: 15–16 digit numeric codes → shop2game.com"
                    AppCaseMode.GARENA_CODE -> "• garenaCode: 12-char A–Z & 0–9 → reward.ff.garena.com"
                    AppCaseMode.BOTH -> "• Both: routes 15–16 digit codes to s2g & 12-char codes to reward.ff"
                }
                Text(
                    text = "$modeLine\n" +
                        "• 1-Tap Bubble: Pause / Resume\n" +
                        "• 2-Tap Bubble: Instant Screen OCR\n" +
                        "• 3-Tap Bubble: Continuous OCR Watcher (new codes only)\n" +
                        "• Long-Press Bubble: Select Watch Area (ROI)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
        }
    }
}
