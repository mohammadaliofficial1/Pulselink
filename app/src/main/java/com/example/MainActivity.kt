package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SpaceDashboard
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SpaceDashboard
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.auth.AuthScreen
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.data.DeviceIdentityStore
import com.example.data.DeviceRegistryRepository
import com.example.data.RealtimeSignalingRepository
import com.example.model.LogSeverity
import com.example.ui.RemotePulseViewModel
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.FilesMediaScreen
import com.example.ui.screens.SetupLogsScreen
import com.example.ui.screens.WebRtcMirrorScreen
import com.example.ui.theme.MyApplicationTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

const val ROUTE_DASHBOARD = "dashboard"
const val ROUTE_FILES = "files"
const val ROUTE_WEBRTC = "webrtc"
const val ROUTE_SETUP = "setup"

private data class NavDestinationItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                AppNavigation()
            }
        }
    }
}

@Composable
fun AppNavigation() {
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            RemotePulseShell(
                currentUserId = user.uid,
                userEmail = user.email
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemotePulseShell(
    currentUserId: String,
    userEmail: String?
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: RemotePulseViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val databaseId = app.getString(R.string.firestore_database_id)
                val firestore = FirebaseFirestore.getInstance(databaseId)
                RemotePulseViewModel(
                    appContext = app,
                    currentUserId = currentUserId,
                    registryRepository = DeviceRegistryRepository(firestore),
                    rtdbRepository = RealtimeSignalingRepository(),
                    identityStore = DeviceIdentityStore(app)
                )
            }
        }
    )

    LaunchedEffect(lifecycleOwner) {
        viewModel.bindLifecycleOwner(lifecycleOwner)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val identity by viewModel.identity.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val rtdbState by viewModel.rtdbState.collectAsStateWithLifecycle()
    val webRtcState by viewModel.webRtcState.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val selectedDirectory by viewModel.selectedDirectory.collectAsStateWithLifecycle()
    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val lastCameraBytes by viewModel.lastCapturedCameraBytes.collectAsStateWithLifecycle()
    val registryState by viewModel.registryState.collectAsStateWithLifecycle()

    // Runtime permission & system contract launchers
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissions()
        viewModel.appendLog(
            "Permissions",
            if (granted) "Camera Granted" else "Camera Denied",
            if (granted) "CameraX P2P capture unlocked" else "User denied camera access",
            if (granted) LogSeverity.SUCCESS else LogSeverity.WARNING
        )
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.any { it }
        viewModel.refreshPermissions()
        scope.launch { viewModel.refreshTelemetryAndPush(syncFirestore = true) }
        viewModel.appendLog(
            "Permissions",
            if (granted) "Location Granted" else "Location Denied",
            if (granted) "Foreground coordinates active in telemetry" else "Location telemetry omitted",
            if (granted) LogSeverity.SUCCESS else LogSeverity.WARNING
        )
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    val safFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.addScopedFolderUri(uri)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.addPickedMediaUri(uri)
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        viewModel.onMediaProjectionResult(result.resultCode, result.data)
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_DASHBOARD

    val destinations = remember {
        listOf(
            NavDestinationItem(ROUTE_DASHBOARD, R.string.nav_dashboard, Icons.Rounded.SpaceDashboard, Icons.Outlined.SpaceDashboard, "nav_dashboard"),
            NavDestinationItem(ROUTE_FILES, R.string.nav_files, Icons.Rounded.Folder, Icons.Outlined.Folder, "nav_files"),
            NavDestinationItem(ROUTE_WEBRTC, R.string.nav_webrtc, Icons.Rounded.Hub, Icons.Outlined.Hub, "nav_webrtc"),
            NavDestinationItem(ROUTE_SETUP, R.string.nav_setup, Icons.Rounded.Security, Icons.Outlined.Security, "nav_setup")
        )
    }

    val openAccessibilitySettings = {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    val requestNotifications = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val requestLocation = {
        locationPermissionLauncher.launch(
            arrayOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge
                        )
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        destinations.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(item.route) {
                                        popUpTo(ROUTE_DASHBOARD) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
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
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        destinations.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(item.route) {
                                        popUpTo(ROUTE_DASHBOARD) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_DASHBOARD,
                        modifier = Modifier
                            .widthIn(max = 840.dp)
                            .fillMaxSize()
                    ) {
                        composable(ROUTE_DASHBOARD) {
                            DashboardScreen(
                                identity = identity,
                                status = status,
                                rtdbState = rtdbState,
                                webRtcState = webRtcState,
                                installedApps = installedApps,
                                recentLogs = logs,
                                onRefreshStatus = {
                                    scope.launch { viewModel.refreshTelemetryAndPush(syncFirestore = true) }
                                },
                                onRotatePairingCode = { viewModel.rotatePairingCode() },
                                onTogglePairing = { viewModel.toggleSimulatedPairing() },
                                onRunCommand = { cmd, payload ->
                                    viewModel.runCommandLocallyOrPush(cmd, payload)
                                },
                                onOpenRtdbSetup = {
                                    navController.navigate(ROUTE_SETUP) {
                                        launchSingleTop = true
                                    }
                                }
                            )
                        }

                        composable(ROUTE_FILES) {
                            FilesMediaScreen(
                                files = files,
                                selectedDirectory = selectedDirectory,
                                permissions = permissions,
                                activeTransfer = webRtcState.activeTransfer,
                                lastCameraBytes = lastCameraBytes,
                                onSelectDirectory = { dir -> viewModel.refreshFiles(dir) },
                                onGrantFolderAccess = { safFolderLauncher.launch(null) },
                                onPickPhotoOrVideo = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                    )
                                },
                                onCaptureCameraPhoto = { lens -> viewModel.capturePhotoNow(lens) },
                                onRequestCameraPermission = {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                },
                                onStreamFileP2P = { entry -> viewModel.streamFileP2P(entry) }
                            )
                        }

                        composable(ROUTE_WEBRTC) {
                            WebRtcMirrorScreen(
                                identity = identity,
                                webRtcState = webRtcState,
                                permissions = permissions,
                                onStartWebRtc = { viewModel.startWebRtcSession(createOffer = true) },
                                onStopWebRtc = { viewModel.stopWebRtcSession() },
                                onRequestScreenMirror = {
                                    mediaProjectionLauncher.launch(viewModel.createMediaProjectionConsentIntent())
                                },
                                onStopScreenMirror = { viewModel.stopScreenMirroring() },
                                onToggleRemoteInputConsent = { enabled ->
                                    viewModel.setRemoteInputConsent(enabled)
                                },
                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                onTestRemoteInput = { evt -> viewModel.testRemoteInputEvent(evt) }
                            )
                        }

                        composable(ROUTE_SETUP) {
                            SetupLogsScreen(
                                userEmail = userEmail,
                                identity = identity,
                                permissions = permissions,
                                rtdbState = rtdbState,
                                registryState = registryState,
                                logs = logs,
                                onRequestCamera = {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                },
                                onRequestLocation = requestLocation,
                                onRequestNotifications = requestNotifications,
                                onGrantSafFolder = { safFolderLauncher.launch(null) },
                                onRequestMediaProjection = {
                                    mediaProjectionLauncher.launch(viewModel.createMediaProjectionConsentIntent())
                                },
                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                onSaveRtdbUrl = { url -> viewModel.updateRtdbUrl(url) },
                                onSaveDeviceName = { name -> viewModel.updateDeviceName(name) },
                                onSignOut = {
                                    signOut(
                                        credentialManager = credentialManager,
                                        scope = scope
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
