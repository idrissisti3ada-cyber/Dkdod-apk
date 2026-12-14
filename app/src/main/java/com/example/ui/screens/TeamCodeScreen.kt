package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdsClick
import androidx.compose.material.icons.rounded.CropFree
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.ScreenCoord
import com.example.domain.TeamCodeConfig
import com.example.ui.MainUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamCodeScreen(
    uiState: MainUiState,
    onToggleEnabled: () -> Unit,
    onToggleWaiting: () -> Unit,
    onToggleOcrWatcher: () -> Unit,
    onPickCoord: (Int) -> Unit,
    onUpdateCoord: (slot: Int, coord: ScreenCoord?) -> Unit,
    onSetCopyToClickDelay: (Long) -> Unit,
    onSetTapDelay: (Long) -> Unit,
    onTestTapSequence: () -> Unit,
    onPickRegion: () -> Unit,
    onClearRegion: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val tc = uiState.preferences.teamCodeConfig
    val teamAccent = Color(0xFFA855F7)

    var x1Text by remember { mutableStateOf(tc.coord1?.x?.toInt()?.toString() ?: "") }
    var y1Text by remember { mutableStateOf(tc.coord1?.y?.toInt()?.toString() ?: "") }
    var x2Text by remember { mutableStateOf(tc.coord2?.x?.toInt()?.toString() ?: "") }
    var y2Text by remember { mutableStateOf(tc.coord2?.y?.toInt()?.toString() ?: "") }
    var guideExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(tc.coord1) {
        x1Text = tc.coord1?.x?.toInt()?.toString() ?: ""
        y1Text = tc.coord1?.y?.toInt()?.toString() ?: ""
    }
    LaunchedEffect(tc.coord2) {
        x2Text = tc.coord2?.x?.toInt()?.toString() ?: ""
        y2Text = tc.coord2?.y?.toInt()?.toString() ?: ""
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(teamAccent.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(size.width * 0.85f, size.height * 0.08f),
                        radius = size.width * 0.65f
                    ),
                    radius = size.width * 0.65f,
                    center = Offset(size.width * 0.85f, size.height * 0.08f)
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
            // 1. TeamCode Hero Card
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        width = if (tc.enabled) 1.5.dp else 1.dp,
                        color = if (tc.enabled) teamAccent.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant
                    ),
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(teamAccent.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AdsClick,
                                    contentDescription = null,
                                    tint = teamAccent,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.nav_teamcode),
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = stringResource(R.string.teamcode_tagline),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = tc.enabled,
                                onCheckedChange = { onToggleEnabled() },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("switch_teamcode_enabled")
                            )
                        }

                        if (tc.enabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val waitBg = if (tc.waitingActive) teamAccent else MaterialTheme.colorScheme.surfaceVariant
                                val waitFg = if (tc.waitingActive) Color.White else MaterialTheme.colorScheme.onSurface
                                Button(
                                    onClick = onToggleWaiting,
                                    colors = ButtonDefaults.buttonColors(containerColor = waitBg, contentColor = waitFg),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("teamcode_wait_toggle")
                                ) {
                                    Text(if (tc.waitingActive) "Text Watch: ON" else "Wait Text: OFF")
                                }

                                val ocrBg = if (tc.continuousOcrActive) teamAccent else MaterialTheme.colorScheme.surfaceVariant
                                val ocrFg = if (tc.continuousOcrActive) Color.White else MaterialTheme.colorScheme.onSurface
                                Button(
                                    onClick = onToggleOcrWatcher,
                                    colors = ButtonDefaults.buttonColors(containerColor = ocrBg, contentColor = ocrFg),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("teamcode_ocr_toggle")
                                ) {
                                    Text(if (tc.continuousOcrActive) "OCR Watch: ON" else "OCR Watch: OFF")
                                }
                            }
                        }
                    }
                }
            }

            // 2. Saved Tap Coordinates & Zero/Ultra-Fast Delay Card
            item {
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.TouchApp,
                                contentDescription = null,
                                tint = teamAccent
                            )
                            Text(
                                text = "Tap Coordinates (#1 & #2)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        CoordSlotEditor(
                            slotNumber = 1,
                            current = tc.coord1,
                            accentColor = teamAccent,
                            xText = x1Text,
                            yText = y1Text,
                            onXChange = { x1Text = it },
                            onYChange = { y1Text = it },
                            onPickFromScreen = { onPickCoord(1) },
                            onSaveManual = {
                                val x = x1Text.toFloatOrNull()
                                val y = y1Text.toFloatOrNull()
                                if (x != null && y != null && x >= 0f && y >= 0f) {
                                    onUpdateCoord(1, ScreenCoord(x, y))
                                    Toast.makeText(context, "Saved Click #1", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onClear = { onUpdateCoord(1, null) }
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        CoordSlotEditor(
                            slotNumber = 2,
                            current = tc.coord2,
                            accentColor = teamAccent,
                            xText = x2Text,
                            yText = y2Text,
                            onXChange = { x2Text = it },
                            onYChange = { y2Text = it },
                            onPickFromScreen = { onPickCoord(2) },
                            onSaveManual = {
                                val x = x2Text.toFloatOrNull()
                                val y = y2Text.toFloatOrNull()
                                if (x != null && y != null && x >= 0f && y >= 0f) {
                                    onUpdateCoord(2, ScreenCoord(x, y))
                                    Toast.makeText(context, "Saved Click #2", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onClear = { onUpdateCoord(2, null) }
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Timer,
                                contentDescription = null,
                                tint = teamAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Copy → Click #1 Delay: ${tc.copyToClickDelayMs} ms",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            TeamCodeConfig.COPY_TO_CLICK_DELAY_OPTIONS.forEach { ms ->
                                FilterChip(
                                    selected = tc.copyToClickDelayMs == ms,
                                    onClick = { onSetCopyToClickDelay(ms) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = teamAccent.copy(alpha = 0.22f),
                                        selectedLabelColor = teamAccent
                                    ),
                                    label = { Text("${ms}ms") },
                                    modifier = Modifier.testTag("teamcode_copy_delay_${ms}ms")
                                )
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Timer,
                                contentDescription = null,
                                tint = teamAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Click #1 → #2 Delay: ${tc.tapDelayMs} ms",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(0L, 10L, 20L, 60L, 120L, 250L, 500L).forEach { ms ->
                                FilterChip(
                                    selected = tc.tapDelayMs == ms,
                                    onClick = { onSetTapDelay(ms) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = teamAccent.copy(alpha = 0.22f),
                                        selectedLabelColor = teamAccent
                                    ),
                                    label = { Text("${ms}ms") },
                                    modifier = Modifier.testTag("teamcode_delay_${ms}ms")
                                )
                            }
                        }

                        Button(
                            onClick = {
                                if (tc.coord1 == null) {
                                    Toast.makeText(context, "Pick Click #1 first", Toast.LENGTH_SHORT).show()
                                } else {
                                    onTestTapSequence()
                                }
                            },
                            enabled = tc.coord1 != null,
                            colors = ButtonDefaults.buttonColors(containerColor = teamAccent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("test_teamcode_taps_button")
                        ) {
                            Text("Test Saved Taps Now")
                        }
                    }
                }
            }

            // 3. TeamCode Watch Area (ROI)
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CropFree,
                                contentDescription = null,
                                tint = teamAccent
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "TeamCode Watch Area",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                val r = tc.watchRegion
                                Text(
                                    text = if (r == null) {
                                        "Full Screen (Triple-tap TC bubble to draw box)"
                                    } else {
                                        "Selected: ${(r.left * 100).toInt()}%,${(r.top * 100).toInt()}% → ${(r.right * 100).toInt()}%,${(r.bottom * 100).toInt()}%"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = onPickRegion,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("pick_teamcode_region_button")
                            ) {
                                Text("Select Area (Triple-tap)")
                            }
                            if (tc.watchRegion != null) {
                                OutlinedButton(onClick = onClearRegion) {
                                    Text("Full Screen")
                                }
                            }
                        }
                    }
                }
            }

            // 4. Collapsible TC Bubble Controls
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { guideExpanded = !guideExpanded }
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
                                tint = teamAccent,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Floating \"TC\" Button Controls",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = if (guideExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (guideExpanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        AnimatedVisibility(visible = guideExpanded) {
                            Text(
                                text = "• 1-Tap: Wait for new 7-digit code → auto-tap Click #1 & #2\n" +
                                    "• 2-Tap #1 / #2: Pick & save Click #1 then Click #2 coordinate\n" +
                                    "• 3-Tap: Draw custom Watch Area\n" +
                                    "• Long-Press: Toggle OCR Watcher (strips up to 8 middle dots like 123........4567)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 10.dp)
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun CoordSlotEditor(
    slotNumber: Int,
    current: ScreenCoord?,
    accentColor: Color,
    xText: String,
    yText: String,
    onXChange: (String) -> Unit,
    onYChange: (String) -> Unit,
    onPickFromScreen: () -> Unit,
    onSaveManual: () -> Unit,
    onClear: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (current != null) {
                    "Click #$slotNumber: (${current.x.toInt()}, ${current.y.toInt()})"
                } else {
                    "Click #$slotNumber: Not set"
                },
                style = MaterialTheme.typography.labelLarge
            )
            Surface(
                shape = CircleShape,
                color = if (current != null) accentColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = if (current != null) "Saved" else "Empty",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (current != null) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = xText,
                onValueChange = { if (it.all(Char::isDigit)) onXChange(it) },
                label = { Text("X") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = yText,
                onValueChange = { if (it.all(Char::isDigit)) onYChange(it) },
                label = { Text("Y") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(onClick = onSaveManual) {
                Text("Set")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onPickFromScreen,
                modifier = Modifier
                    .weight(1f)
                    .testTag("pick_teamcode_coord_$slotNumber")
            ) {
                Text("Pick #$slotNumber on Screen")
            }
            if (current != null) {
                OutlinedButton(onClick = onClear) {
                    Text("Clear")
                }
            }
        }
    }
}
