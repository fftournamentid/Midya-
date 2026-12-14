package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.preferences.AppThemeMode
import com.example.ui.components.CompactBottomBar
import com.example.ui.components.CompactTopBar
import com.example.ui.components.MainTab
import com.example.ui.components.PermissionRationaleDialog
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LinkScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ShareScreen
import com.example.ui.theme.LocalMediaSaverColors
import com.example.ui.theme.MediaSaverTheme
import com.example.ui.viewmodel.LibraryViewModel
import com.example.ui.viewmodel.LinkViewModel
import com.example.ui.viewmodel.SettingsViewModel
import com.example.ui.viewmodel.ShareViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single-activity host for MediaSaver supporting edge-to-edge layout and incoming ACTION_SEND links.
 */
class MainActivity : ComponentActivity() {

    private val incomingSharedText = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        extractSharedIntent(intent)

        val app = application as MediaSaverApp
        setContent {
            val sharedText by incomingSharedText.asStateFlow().collectAsStateWithLifecycle()
            MediaSaverRoot(
                app = app,
                sharedText = sharedText,
                onConsumeSharedText = { incomingSharedText.value = null },
                onSystemBarStyleChange = { darkStatusBar, darkNavBar ->
                    enableEdgeToEdge(
                        statusBarStyle = if (darkStatusBar) {
                            SystemBarStyle.dark(Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                        },
                        navigationBarStyle = if (darkNavBar) {
                            SystemBarStyle.dark(Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                        }
                    )
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractSharedIntent(intent)
    }

    private fun extractSharedIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                incomingSharedText.value = text
            }
        }
    }
}

@Composable
private fun MediaSaverRoot(
    app: MediaSaverApp,
    sharedText: String?,
    onConsumeSharedText: () -> Unit,
    onSystemBarStyleChange: (darkStatusBar: Boolean, darkNavBar: Boolean) -> Unit
) {
    val settingsViewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.factory(app.repository, app.downloadEngine)
    )
    val linkViewModel: LinkViewModel = viewModel(
        factory = LinkViewModel.factory(app.linkChecker, app.downloadEngine)
    )
    val shareViewModel: ShareViewModel = viewModel(
        factory = ShareViewModel.factory(
            app.nearbyTransferManager,
            app.wifiDirectTransferManager
        )
    )
    val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.factory(
            app.repository,
            app.downloadEngine,
            app.nearbyTransferManager,
            app.wifiDirectTransferManager,
            app.storageManager
        )
    )

    val settings by settingsViewModel.settings.collectAsStateWithLifecycle()
    val libraryState by libraryViewModel.uiState.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(MainTab.LINK) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    // Route incoming ACTION_SEND text directly to the Link tab and run checks
    LaunchedEffect(sharedText) {
        if (!sharedText.isNullOrBlank()) {
            showSettings = false
            currentTab = MainTab.LINK
            linkViewModel.handleSharedText(sharedText)
            onConsumeSharedText()
        }
    }

    val isDarkTheme = when (settings.themeMode) {
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    MediaSaverTheme(
        themeStyle = settings.themeStyle,
        themeMode = settings.themeMode
    ) {
        val extended = LocalMediaSaverColors.current
        LaunchedEffect(extended.isTopBarDark, isDarkTheme) {
            onSystemBarStyleChange(extended.isTopBarDark, isDarkTheme)
        }

        val context = LocalContext.current
        var pendingDownloadAction by remember { mutableStateOf<(() -> Unit)?>(null) }
        var showPermissionRationale by remember { mutableStateOf(false) }

        val downloadPermLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions()
        ) {
            // Proceed even if notifications were declined; storage permission handled gracefully
            pendingDownloadAction?.invoke()
            pendingDownloadAction = null
        }

        fun requiredDownloadPermissions(): List<String> {
            val perms = mutableListOf<String>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                perms += Manifest.permission.POST_NOTIFICATIONS
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                perms += Manifest.permission.WRITE_EXTERNAL_STORAGE
            }
            return perms.filter {
                ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
            }
        }

        fun requestDownloadPermissionsAndRun(action: () -> Unit) {
            val missing = requiredDownloadPermissions()
            if (missing.isEmpty()) {
                action()
            } else {
                pendingDownloadAction = action
                showPermissionRationale = true
            }
        }

        if (showPermissionRationale) {
            val message = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                stringResource(R.string.perm_notification_reason)
            } else {
                stringResource(R.string.perm_storage_reason)
            }
            PermissionRationaleDialog(
                title = stringResource(R.string.perm_download_title),
                message = message,
                onContinue = {
                    showPermissionRationale = false
                    downloadPermLauncher.launch(requiredDownloadPermissions().toTypedArray())
                },
                onDismiss = {
                    showPermissionRationale = false
                    pendingDownloadAction?.invoke()
                    pendingDownloadAction = null
                }
            )
        }

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                CompactTopBar(
                    title = if (showSettings) {
                        stringResource(R.string.settings_title)
                    } else {
                        stringResource(R.string.app_name)
                    },
                    showBack = showSettings,
                    onBackClick = { showSettings = false },
                    showSettings = !showSettings,
                    onSettingsClick = { showSettings = true }
                )
            },
            bottomBar = {
                if (!showSettings) {
                    CompactBottomBar(
                        selectedTab = currentTab,
                        activeBadgeCount = libraryState.activeItems.size,
                        onSelectTab = { currentTab = it }
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (showSettings) {
                    SettingsScreen(
                        viewModel = settingsViewModel,
                        onNavigateBack = { showSettings = false }
                    )
                } else {
                    Crossfade(
                        targetState = currentTab,
                        label = "main_tab_crossfade"
                    ) { tab ->
                        when (tab) {
                            MainTab.LINK -> LinkScreen(
                                viewModel = linkViewModel,
                                onRequestDownloadPermissionAndRun = { action ->
                                    requestDownloadPermissionsAndRun(action)
                                },
                                onOpenLibrary = { currentTab = MainTab.LIBRARY }
                            )
                            MainTab.SHARE -> ShareScreen(viewModel = shareViewModel)
                            MainTab.LIBRARY -> LibraryScreen(viewModel = libraryViewModel)
                        }
                    }
                }
            }
        }
    }
}
