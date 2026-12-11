package com.example.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CameraFront
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.DeviceFileEntry
import com.example.model.FileTransferProgress
import com.example.model.PermissionSnapshot

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilesMediaScreen(
    files: List<DeviceFileEntry>,
    selectedDirectory: String,
    permissions: PermissionSnapshot,
    activeTransfer: FileTransferProgress?,
    lastCameraBytes: ByteArray?,
    onSelectDirectory: (String) -> Unit,
    onGrantFolderAccess: () -> Unit,
    onPickPhotoOrVideo: () -> Unit,
    onCaptureCameraPhoto: (lens: String) -> Unit,
    onRequestCameraPermission: () -> Unit,
    onStreamFileP2P: (DeviceFileEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    val directories = listOf("all", "pictures", "videos", "documents")

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Zero-Server-Storage Banner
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Direct P2P Media & File Streaming",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = "Media files are never uploaded to Firebase Storage. Grant scoped folder access (SAF) or pick photos/videos via Android Photo Picker to stream 16 KB chunks over WebRTC DataChannel.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onGrantFolderAccess,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("grant_saf_folder_button")
                        ) {
                            Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Grant Folder")
                        }
                        FilledTonalButton(
                            onClick = onPickPhotoOrVideo,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("photo_picker_button")
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Photo Picker")
                        }
                    }
                }
            }
        }

        // CameraX P2P Capture Card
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "CameraX Direct P2P Capture",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!permissions.cameraGranted) {
                        Text(
                            text = "Camera permission is required for remote capture_photo commands.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = onRequestCameraPermission,
                            modifier = Modifier.testTag("request_camera_button")
                        ) {
                            Icon(Icons.Rounded.CameraAlt, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Grant Camera Permission")
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledTonalButton(
                                onClick = { onCaptureCameraPhoto("back") },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("capture_back_camera_button")
                            ) {
                                Icon(Icons.Rounded.CameraAlt, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Back Camera")
                            }
                            FilledTonalButton(
                                onClick = { onCaptureCameraPhoto("front") },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("capture_front_camera_button")
                            ) {
                                Icon(Icons.Rounded.CameraFront, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Front Camera")
                            }
                        }
                    }

                    lastCameraBytes?.let { bytes ->
                        val bitmap = remember(bytes) {
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                        }
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = "Last captured CameraX preview",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Text(
                                text = "In-memory JPEG ready (${bytes.size / 1024} KB) • Framed for WebRTC DataChannel",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }

        // Active Chunk Transfer Progress
        if (activeTransfer != null) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (activeTransfer.completed) "Streamed: ${activeTransfer.fileName}" else "Streaming: ${activeTransfer.fileName}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = "Chunk ${activeTransfer.chunkIndex}/${activeTransfer.totalChunks}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        LinearProgressIndicator(
                            progress = { activeTransfer.progressFraction },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // Directory Filter Chips
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                directories.forEach { dir ->
                    FilterChip(
                        selected = selectedDirectory == dir,
                        onClick = { onSelectDirectory(dir) },
                        label = { Text(dir.replaceFirstChar { it.uppercaseChar() }) },
                        modifier = Modifier.testTag("filter_dir_$dir")
                    )
                }
            }
        }

        // File Entries
        if (files.isEmpty()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No files found in '$selectedDirectory'. Tap 'Grant Folder' or 'Photo Picker' to expose media for direct P2P streaming.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(files, key = { it.id }) { file ->
                FileEntryCard(
                    entry = file,
                    onStreamP2P = { onStreamFileP2P(file) }
                )
            }
        }
    }
}

@Composable
private fun FileEntryCard(
    entry: DeviceFileEntry,
    onStreamP2P: () -> Unit
) {
    val icon = when (entry.type) {
        "image" -> Icons.Rounded.Image
        "video" -> Icons.Rounded.VideoFile
        "folder" -> Icons.Rounded.Folder
        else -> Icons.Rounded.Description
    }
    val sizeLabel = when {
        entry.isDirectory -> "Folder"
        entry.sizeBytes < 1024 -> "${entry.sizeBytes} B"
        entry.sizeBytes < 1024 * 1024 -> "${entry.sizeBytes / 1024} KB"
        else -> String.format("%.1f MB", entry.sizeBytes / (1024f * 1024f))
    }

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
                contentDescription = entry.type,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(26.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${entry.sourceLabel} • $sizeLabel • ${entry.mimeType}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!entry.isDirectory) {
                FilledTonalButton(
                    onClick = onStreamP2P,
                    modifier = Modifier.testTag("stream_file_${entry.name}")
                ) {
                    Icon(Icons.Rounded.Send, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Stream")
                }
            }
        }
    }
}
