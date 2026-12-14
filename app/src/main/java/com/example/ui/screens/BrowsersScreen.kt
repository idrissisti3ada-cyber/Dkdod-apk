package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Minimize
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.BrowserProfile
import com.example.service.FloatingBrowserTabInfo
import com.example.ui.MainUiState
import com.example.util.BrowserHelper
import com.example.util.InstalledBrowserInfo

@Composable
fun BrowsersScreen(
    uiState: MainUiState,
    onOpenFloatingBrowser: (url: String, slotIndex: Int, profilePkg: String?, profileLabel: String) -> Unit,
    onAddProfile: (name: String, defaultUrl: String) -> Unit,
    onDeleteProfile: (profileId: String) -> Unit,
    onLaunchPhoneBrowser: (packageName: String, url: String) -> Unit,
    onRestoreTab: (slotIndex: Int, tabId: Int) -> Unit,
    onMinimizeTab: (slotIndex: Int, tabId: Int) -> Unit,
    onCloseTab: (slotIndex: Int, tabId: Int) -> Unit,
    onCloseAllTabs: () -> Unit,
    onAutoRedeemChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activeDefaultUrl = BrowserHelper.defaultUrlFor(uiState.preferences.activeCaseMode)
    var targetUrl by remember { mutableStateOf(activeDefaultUrl) }
    var newProfileName by remember { mutableStateOf("") }
    val profiles = uiState.preferences.browserProfiles

    LaunchedEffect(activeDefaultUrl) {
        if (targetUrl == BrowserHelper.SHOP2GAME_URL || targetUrl == BrowserHelper.GARENA_REWARD_URL) {
            targetUrl = activeDefaultUrl
        }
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
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.browsers_title),
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Text(
                        text = stringResource(R.string.browsers_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Multi-Profile Isolated Accounts Card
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
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Isolated Account Profiles (${profiles.size}/8)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Each profile has separate cookies & login session so you can float multiple Shop2Game or Reward.FF accounts simultaneously.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        profiles.forEach { profile ->
                            ProfileRowCard(
                                profile = profile,
                                canDelete = profiles.size > 1,
                                onOpenShop2Game = {
                                    onOpenFloatingBrowser(
                                        BrowserHelper.SHOP2GAME_URL,
                                        profile.slotIndex,
                                        null,
                                        profile.name
                                    )
                                },
                                onOpenRewardFf = {
                                    onOpenFloatingBrowser(
                                        BrowserHelper.GARENA_REWARD_URL,
                                        profile.slotIndex,
                                        null,
                                        profile.name
                                    )
                                },
                                onDelete = { onDeleteProfile(profile.id) }
                            )
                        }

                        if (profiles.size < 8) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = newProfileName,
                                    onValueChange = { newProfileName = it },
                                    label = { Text("New Profile Name") },
                                    placeholder = { Text("e.g. Account 3") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("new_profile_name_input")
                                )
                                Button(
                                    onClick = {
                                        val clean = newProfileName.trim()
                                        if (clean.isEmpty()) {
                                            Toast.makeText(context, "Enter a profile name", Toast.LENGTH_SHORT).show()
                                        } else {
                                            onAddProfile(clean, targetUrl)
                                            newProfileName = ""
                                        }
                                    },
                                    modifier = Modifier.testTag("add_profile_button")
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Add")
                                }
                            }
                        }
                    }
                }
            }

            // Custom URL Launcher & Auto-Redeem Setting Card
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
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = targetUrl.contains("shop2game", ignoreCase = true),
                                onClick = { targetUrl = BrowserHelper.SHOP2GAME_URL },
                                label = { Text("shop2game.com") },
                                modifier = Modifier.testTag("preset_shop2game")
                            )
                            FilterChip(
                                selected = targetUrl.contains("ff.garena", ignoreCase = true),
                                onClick = { targetUrl = BrowserHelper.GARENA_REWARD_URL },
                                label = { Text("reward.ff.garena.com") },
                                modifier = Modifier.testTag("preset_reward_ff")
                            )
                        }

                        OutlinedTextField(
                            value = targetUrl,
                            onValueChange = { targetUrl = it },
                            label = { Text("Custom URL (Default Profile)") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(imageVector = Icons.Rounded.Language, contentDescription = null)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("browser_url_input")
                        )

                        Button(
                            onClick = {
                                val firstProfile = profiles.firstOrNull()
                                onOpenFloatingBrowser(
                                    targetUrl,
                                    firstProfile?.slotIndex ?: 0,
                                    null,
                                    firstProfile?.name ?: "Main Profile"
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("open_new_floating_browser_button")
                        ) {
                            Icon(imageVector = Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.open_floating_browser))
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.setting_autoredeem_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = stringResource(R.string.setting_autoredeem_desc),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = uiState.preferences.autoRedeemShop2Game,
                                onCheckedChange = onAutoRedeemChange,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("switch_auto_redeem_shop2game")
                            )
                        }
                    }
                }
            }

            // Active Floating Pages across ALL Profiles
            if (uiState.openBrowserTabs.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Active Floating Pages (${uiState.openBrowserTabs.size})",
                            style = MaterialTheme.typography.titleLarge
                        )
                        TextButton(
                            onClick = onCloseAllTabs,
                            modifier = Modifier.testTag("close_all_browsers_button")
                        ) {
                            Text("Close All", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                items(
                    items = uiState.openBrowserTabs,
                    key = { "${it.slotIndex}:${it.id}" }
                ) { tab ->
                    ActiveBrowserTabCard(
                        tab = tab,
                        onRestore = { onRestoreTab(tab.slotIndex, tab.id) },
                        onMinimize = { onMinimizeTab(tab.slotIndex, tab.id) },
                        onClose = { onCloseTab(tab.slotIndex, tab.id) }
                    )
                }
            }

            // Installed Phone Browsers
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Your Phone Browsers",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Open with custom User-Agent or launch directly in your installed browser.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (uiState.installedBrowsers.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No external browsers detected. Use the Floating Profiles above.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(
                    items = uiState.installedBrowsers,
                    key = { it.packageName }
                ) { browser ->
                    InstalledBrowserCard(
                        browser = browser,
                        onOpenFloating = {
                            onOpenFloatingBrowser(targetUrl, 0, browser.packageName, browser.appName)
                        },
                        onLaunchExternal = {
                            onLaunchPhoneBrowser(browser.packageName, targetUrl)
                        }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun ProfileRowCard(
    profile: BrowserProfile,
    canDelete: Boolean,
    onOpenShop2Game: () -> Unit,
    onOpenRewardFf: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.PersonOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = profile.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Isolated Slot #${profile.slotIndex + 1}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (canDelete) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete profile",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpenShop2Game,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Float s2g")
                }
                OutlinedButton(
                    onClick = onOpenRewardFf,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Float reward.ff")
                }
            }
        }
    }
}

@Composable
private fun ActiveBrowserTabCard(
    tab: FloatingBrowserTabInfo,
    onRestore: () -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.PictureInPictureAlt,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "[${tab.profileName}] #${tab.id} • ${if (tab.isMinimizedToBubble) "Bubble" else "Open"}${if (tab.isConfirmed) " ✅" else ""}",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = tab.url,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (tab.isMinimizedToBubble) {
                FilledTonalButton(onClick = onRestore) {
                    Text("Restore")
                }
            } else {
                IconButton(onClick = onMinimize) {
                    Icon(imageVector = Icons.Rounded.Minimize, contentDescription = "Minimize to bubble")
                }
            }
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close browser",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun InstalledBrowserCard(
    browser: InstalledBrowserInfo,
    onOpenFloating: () -> Unit,
    onLaunchExternal: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = Icons.Rounded.OpenInBrowser, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = browser.appName, style = MaterialTheme.typography.titleMedium)
                    Text(text = browser.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpenFloating,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("floating_browser_${browser.packageName}")
                ) {
                    Icon(imageVector = Icons.Rounded.PictureInPictureAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Floating")
                }

                OutlinedButton(
                    onClick = onLaunchExternal,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("launch_browser_${browser.packageName}")
                ) {
                    Icon(imageVector = Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open App")
                }
            }
        }
    }
}
