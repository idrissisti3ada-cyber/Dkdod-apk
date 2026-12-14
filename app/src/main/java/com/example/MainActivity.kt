package com.example

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.outlined.AdsClick
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.AdsClick
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.domain.AppCaseMode
import com.example.ui.MainViewModel
import com.example.ui.components.SetupWizardDialog
import com.example.ui.components.TutorialCategory
import com.example.ui.components.TutorialGuideDialog
import com.example.ui.screens.AdminScreen
import com.example.ui.screens.BrowsersScreen
import com.example.ui.screens.KeyGateScreen
import com.example.ui.screens.MonitorScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TeamCodeScreen
import com.example.ui.theme.MyCodeG7fTheme
import com.example.util.BrowserHelper
import com.example.util.PermissionHelper

const val ROUTE_CASES = "cases"
const val ROUTE_TEAMCODE = "teamcode"
const val ROUTE_BROWSERS = "browsers"
const val ROUTE_SETTINGS = "settings"
const val ROUTE_ADMIN = "admin"

private data class NavItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val mainNavItems = listOf(
    NavItem(
        route = ROUTE_CASES,
        labelRes = R.string.nav_codes,
        selectedIcon = Icons.Rounded.Bolt,
        unselectedIcon = Icons.Outlined.Bolt,
        testTag = "nav_cases"
    ),
    NavItem(
        route = ROUTE_TEAMCODE,
        labelRes = R.string.nav_teamcode,
        selectedIcon = Icons.Rounded.AdsClick,
        unselectedIcon = Icons.Outlined.AdsClick,
        testTag = "nav_teamcode"
    ),
    NavItem(
        route = ROUTE_BROWSERS,
        labelRes = R.string.nav_browsers,
        selectedIcon = Icons.Rounded.Language,
        unselectedIcon = Icons.Outlined.Language,
        testTag = "nav_browsers"
    ),
    NavItem(
        route = ROUTE_SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings"
    )
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyCodeG7fTheme {
                MyCodeHubRoot()
            }
        }
    }
}

@Composable
fun MyCodeHubRoot(
    viewModel: MainViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val devicesState by viewModel.adminDevicesState.collectAsStateWithLifecycle()
    val cloudKeysState by viewModel.adminKeysState.collectAsStateWithLifecycle()

    LaunchedEffect(uiState.shouldSilentExit) {
        if (uiState.shouldSilentExit) {
            (context as? Activity)?.finishAndRemoveTask()
        }
    }

    if (uiState.shouldSilentExit) {
        return
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (!uiState.hasValidAccess) {
        KeyGateScreen(
            isExpired = uiState.preferences.lockReasonExpired,
            isRevoked = uiState.preferences.lockReasonRevoked,
            isBlocked = uiState.preferences.lockReasonBlocked,
            isSubmitting = uiState.isSubmittingKey,
            errorMessage = uiState.keyInputError,
            onKeyChange = { viewModel.clearKeyInputError() },
            onSubmitKey = { viewModel.submitAccessKey(it) }
        )
        return
    }

    val navController = rememberNavController()
    var showTutorialGuide by remember { mutableStateOf(false) }
    var tutorialInitialCategory by remember { mutableStateOf(TutorialCategory.ALL) }

    val postNotificationsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    val requestPostNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            postNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.refreshPermissions()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_CASES

    LaunchedEffect(uiState.preferences.isAdmin, currentRoute) {
        if (!uiState.preferences.isAdmin && currentRoute == ROUTE_ADMIN) {
            navController.navigate(ROUTE_CASES) {
                popUpTo(navController.graph.findStartDestination().id) {
                    inclusive = false
                }
                launchSingleTop = true
            }
        }
    }

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar {
                        mainNavItems.forEach { item ->
                            val selected = currentRoute == item.route
                            val label = stringResource(item.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail {
                        mainNavItems.forEach { item ->
                            val selected = currentRoute == item.route
                            val label = stringResource(item.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                        if (uiState.preferences.isAdmin) {
                            NavigationRailItem(
                                selected = currentRoute == ROUTE_ADMIN,
                                onClick = { navigateTo(ROUTE_ADMIN) },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Rounded.AdminPanelSettings,
                                        contentDescription = stringResource(R.string.nav_admin)
                                    )
                                },
                                label = { Text(stringResource(R.string.nav_admin)) },
                                modifier = Modifier.testTag("nav_admin")
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )

                        Spacer(modifier = Modifier.width(8.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    tutorialInitialCategory = when (currentRoute) {
                                        ROUTE_TEAMCODE -> TutorialCategory.TEAMCODE
                                        ROUTE_BROWSERS -> TutorialCategory.BROWSERS
                                        ROUTE_SETTINGS -> TutorialCategory.SETTINGS
                                        else -> TutorialCategory.ALL
                                    }
                                    showTutorialGuide = true
                                },
                                shape = CircleShape,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    horizontal = 12.dp,
                                    vertical = 6.dp
                                ),
                                modifier = Modifier.testTag("open_tutorial_guide_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.guide_button_label),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1
                                )
                            }

                            if (uiState.preferences.isAdmin && currentRoute != ROUTE_ADMIN) {
                                FilledTonalButton(
                                    onClick = { navigateTo(ROUTE_ADMIN) },
                                    shape = CircleShape,
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                        horizontal = 12.dp,
                                        vertical = 6.dp
                                    ),
                                    modifier = Modifier.testTag("top_admin_panel_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AdminPanelSettings,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = stringResource(R.string.nav_admin),
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_CASES,
                        modifier = Modifier.weight(1f)
                    ) {
                        composable(ROUTE_CASES) {
                            MonitorScreen(
                                uiState = uiState,
                                onSelectCaseMode = { viewModel.selectCaseMode(it) },
                                onSelectSpeed = { viewModel.setProcessingSpeed(it) },
                                onSelectDistributionMode = { viewModel.setDistributionMode(it) },
                                onClearNoRepeatHistory = { viewModel.clearNoRepeatHistory() },
                                onToggleWhatsApp = { viewModel.toggleWhatsApp() },
                                onToggleInstagram = { viewModel.toggleInstagram() },
                                onToggleMonitoringActive = { viewModel.toggleMonitoringActive() },
                                onToggleContinuousOcr = { viewModel.toggleContinuousOcr() },
                                onOpenMainRegionPicker = { viewModel.openMainRegionPicker() },
                                onClearMainRegion = { viewModel.clearMainRegion() },
                                onSetCustomCodeOrder = { viewModel.setCustomCodeOrder(it) },
                                onOpenSetupGuide = { viewModel.openSetupWizard() },
                                onOpenModeFloatingBrowser = { mode ->
                                    val firstProfile = uiState.preferences.browserProfiles.firstOrNull()
                                    val url = if (mode == AppCaseMode.GARENA_CODE) {
                                        BrowserHelper.GARENA_REWARD_URL
                                    } else {
                                        BrowserHelper.SHOP2GAME_URL
                                    }
                                    viewModel.openFloatingBrowser(
                                        url = url,
                                        slotIndex = firstProfile?.slotIndex ?: 0,
                                        profilePackage = null,
                                        profileLabel = firstProfile?.name ?: "Main Profile"
                                    )
                                },
                                onOpenBrowsersTab = { navigateTo(ROUTE_BROWSERS) }
                            )
                        }

                        composable(ROUTE_TEAMCODE) {
                            TeamCodeScreen(
                                uiState = uiState,
                                onToggleEnabled = { viewModel.toggleTeamCodeEnabled() },
                                onToggleWaiting = { viewModel.toggleTeamCodeWaiting() },
                                onToggleOcrWatcher = { viewModel.toggleTeamCodeOcrWatcher() },
                                onPickCoord = { slot -> viewModel.openTeamCodeCoordPicker(slot) },
                                onUpdateCoord = { slot, coord -> viewModel.updateTeamCodeCoord(slot, coord) },
                                onSetCopyToClickDelay = { delayMs -> viewModel.setTeamCodeCopyToClickDelay(delayMs) },
                                onSetTapDelay = { delayMs -> viewModel.setTeamCodeTapDelay(delayMs) },
                                onTestTapSequence = { viewModel.testTeamCodeTapSequence() },
                                onPickRegion = { viewModel.openTeamCodeRegionPicker() },
                                onClearRegion = { viewModel.clearTeamCodeRegion() }
                            )
                        }

                        composable(ROUTE_BROWSERS) {
                            BrowsersScreen(
                                uiState = uiState,
                                onOpenFloatingBrowser = { url, slotIdx, pkg, label ->
                                    viewModel.openFloatingBrowser(url, slotIdx, pkg, label)
                                },
                                onAddProfile = { name, defaultUrl ->
                                    viewModel.addBrowserProfile(name, defaultUrl)
                                },
                                onDeleteProfile = { profileId ->
                                    viewModel.deleteBrowserProfile(profileId)
                                },
                                onLaunchPhoneBrowser = { pkg, url ->
                                    viewModel.launchPhoneBrowser(pkg, url)
                                },
                                onRestoreTab = { slotIdx, tabId ->
                                    viewModel.restoreBrowserTab(slotIdx, tabId)
                                },
                                onMinimizeTab = { slotIdx, tabId ->
                                    viewModel.minimizeBrowserTab(slotIdx, tabId)
                                },
                                onCloseTab = { slotIdx, tabId ->
                                    viewModel.closeBrowserTab(slotIdx, tabId)
                                },
                                onCloseAllTabs = { viewModel.closeAllBrowserTabs() },
                                onAutoRedeemChange = { viewModel.setAutoRedeemShop2Game(it) }
                            )
                        }

                        composable(ROUTE_SETTINGS) {
                            SettingsScreen(
                                uiState = uiState,
                                onOpenAdminPanel = { navigateTo(ROUTE_ADMIN) },
                                onOpenTutorial = {
                                    tutorialInitialCategory = TutorialCategory.ALL
                                    showTutorialGuide = true
                                },
                                onVibrateChange = { viewModel.setVibrateOnCopy(it) },
                                onSoundChange = { viewModel.setSoundOnCopy(it) },
                                onAutoStartBootChange = { viewModel.setAutoStartOnBoot(it) },
                                onAutoRedeemChange = { viewModel.setAutoRedeemShop2Game(it) },
                                onOpenNotificationAccess = {
                                    PermissionHelper.openNotificationListenerSettings(context)
                                },
                                onOpenAccessibilitySettings = {
                                    PermissionHelper.openAccessibilitySettings(context)
                                },
                                onOpenOverlaySettings = {
                                    PermissionHelper.openOverlaySettings(context)
                                },
                                onRequestBatteryOptimization = {
                                    PermissionHelper.requestIgnoreBatteryOptimizations(context)
                                },
                                onRequestPostNotifications = requestPostNotifications,
                                onLockApp = { viewModel.lockApp() }
                            )
                        }

                        composable(ROUTE_ADMIN) {
                            AdminScreen(
                                uiState = uiState,
                                devicesState = devicesState,
                                cloudKeysState = cloudKeysState,
                                deviceName = viewModel.deviceName,
                                deviceId = viewModel.deviceId,
                                onGenerateKey = { durationSeconds, label ->
                                    viewModel.generateUserKey(durationSeconds, label)
                                },
                                onCopyKey = { viewModel.copyKeyToClipboard(it) },
                                onDestroyKey = { keyId -> viewModel.destroyKeyInVault(keyId) },
                                onDeleteKey = { keyId -> viewModel.deleteGeneratedKey(keyId) },
                                onToggleBlockDevice = { device -> viewModel.toggleBlockDevice(device) },
                                onDestroyDeviceKey = { device -> viewModel.destroyActiveKeyOnDevice(device) },
                                onDeleteDevice = { device -> viewModel.deleteDeviceRecord(device) },
                                onRefreshCloudData = { viewModel.refreshAdminCloudData() },
                                onWipeVaultAndExit = { viewModel.wipeVaultAndExit() },
                                onLockApp = { viewModel.lockApp() }
                            )
                        }
                    }
                }
            }
        }
    }

    if (uiState.showSetupWizard) {
        SetupWizardDialog(
            permissionStatus = uiState.permissionStatus,
            onGrantNotificationAccess = {
                PermissionHelper.openNotificationListenerSettings(context)
            },
            onGrantAccessibilityAccess = {
                PermissionHelper.openAccessibilitySettings(context)
            },
            onGrantOverlay = {
                PermissionHelper.openOverlaySettings(context)
            },
            onGrantBatteryOptimization = {
                PermissionHelper.requestIgnoreBatteryOptimizations(context)
            },
            onGrantPostNotifications = requestPostNotifications,
            onDismiss = { viewModel.dismissSetupWizard() }
        )
    }

    if (showTutorialGuide) {
        TutorialGuideDialog(
            initialCategory = tutorialInitialCategory,
            onDismiss = { showTutorialGuide = false }
        )
    }
}
