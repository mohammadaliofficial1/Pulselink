package com.example.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class PairingStatus(val wireValue: String) {
    AWAITING_PAIR("awaiting_pair"),
    PAIRED("paired"),
    REVOKED("revoked");

    companion object {
        fun fromWire(raw: String?): PairingStatus =
            entries.firstOrNull { it.wireValue == raw } ?: AWAITING_PAIR
    }
}

enum class NetworkTransport(val wireValue: String) {
    WIFI("wifi"),
    MOBILE_DATA("mobile_data"),
    NONE("none");

    companion object {
        fun fromWire(raw: String?): NetworkTransport =
            entries.firstOrNull { it.wireValue == raw } ?: NONE
    }
}

enum class CommandType(val wireValue: String) {
    GET_STATUS("get_status"),
    LIST_APPS("list_apps"),
    LIST_FILES("list_files"),
    CAPTURE_PHOTO("capture_photo"),
    START_WEBRTC("start_webrtc"),
    STOP_WEBRTC("stop_webrtc");

    companion object {
        fun fromWire(raw: String?): CommandType? =
            entries.firstOrNull { it.wireValue == raw }
    }
}

enum class LogSeverity {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

data class DeviceIdentity(
    val deviceId: String = "",
    val deviceName: String = "",
    val pairingCode: String = "",
    val pairingStatus: PairingStatus = PairingStatus.AWAITING_PAIR,
    val rtdbUrl: String = DEFAULT_RTDB_URL,
    val controllerUid: String? = null,
    val remoteInputConsentEnabled: Boolean = false,
    val scopedFolderUris: List<String> = emptyList()
) {
    companion object {
        const val DEFAULT_RTDB_URL = "https://gen-lang-client-0236707884-default-rtdb.firebaseio.com"
    }
}

data class LocationSnapshot(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracy: Float = 0f,
    val timestamp: Long = 0L
)

data class DeviceStatus(
    val online: Boolean = false,
    val batteryLevel: Int = 0,
    val isCharging: Boolean = false,
    val networkType: NetworkTransport = NetworkTransport.NONE,
    val location: LocationSnapshot? = null,
    val activeApp: String = "",
    val lastUpdated: Long = 0L
)

data class InstalledAppInfo(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val isSystemApp: Boolean
)

data class DeviceFileEntry(
    val id: String,
    val name: String,
    val path: String,
    val uriString: String,
    val sizeBytes: Long,
    val mimeType: String,
    val type: String, // "image" | "video" | "document" | "folder" | "other"
    val lastModified: Long,
    val isDirectory: Boolean,
    val sourceLabel: String
)

data class FileTransferProgress(
    val transferId: String,
    val fileName: String,
    val chunkIndex: Int,
    val totalChunks: Int,
    val bytesSent: Long,
    val totalBytes: Long,
    val completed: Boolean
) {
    val progressFraction: Float
        get() = if (totalChunks <= 0) 0f else (chunkIndex.toFloat() / totalChunks.toFloat()).coerceIn(0f, 1f)
}

data class RemoteCommand(
    val commandId: String,
    val type: CommandType,
    val payload: Map<String, Any?> = emptyMap(),
    val issuedBy: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

data class CommandResponse(
    val commandId: String,
    val type: String,
    val status: String, // "success" | "error" | "pending_p2p"
    val data: Map<String, Any?> = emptyMap(),
    val errorMessage: String? = null,
    val respondedAt: Long = System.currentTimeMillis()
)

sealed interface RemoteInputEvent {
    data class Tap(val x: Float, val y: Float) : RemoteInputEvent
    data class Scroll(val startX: Float, val startY: Float, val endX: Float, val endY: Float, val durationMs: Long = 280L) : RemoteInputEvent
    data class TextInput(val text: String) : RemoteInputEvent
    data class GlobalKey(val action: String) : RemoteInputEvent // "back" | "home" | "recents"
}

data class WebRtcSessionState(
    val peerState: String = "IDLE",
    val iceConnectionState: String = "NEW",
    val dataChannelState: String = "CLOSED",
    val screenMirrorActive: Boolean = false,
    val localSdpType: String? = null,
    val remoteOfferReceived: Boolean = false,
    val iceCandidatesExchanged: Int = 0,
    val activeTransfer: FileTransferProgress? = null,
    val lastCameraCaptureBytes: Int = 0,
    val lastError: String? = null
)

data class PermissionSnapshot(
    val cameraGranted: Boolean = false,
    val locationGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val scopedMediaFolderCount: Int = 0,
    val screenCaptureGranted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val remoteInputConsentEnabled: Boolean = false
)

data class ActivityLogEntry(
    val id: String,
    val timestamp: Long,
    val source: String,
    val title: String,
    val detail: String,
    val severity: LogSeverity
)

data class RtdbConnectionState(
    val connected: Boolean = false,
    val statusLabel: String = "Initializing",
    val lastSyncedAt: Long = 0L,
    val errorMessage: String? = null,
    val reconnectAttempt: Int = 0
)

/**
 * Firestore-backed DeviceRegistration record synced per authenticated user under
 * `/users/{userId}/devices/{deviceId}`.
 */
@Keep
@IgnoreExtraProperties
data class DeviceRegistration(
    @DocumentId val id: String = "",
    val userId: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
    val pairingCode: String = "",
    val pairingStatus: String = PairingStatus.AWAITING_PAIR.wireValue,
    val rtdbUrl: String? = null,
    val online: Boolean = false,
    val batteryLevel: Long = 0L,
    val networkType: String = NetworkTransport.NONE.wireValue,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
