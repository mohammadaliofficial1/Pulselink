package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.ActivityLogEntry
import com.example.model.DeviceIdentity
import com.example.model.PermissionSnapshot
import com.example.model.RtdbConnectionState
import com.example.ui.RegistryUiState

@Composable
fun SetupLogsScreen(
    userEmail: String?,
    identity: DeviceIdentity,
    permissions: PermissionSnapshot,
    rtdbState: RtdbConnectionState,
    registryState: RegistryUiState,
    logs: List<ActivityLogEntry>,
    onRequestCamera: () -> Unit,
    onRequestLocation: () -> Unit,
    onRequestNotifications: () -> Unit,
    onGrantSafFolder: () -> Unit,
    onRequestMediaProjection: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onSaveRtdbUrl: (String) -> Unit,
    onSaveDeviceName: (String) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    var rtdbUrlDraft by remember(identity.rtdbUrl) { mutableStateOf(identity.rtdbUrl) }
    var deviceNameDraft by remember(identity.deviceName) { mutableStateOf(identity.deviceName) }
    var showRulesGuide by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Account & Registry Header
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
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
                            text = "Authenticated Operator",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = userEmail ?: "Signed-in Google Account",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val syncCount = when (registryState) {
                            is RegistryUiState.Success -> "${registryState.devices.size} device(s) synced in Firestore"
                            is RegistryUiState.Loading -> "Syncing Firestore registry..."
                            is RegistryUiState.Error -> registryState.message
                        }
                        Text(
                            text = syncCount,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = onSignOut,
                        modifier = Modifier.testTag("sign_out_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Logout, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sign Out")
                    }
                }
            }
        }

        // 2. Permission Transparency Matrix
        item {
            Text(
                text = "Permission Transparency Matrix",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PermissionRow(
                    icon = Icons.Rounded.CameraAlt,
                    title = "Camera (CameraX)",
                    description = "Required for capture_photo P2P frames.",
                    granted = permissions.cameraGranted,
                    actionLabel = if (permissions.cameraGranted) "Active" else "Grant",
                    testTag = "perm_camera_btn",
                    onAction = onRequestCamera
                )
                PermissionRow(
                    icon = Icons.Rounded.LocationOn,
                    title = "Location (Foreground)",
                    description = "Reports latitude, longitude, and accuracy in status.",
                    granted = permissions.locationGranted,
                    actionLabel = if (permissions.locationGranted) "Active" else "Grant",
                    testTag = "perm_location_btn",
                    onAction = onRequestLocation
                )
                PermissionRow(
                    icon = Icons.Rounded.FolderShared,
                    title = "Scoped Storage & Media",
                    description = "${permissions.scopedMediaFolderCount} SAF/Photo Picker item(s) authorized (no broad storage).",
                    granted = permissions.scopedMediaFolderCount > 0,
                    actionLabel = "Add Folder",
                    testTag = "perm_storage_btn",
                    onAction = onGrantSafFolder
                )
                PermissionRow(
                    icon = Icons.Rounded.Cast,
                    title = "Screen Capture (MediaProjection)",
                    description = "Streams display VideoTrack over WebRTC with notification.",
                    granted = permissions.screenCaptureGranted,
                    actionLabel = if (permissions.screenCaptureGranted) "Active" else "Authorize",
                    testTag = "perm_projection_btn",
                    onAction = onRequestMediaProjection
                )
                PermissionRow(
                    icon = Icons.Rounded.AccessibilityNew,
                    title = "Accessibility Input Bridge",
                    description = "Executes approved remote taps, scrolls, and navigation keys.",
                    granted = permissions.accessibilityEnabled,
                    actionLabel = if (permissions.accessibilityEnabled) "Enabled" else "Open Settings",
                    testTag = "perm_accessibility_btn",
                    onAction = onOpenAccessibilitySettings
                )
                PermissionRow(
                    icon = Icons.Rounded.Notifications,
                    title = "Foreground Notifications",
                    description = "Keeps active MediaProjection session visible to user.",
                    granted = permissions.notificationsGranted,
                    actionLabel = if (permissions.notificationsGranted) "Active" else "Grant",
                    testTag = "perm_notifications_btn",
                    onAction = onRequestNotifications
                )
            }
        }

        // 3. Firebase Realtime Database Config & Setup Guide
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (rtdbState.connected) Icons.Rounded.CloudDone else Icons.Rounded.Storage,
                            contentDescription = null,
                            tint = if (rtdbState.connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Firebase Realtime Database Config",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    OutlinedTextField(
                        value = deviceNameDraft,
                        onValueChange = { deviceNameDraft = it },
                        label = { Text("Device Display Name") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("device_name_input")
                    )
                    FilledTonalButton(
                        onClick = { onSaveDeviceName(deviceNameDraft) },
                        modifier = Modifier.testTag("save_device_name_button")
                    ) {
                        Text("Save Device Label")
                    }

                    OutlinedTextField(
                        value = rtdbUrlDraft,
                        onValueChange = { rtdbUrlDraft = it },
                        label = { Text("Realtime Database URL") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rtdb_url_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { onSaveRtdbUrl(rtdbUrlDraft) },
                            modifier = Modifier.testTag("save_rtdb_url_button")
                        ) {
                            Text("Connect Endpoint")
                        }
                        TextButton(
                            onClick = { showRulesGuide = !showRulesGuide },
                            modifier = Modifier.testTag("toggle_rtdb_guide_button")
                        ) {
                            Text(if (showRulesGuide) "Hide Rules Guide" else "RTDB Rules & Guide")
                        }
                    }

                    AnimatedVisibility(visible = showRulesGuide) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = """
                                    1. Open Firebase Console -> gen-lang-client-0236707884 -> Realtime Database -> Create Database.
                                    2. Deploy `database.rules.json` from the project root (`firebase deploy --only database`).
                                    3. Rules require `auth != null` and restrict writes on `status`, `responses`, and `webrtc/answer` to `meta/ownerUid === auth.uid`.
                                    4. See `FIREBASE_SETUP.md` for full JSON schema.
                                """.trimIndent(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }
        }

        // 4. Full Activity & Command Log
        item {
            Text(
                text = "Command & Bridge Activity Log (${logs.size})",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        items(logs, key = { it.id }) { entry ->
            ActivityLogRow(entry)
        }

        item {
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    actionLabel: String,
    testTag: String,
    onAction: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(24.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Icon(
                        imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                        contentDescription = if (granted) "Granted" else "Action needed",
                        tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            FilledTonalButton(
                onClick = onAction,
                modifier = Modifier.testTag(testTag)
            ) {
                Text(actionLabel)
            }
        }
    }
}
