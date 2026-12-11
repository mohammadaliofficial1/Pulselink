package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwipeVertical
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.DeviceIdentity
import com.example.model.PermissionSnapshot
import com.example.model.RemoteInputEvent
import com.example.model.WebRtcSessionState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebRtcMirrorScreen(
    identity: DeviceIdentity,
    webRtcState: WebRtcSessionState,
    permissions: PermissionSnapshot,
    onStartWebRtc: () -> Unit,
    onStopWebRtc: () -> Unit,
    onRequestScreenMirror: () -> Unit,
    onStopScreenMirror: () -> Unit,
    onToggleRemoteInputConsent: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onTestRemoteInput: (RemoteInputEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. WebRTC Peer Connection & Firebase Signaling Card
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
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Hub,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "WebRTC P2P Signaling",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Text(
                        text = "Signaling Path: devices/${identity.deviceId}/webrtc/{offer, answer, iceCandidates}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StatusBadge("Peer", webRtcState.peerState, Modifier.weight(1f))
                        StatusBadge("ICE", webRtcState.iceConnectionState, Modifier.weight(1f))
                        StatusBadge("DataChannel", webRtcState.dataChannelState, Modifier.weight(1f))
                    }

                    Text(
                        text = "ICE Candidates Exchanged: ${webRtcState.iceCandidatesExchanged} • Local SDP: ${webRtcState.localSdpType ?: "none"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    webRtcState.lastError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onStartWebRtc,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("start_webrtc_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Start Peer")
                        }
                        OutlinedButton(
                            onClick = onStopWebRtc,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("stop_webrtc_button")
                        ) {
                            Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Close Peer")
                        }
                    }
                }
            }
        }

        // 2. MediaProjection Screen Mirroring Bridge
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
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Cast,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Screen Mirroring (MediaProjection)",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = if (webRtcState.screenMirrorActive) {
                            "Screen capture VideoTrack (720x1280 @ 24fps) is streaming via Foreground Service."
                        } else {
                            "Requires explicit Android MediaProjection prompt and foregroundServiceType=\"mediaProjection\" notification."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!webRtcState.screenMirrorActive) {
                            Button(
                                onClick = onRequestScreenMirror,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("start_screen_mirror_button")
                            ) {
                                Icon(Icons.Rounded.Cast, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Authorize & Start Screen Mirror")
                            }
                        } else {
                            Button(
                                onClick = onStopScreenMirror,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("stop_screen_mirror_button")
                            ) {
                                Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Stop Screen Mirroring")
                            }
                        }
                    }
                }
            }
        }

        // 3. AccessibilityService Remote Input Bridge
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
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Remote Input Bridge (Accessibility)",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (permissions.accessibilityEnabled) "AccessibilityService: ENABLED" else "AccessibilityService: DISABLED",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (permissions.accessibilityEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
                            )
                        }
                        Switch(
                            checked = permissions.remoteInputConsentEnabled,
                            onCheckedChange = onToggleRemoteInputConsent,
                            modifier = Modifier.testTag("remote_input_consent_switch")
                        )
                    }

                    Text(
                        text = "Remote taps, scrolls, text injection, and Back/Home events arriving over WebRTC DataChannel execute only when BOTH Android AccessibilityService is enabled AND this consent switch is ON.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (!permissions.accessibilityEnabled) {
                        FilledTonalButton(
                            onClick = onOpenAccessibilitySettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_accessibility_settings_button")
                        ) {
                            Text("Open Android Accessibility Settings")
                        }
                    }

                    Text(
                        text = "Test Local Input Bridge:",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AssistChip(
                            onClick = { onTestRemoteInput(RemoteInputEvent.Tap(300f, 500f)) },
                            label = { Text("Tap (300,500)") },
                            leadingIcon = { Icon(Icons.Rounded.TouchApp, null, Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("test_input_tap")
                        )
                        AssistChip(
                            onClick = { onTestRemoteInput(RemoteInputEvent.Scroll(500f, 1200f, 500f, 500f)) },
                            label = { Text("Scroll Up") },
                            leadingIcon = { Icon(Icons.Rounded.SwipeVertical, null, Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("test_input_scroll")
                        )
                        AssistChip(
                            onClick = { onTestRemoteInput(RemoteInputEvent.GlobalKey("back")) },
                            label = { Text("Back Key") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("test_input_back")
                        )
                        AssistChip(
                            onClick = { onTestRemoteInput(RemoteInputEvent.GlobalKey("home")) },
                            label = { Text("Home Key") },
                            leadingIcon = { Icon(Icons.Rounded.Home, null, Modifier.size(16.dp)) },
                            modifier = Modifier.testTag("test_input_home")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
