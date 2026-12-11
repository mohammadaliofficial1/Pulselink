package com.example.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.accessibility.AndroidRemoteInputDispatcher
import com.example.accessibility.RemoteControlAccessibilityService
import com.example.bridge.AppInventoryBridge
import com.example.bridge.CameraCaptureBridge
import com.example.bridge.FileStreamBridge
import com.example.bridge.ScreenCaptureBridge
import com.example.bridge.TelemetryMonitorBridge
import com.example.bridge.WebRtcPeerBridge
import com.example.data.DeviceIdentityStore
import com.example.data.DeviceRegistryRepository
import com.example.data.RealtimeSignalingRepository
import com.example.model.ActivityLogEntry
import com.example.model.CommandResponse
import com.example.model.CommandType
import com.example.model.DeviceFileEntry
import com.example.model.DeviceIdentity
import com.example.model.DeviceRegistration
import com.example.model.DeviceStatus
import com.example.model.InstalledAppInfo
import com.example.model.LogSeverity
import com.example.model.PairingStatus
import com.example.model.PermissionSnapshot
import com.example.model.RemoteCommand
import com.example.model.RemoteInputEvent
import com.example.model.RtdbConnectionState
import com.example.model.WebRtcSessionState
import com.example.service.RemoteSessionForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface RegistryUiState {
    data object Loading : RegistryUiState
    data class Success(val devices: List<DeviceRegistration>) : RegistryUiState
    data class Error(val message: String) : RegistryUiState
}

class RemotePulseViewModel(
    appContext: Context,
    private val currentUserId: String,
    private val registryRepository: DeviceRegistryRepository,
    private val rtdbRepository: RealtimeSignalingRepository,
    private val identityStore: DeviceIdentityStore
) : ViewModel() {

    private val context = appContext.applicationContext
    private val telemetryBridge = TelemetryMonitorBridge(context)
    private val appInventoryBridge = AppInventoryBridge(context)
    private val fileStreamBridge = FileStreamBridge(context)
    private val cameraBridge = CameraCaptureBridge(context)
    private val screenBridge = ScreenCaptureBridge(context)
    private val inputDispatcher = AndroidRemoteInputDispatcher(context)
    private val webRtcBridge = WebRtcPeerBridge(
        context = context,
        fileStreamBridge = fileStreamBridge,
        inputDispatcher = inputDispatcher,
        scope = viewModelScope
    )

    private val _identity = MutableStateFlow(DeviceIdentity())
    val identity: StateFlow<DeviceIdentity> = _identity.asStateFlow()

    private val _status = MutableStateFlow(DeviceStatus())
    val status: StateFlow<DeviceStatus> = _status.asStateFlow()

    private val _rtdbState = MutableStateFlow(RtdbConnectionState())
    val rtdbState: StateFlow<RtdbConnectionState> = _rtdbState.asStateFlow()

    val webRtcState: StateFlow<WebRtcSessionState> = webRtcBridge.sessionState

    private val _permissions = MutableStateFlow(PermissionSnapshot())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _files = MutableStateFlow<List<DeviceFileEntry>>(emptyList())
    val files: StateFlow<List<DeviceFileEntry>> = _files.asStateFlow()

    private val _selectedDirectory = MutableStateFlow("all")
    val selectedDirectory: StateFlow<String> = _selectedDirectory.asStateFlow()

    private val _pickedMediaUris = MutableStateFlow<List<String>>(emptyList())

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _logs = MutableStateFlow<List<ActivityLogEntry>>(emptyList())
    val logs: StateFlow<List<ActivityLogEntry>> = _logs.asStateFlow()

    private val _lastCapturedCameraBytes = MutableStateFlow<ByteArray?>(null)
    val lastCapturedCameraBytes: StateFlow<ByteArray?> = _lastCapturedCameraBytes.asStateFlow()

    val registryState: StateFlow<RegistryUiState> = registryRepository.observeDevices(currentUserId)
        .map<List<DeviceRegistration>, RegistryUiState> { RegistryUiState.Success(it) }
        .catch { error ->
            if (error is CancellationException) throw error
            emit(RegistryUiState.Error(error.localizedMessage ?: "Failed to load device registry"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = RegistryUiState.Loading
        )

    private var rtdbListenersJob: Job? = null
    private var activeLifecycleOwner: LifecycleOwner? = null

    init {
        webRtcBridge.remoteInputConsentProvider = { _identity.value.remoteInputConsentEnabled }
        webRtcBridge.availableFilesProvider = { _files.value }
        RemoteSessionForegroundService.onStopRequested = {
            viewModelScope.launch { stopScreenMirroring() }
        }

        viewModelScope.launch {
            val initialized = identityStore.ensureInitialized()
            _identity.value = initialized
            appendLog(
                source = "Identity",
                title = "Device Node Ready",
                detail = "Bound deviceId=${initialized.deviceId}, pairing=${initialized.pairingCode}",
                severity = LogSeverity.SUCCESS
            )

            fileStreamBridge.ensureWorkspaceSeeded()
            refreshPermissions()
            refreshFiles()
            refreshTelemetryAndPush(syncFirestore = true)
            startRtdbPipelines(initialized.rtdbUrl, initialized.deviceId)
        }

        // Observe DataStore identity changes
        viewModelScope.launch {
            identityStore.identityFlow.collectLatest { updated ->
                val prev = _identity.value
                _identity.value = updated
                refreshPermissions()
                if (prev.rtdbUrl != updated.rtdbUrl || (prev.deviceId.isNotBlank() && prev.deviceId != updated.deviceId)) {
                    if (updated.deviceId.isNotBlank()) {
                        startRtdbPipelines(updated.rtdbUrl, updated.deviceId)
                    }
                }
            }
        }

        // Observe WebRTC bridge internal events
        viewModelScope.launch {
            webRtcBridge.events.collect { (src, detail) ->
                appendLog(src, src, detail, LogSeverity.INFO)
            }
        }

        // Observe real-time hardware changes (battery + network + accessibility active app)
        viewModelScope.launch {
            combine(
                telemetryBridge.observeHardwareEvents(),
                telemetryBridge.observeNetworkTransport(),
                RemoteControlAccessibilityService.activePackage,
                RemoteControlAccessibilityService.serviceRunning
            ) { (battery, charging), network, activePkg, _ ->
                Triple(battery to charging, network, activePkg)
            }
                .distinctUntilChanged()
                .collect { (batteryPair, network, activePkg) ->
                    val current = _status.value
                    _status.value = current.copy(
                        batteryLevel = batteryPair.first,
                        isCharging = batteryPair.second,
                        networkType = network,
                        activeApp = activePkg.ifBlank { context.packageName },
                        lastUpdated = System.currentTimeMillis()
                    )
                    refreshPermissions()
                    val id = _identity.value
                    if (id.deviceId.isNotBlank()) {
                        rtdbRepository.pushDeviceStatus(id, _status.value)
                    }
                }
        }

        // Periodic heartbeat every 25s
        viewModelScope.launch {
            while (isActive) {
                delay(25_000L)
                if (_identity.value.deviceId.isNotBlank()) {
                    refreshTelemetryAndPush(syncFirestore = false)
                }
            }
        }
    }

    fun bindLifecycleOwner(owner: LifecycleOwner) {
        activeLifecycleOwner = owner
    }

    private fun startRtdbPipelines(rtdbUrl: String, deviceId: String) {
        rtdbListenersJob?.cancel()
        rtdbListenersJob = viewModelScope.launch {
            launch {
                rtdbRepository.observeConnectionState(rtdbUrl, deviceId).collect { state ->
                    _rtdbState.value = state
                    _status.update { it.copy(online = state.connected) }
                    if (state.connected) {
                        rtdbRepository.syncDeviceMeta(_identity.value)
                        rtdbRepository.pushDeviceStatus(_identity.value, _status.value)
                    }
                }
            }
            launch {
                rtdbRepository.observePairingMeta(rtdbUrl, deviceId).collect { (pairStatus, ctrlUid) ->
                    if (pairStatus != _identity.value.pairingStatus || ctrlUid != _identity.value.controllerUid) {
                        identityStore.updatePairingStatus(pairStatus, ctrlUid)
                        appendLog(
                            source = "Pairing",
                            title = "Pairing Status -> ${pairStatus.wireValue}",
                            detail = ctrlUid?.let { "Controller UID: $it" } ?: "Awaiting controller handshake",
                            severity = LogSeverity.INFO
                        )
                    }
                }
            }
            launch {
                rtdbRepository.observeCommands(rtdbUrl, deviceId).collect { cmd ->
                    handleIncomingCommand(cmd)
                }
            }
            launch {
                rtdbRepository.observeWebRtcOffer(rtdbUrl, deviceId).collect { offer ->
                    if (offer != null && webRtcState.value.peerState != "CLOSED") {
                        appendLog("WebRTC", "SDP Offer Received", "Generating SDP answer via RTDB signaling", LogSeverity.INFO)
                        webRtcBridge.handleRemoteOffer(offer.first, offer.second)
                    }
                }
            }
            launch {
                rtdbRepository.observeControllerIceCandidates(rtdbUrl, deviceId).collect { (mid, idx, cand) ->
                    webRtcBridge.addRemoteIceCandidate(mid, idx, cand)
                }
            }
        }
    }

    private suspend fun handleIncomingCommand(cmd: RemoteCommand) {
        val id = _identity.value
        appendLog(
            source = "Command",
            title = "Received: ${cmd.type.wireValue}",
            detail = "commandId=${cmd.commandId}",
            severity = LogSeverity.INFO
        )

        val response: CommandResponse = when (cmd.type) {
            CommandType.GET_STATUS -> {
                val latest = refreshTelemetryAndPush(syncFirestore = true)
                CommandResponse(
                    commandId = cmd.commandId,
                    type = cmd.type.wireValue,
                    status = "success",
                    data = mapOf(
                        "online" to latest.online,
                        "batteryLevel" to latest.batteryLevel,
                        "isCharging" to latest.isCharging,
                        "networkType" to latest.networkType.wireValue,
                        "activeApp" to latest.activeApp,
                        "location" to latest.location?.let {
                            mapOf(
                                "latitude" to it.latitude,
                                "longitude" to it.longitude,
                                "accuracy" to it.accuracy,
                                "timestamp" to it.timestamp
                            )
                        }
                    )
                )
            }

            CommandType.LIST_APPS -> {
                val apps = appInventoryBridge.listLaunchableApps()
                _installedApps.value = apps
                CommandResponse(
                    commandId = cmd.commandId,
                    type = cmd.type.wireValue,
                    status = "success",
                    data = mapOf(
                        "count" to apps.size,
                        "apps" to apps.take(150).map {
                            mapOf(
                                "appName" to it.appName,
                                "packageName" to it.packageName,
                                "versionName" to it.versionName,
                                "isSystemApp" to it.isSystemApp
                            )
                        }
                    )
                )
            }

            CommandType.LIST_FILES -> {
                val dir = cmd.payload["directory"]?.toString() ?: _selectedDirectory.value
                _selectedDirectory.value = dir
                val listed = fileStreamBridge.listFiles(
                    directoryFilter = dir,
                    scopedFolderUris = id.scopedFolderUris,
                    pickedMediaUris = _pickedMediaUris.value
                )
                _files.value = listed
                CommandResponse(
                    commandId = cmd.commandId,
                    type = cmd.type.wireValue,
                    status = "success",
                    data = mapOf(
                        "directory" to dir,
                        "count" to listed.size,
                        "storagePolicy" to "p2p_only_no_server_upload",
                        "files" to listed.map {
                            mapOf(
                                "name" to it.name,
                                "path" to it.path,
                                "size" to it.sizeBytes,
                                "type" to it.type,
                                "mimeType" to it.mimeType,
                                "lastModified" to it.lastModified
                            )
                        }
                    )
                )
            }

            CommandType.CAPTURE_PHOTO -> {
                val lens = cmd.payload["lens"]?.toString() ?: "back"
                val owner = activeLifecycleOwner
                if (!cameraBridge.hasCameraPermission()) {
                    CommandResponse(
                        commandId = cmd.commandId,
                        type = cmd.type.wireValue,
                        status = "error",
                        errorMessage = "CAMERA permission not granted on device"
                    )
                } else if (owner == null) {
                    CommandResponse(
                        commandId = cmd.commandId,
                        type = cmd.type.wireValue,
                        status = "error",
                        errorMessage = "Foreground camera lifecycle unavailable"
                    )
                } else {
                    val result = cameraBridge.captureInMemoryPhoto(owner, lens)
                    result.fold(
                        onSuccess = { photo ->
                            _lastCapturedCameraBytes.value = photo.jpegBytes
                            webRtcBridge.sendInMemoryBytesOverDataChannel(
                                fileName = "capture_${photo.lens}_${photo.timestamp}.jpg",
                                mimeType = "image/jpeg",
                                bytes = photo.jpegBytes
                            )
                            CommandResponse(
                                commandId = cmd.commandId,
                                type = cmd.type.wireValue,
                                status = "pending_p2p",
                                data = mapOf(
                                    "lens" to photo.lens,
                                    "byteSize" to photo.jpegBytes.size,
                                    "width" to photo.width,
                                    "height" to photo.height,
                                    "transport" to "webrtc_datachannel_chunks",
                                    "serverUpload" to false
                                )
                            )
                        },
                        onFailure = { err ->
                            CommandResponse(
                                commandId = cmd.commandId,
                                type = cmd.type.wireValue,
                                status = "error",
                                errorMessage = err.localizedMessage ?: "Camera capture failed"
                            )
                        }
                    )
                }
            }

            CommandType.START_WEBRTC -> {
                startWebRtcSession(createOffer = true)
                CommandResponse(
                    commandId = cmd.commandId,
                    type = cmd.type.wireValue,
                    status = "success",
                    data = mapOf(
                        "peerState" to webRtcState.value.peerState,
                        "screenMirrorActive" to webRtcState.value.screenMirrorActive
                    )
                )
            }

            CommandType.STOP_WEBRTC -> {
                stopWebRtcSession()
                CommandResponse(
                    commandId = cmd.commandId,
                    type = cmd.type.wireValue,
                    status = "success",
                    data = mapOf("peerState" to "CLOSED")
                )
            }
        }

        val writeRes = rtdbRepository.writeCommandResponse(id.rtdbUrl, id.deviceId, response)
        val severity = if (response.status == "error") LogSeverity.ERROR else LogSeverity.SUCCESS
        appendLog(
            source = "Response",
            title = "${cmd.type.wireValue} -> ${response.status}",
            detail = response.errorMessage ?: "RTDB write: ${if (writeRes.isSuccess) "synced" else "local-only"}",
            severity = severity
        )
    }

    suspend fun refreshTelemetryAndPush(syncFirestore: Boolean): DeviceStatus {
        val latest = telemetryBridge.collectCurrentStatus(online = _rtdbState.value.connected)
        _status.value = latest
        val id = _identity.value
        if (id.deviceId.isNotBlank()) {
            rtdbRepository.pushDeviceStatus(id, latest)
            if (syncFirestore) {
                registryRepository.upsertDeviceRegistration(id, latest)
            }
        }
        return latest
    }

    fun refreshPermissions() {
        val cameraGranted = cameraBridge.hasCameraPermission()
        val locationGranted = telemetryBridge.hasLocationPermission()
        val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val accessibilityEnabled = RemoteControlAccessibilityService.isAccessibilityEnabledInSettings(context) ||
            RemoteControlAccessibilityService.serviceRunning.value

        _permissions.value = PermissionSnapshot(
            cameraGranted = cameraGranted,
            locationGranted = locationGranted,
            notificationsGranted = notificationsGranted,
            scopedMediaFolderCount = _identity.value.scopedFolderUris.size + _pickedMediaUris.value.size,
            screenCaptureGranted = screenBridge.hasConsent(),
            accessibilityEnabled = accessibilityEnabled,
            remoteInputConsentEnabled = _identity.value.remoteInputConsentEnabled
        )
    }

    fun refreshFiles(directory: String = _selectedDirectory.value) {
        _selectedDirectory.value = directory
        viewModelScope.launch {
            val id = _identity.value
            val listed = fileStreamBridge.listFiles(
                directoryFilter = directory,
                scopedFolderUris = id.scopedFolderUris,
                pickedMediaUris = _pickedMediaUris.value
            )
            _files.value = listed
        }
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            val apps = appInventoryBridge.listLaunchableApps()
            _installedApps.value = apps
            appendLog("Apps", "Scanned Launchable Apps", "Found ${apps.size} launchable packages", LogSeverity.INFO)
        }
    }

    fun addScopedFolderUri(uri: Uri) {
        viewModelScope.launch {
            identityStore.addScopedFolderUri(uri.toString())
            appendLog("SAF Storage", "Granted Scoped Folder", uri.lastPathSegment ?: uri.toString(), LogSeverity.SUCCESS)
            refreshPermissions()
            refreshFiles()
        }
    }

    fun removeScopedFolderUri(uriString: String) {
        viewModelScope.launch {
            identityStore.removeScopedFolderUri(uriString)
            refreshPermissions()
            refreshFiles()
        }
    }

    fun addPickedMediaUri(uri: Uri) {
        _pickedMediaUris.update { (it + uri.toString()).distinct() }
        appendLog("Photo Picker", "Selected Media URI", uri.lastPathSegment ?: "media_item", LogSeverity.SUCCESS)
        refreshPermissions()
        refreshFiles()
    }

    fun capturePhotoNow(lens: String) {
        val owner = activeLifecycleOwner ?: run {
            appendLog("CameraX", "Capture Failed", "No active lifecycle owner", LogSeverity.ERROR)
            return
        }
        viewModelScope.launch {
            val result = cameraBridge.captureInMemoryPhoto(owner, lens)
            result.fold(
                onSuccess = { photo ->
                    _lastCapturedCameraBytes.value = photo.jpegBytes
                    fileStreamBridge.saveCapturePreviewLocally(
                        photo.jpegBytes,
                        "capture_${photo.lens}_${photo.timestamp}.jpg"
                    )
                    webRtcBridge.sendInMemoryBytesOverDataChannel(
                        fileName = "capture_${photo.lens}_${photo.timestamp}.jpg",
                        mimeType = "image/jpeg",
                        bytes = photo.jpegBytes
                    )
                    refreshFiles()
                    appendLog(
                        "CameraX",
                        "Captured ${photo.lens} frame (${photo.width}x${photo.height})",
                        "Prepared ${photo.jpegBytes.size} bytes for direct P2P DataChannel transfer",
                        LogSeverity.SUCCESS
                    )
                },
                onFailure = { err ->
                    appendLog("CameraX", "Capture Error", err.localizedMessage ?: "Failed", LogSeverity.ERROR)
                }
            )
        }
    }

    fun streamFileP2P(entry: DeviceFileEntry) {
        if (entry.isDirectory) return
        webRtcBridge.streamFileOverDataChannel(entry)
    }

    fun startWebRtcSession(createOffer: Boolean = true) {
        val id = _identity.value
        if (id.deviceId.isBlank()) return

        val projectionIntent = if (screenBridge.hasConsent()) {
            screenBridge.startForegroundProjectionService()
            screenBridge.projectionDataIntent
        } else {
            null
        }

        webRtcBridge.startPeerSession(
            screenProjectionIntent = projectionIntent,
            createOfferIfInitiator = createOffer,
            onLocalIceCandidate = { mid, idx, candidate ->
                viewModelScope.launch {
                    rtdbRepository.publishDeviceIceCandidate(id.rtdbUrl, id.deviceId, mid, idx, candidate)
                }
            },
            onLocalOffer = { type, sdp ->
                viewModelScope.launch {
                    rtdbRepository.publishWebRtcAnswer(id.rtdbUrl, id.deviceId, type, sdp)
                    appendLog("WebRTC", "SDP Offer Ready", "Created local offer & listening on RTDB", LogSeverity.SUCCESS)
                }
            },
            onLocalAnswer = { type, sdp ->
                viewModelScope.launch {
                    rtdbRepository.publishWebRtcAnswer(id.rtdbUrl, id.deviceId, type, sdp)
                }
            }
        )
        appendLog(
            "WebRTC",
            "Peer Session Started",
            "Signaling path: devices/${id.deviceId}/webrtc (ScreenMirror=${projectionIntent != null})",
            LogSeverity.SUCCESS
        )
    }

    fun stopWebRtcSession() {
        val id = _identity.value
        webRtcBridge.closePeerSession()
        screenBridge.stopForegroundProjectionService()
        viewModelScope.launch {
            rtdbRepository.clearWebRtcSignaling(id.rtdbUrl, id.deviceId)
        }
        appendLog("WebRTC", "Peer Session Closed", "Cleared RTDB signaling & released tracks", LogSeverity.INFO)
    }

    fun createMediaProjectionConsentIntent(): Intent = screenBridge.createConsentIntent()

    fun onMediaProjectionResult(resultCode: Int, data: Intent?) {
        screenBridge.storeConsent(resultCode, data)
        refreshPermissions()
        if (screenBridge.hasConsent() && data != null) {
            screenBridge.startForegroundProjectionService()
            if (webRtcState.value.peerState != "CLOSED" && webRtcState.value.peerState != "IDLE") {
                webRtcBridge.attachScreenProjectionTrack(data)
            } else {
                startWebRtcSession(createOffer = true)
            }
            appendLog("Screen Mirror", "MediaProjection Approved", "Foreground service + VideoTrack active", LogSeverity.SUCCESS)
        } else {
            appendLog("Screen Mirror", "Consent Declined", "Screen capture permission was not granted", LogSeverity.WARNING)
        }
    }

    fun stopScreenMirroring() {
        webRtcBridge.stopScreenCaptureOnly()
        screenBridge.clearConsent()
        refreshPermissions()
        appendLog("Screen Mirror", "Screen Sharing Stopped", "MediaProjection stopped and service cleared", LogSeverity.INFO)
    }

    fun setRemoteInputConsent(enabled: Boolean) {
        viewModelScope.launch {
            identityStore.setRemoteInputConsent(enabled)
            refreshPermissions()
            appendLog(
                "Remote Input",
                if (enabled) "Remote Input Consent ON" else "Remote Input Consent OFF",
                if (enabled) "WebRTC DataChannel gestures can forward to AccessibilityService" else "Remote gestures blocked",
                if (enabled) LogSeverity.WARNING else LogSeverity.INFO
            )
        }
    }

    fun testRemoteInputEvent(event: RemoteInputEvent) {
        val res = inputDispatcher.dispatch(event, _identity.value.remoteInputConsentEnabled)
        res.fold(
            onSuccess = { msg -> appendLog("Remote Input Test", "Executed", msg, LogSeverity.SUCCESS) },
            onFailure = { err -> appendLog("Remote Input Test", "Blocked", err.message ?: "Denied", LogSeverity.WARNING) }
        )
    }

    fun rotatePairingCode() {
        viewModelScope.launch {
            val newCode = identityStore.rotatePairingCode()
            val updated = _identity.value.copy(pairingCode = newCode, pairingStatus = PairingStatus.AWAITING_PAIR)
            rtdbRepository.syncDeviceMeta(updated)
            registryRepository.upsertDeviceRegistration(updated, _status.value)
            appendLog("Pairing", "Pairing Code Rotated", "New code: $newCode", LogSeverity.INFO)
        }
    }

    fun toggleSimulatedPairing() {
        viewModelScope.launch {
            val current = _identity.value
            val nextStatus = if (current.pairingStatus == PairingStatus.PAIRED) {
                PairingStatus.AWAITING_PAIR
            } else {
                PairingStatus.PAIRED
            }
            val nextCtrl = if (nextStatus == PairingStatus.PAIRED) currentUserId else null
            identityStore.updatePairingStatus(nextStatus, nextCtrl)
            val updated = current.copy(pairingStatus = nextStatus, controllerUid = nextCtrl)
            rtdbRepository.syncDeviceMeta(updated)
            registryRepository.upsertDeviceRegistration(updated, _status.value)
            appendLog("Pairing", "Pairing State -> ${nextStatus.wireValue}", "Synced to RTDB & Firestore", LogSeverity.SUCCESS)
        }
    }

    fun updateRtdbUrl(url: String) {
        viewModelScope.launch {
            identityStore.updateRtdbUrl(url)
            appendLog("RTDB Config", "Updated Database URL", url.trim(), LogSeverity.INFO)
        }
    }

    fun updateDeviceName(name: String) {
        viewModelScope.launch {
            identityStore.updateDeviceName(name)
            val updated = _identity.value.copy(deviceName = name.trim().take(80))
            rtdbRepository.syncDeviceMeta(updated)
            registryRepository.upsertDeviceRegistration(updated, _status.value)
        }
    }

    fun runCommandLocallyOrPush(type: CommandType, payload: Map<String, Any?> = emptyMap()) {
        viewModelScope.launch {
            val id = _identity.value
            val pushRes = rtdbRepository.enqueueSelfTestCommand(id.rtdbUrl, id.deviceId, type, payload)
            if (pushRes.isFailure) {
                // Execute directly when RTDB isn't enabled yet so user can verify all hardware bridges offline
                handleIncomingCommand(
                    RemoteCommand(
                        commandId = "local_${UUID.randomUUID().toString().take(8)}",
                        type = type,
                        payload = payload,
                        issuedBy = currentUserId
                    )
                )
            }
        }
    }

    fun appendLog(source: String, title: String, detail: String, severity: LogSeverity) {
        val entry = ActivityLogEntry(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            source = source,
            title = title,
            detail = detail,
            severity = severity
        )
        _logs.update { (listOf(entry) + it).take(80) }
    }

    override fun onCleared() {
        super.onCleared()
        rtdbListenersJob?.cancel()
        RemoteSessionForegroundService.onStopRequested = null
        webRtcBridge.disposeAll()
    }
}
