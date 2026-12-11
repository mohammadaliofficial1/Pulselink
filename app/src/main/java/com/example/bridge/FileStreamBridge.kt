package com.example.bridge

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import com.example.model.DeviceFileEntry
import com.example.model.FileTransferProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import kotlin.math.ceil

data class FileChunkPacket(
    val transferId: String,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val chunkIndex: Int,
    val totalChunks: Int,
    val bytes: ByteArray,
    val isLast: Boolean
)

/**
 * Platform-Native Bridge: Zero-Server-Storage File Browser & Chunked P2P Streamer
 *
 * Uses Play-compliant Storage Access Framework (OpenDocumentTree), Android Photo Picker
 * (PickVisualMedia), and app-scoped workspace storage. Never uploads files to any cloud server;
 * reads file bytes in 16 KB chunks strictly on-demand for direct WebRTC DataChannel transmission.
 */
class FileStreamBridge(private val context: Context) {

    private val appContext = context.applicationContext
    private val workspaceDir: File
        get() = File(appContext.filesDir, "shared_workspace").apply { mkdirs() }

    suspend fun ensureWorkspaceSeeded() = withContext(Dispatchers.IO) {
        val pictures = File(workspaceDir, "pictures").apply { mkdirs() }
        val documents = File(workspaceDir, "documents").apply { mkdirs() }
        File(workspaceDir, "videos").mkdirs()

        val diagnosticNote = File(documents, "remotepulse_p2p_manifest.txt")
        if (!diagnosticNote.exists()) {
            diagnosticNote.writeText(
                """
                RemotePulse Zero-Server-Storage P2P Manifest
                --------------------------------------------
                Files in this workspace or SAF-granted folders are read directly
                in 16 KB chunks over WebRTC DataChannel. No media is ever uploaded
                to Firebase Storage or external file servers.
                """.trimIndent()
            )
        }
        val sampleInfo = File(pictures, "camera_handoff_readme.txt")
        if (!sampleInfo.exists()) {
            sampleInfo.writeText("Captured CameraX frames and shared photos can be streamed directly over P2P.")
        }
    }

    suspend fun listFiles(
        directoryFilter: String,
        scopedFolderUris: List<String>,
        pickedMediaUris: List<String>
    ): List<DeviceFileEntry> = withContext(Dispatchers.IO) {
        ensureWorkspaceSeeded()
        val entries = mutableListOf<DeviceFileEntry>()

        // 1. User-granted SAF folder trees (zero broad storage permissions required)
        scopedFolderUris.forEach { treeStr ->
            val treeUri = runCatching { Uri.parse(treeStr) }.getOrNull() ?: return@forEach
            val rootDoc = DocumentFile.fromTreeUri(appContext, treeUri) ?: return@forEach
            val folderLabel = rootDoc.name ?: "Shared Folder"
            rootDoc.listFiles().take(80).forEach { doc ->
                val name = doc.name ?: "unnamed"
                val mime = doc.type ?: guessMime(name)
                val classified = classifyType(doc.isDirectory, mime, name)
                if (matchesDirectoryFilter(directoryFilter, classified, folderLabel)) {
                    entries.add(
                        DeviceFileEntry(
                            id = doc.uri.toString(),
                            name = name,
                            path = "$folderLabel/$name",
                            uriString = doc.uri.toString(),
                            sizeBytes = if (doc.isDirectory) 0L else doc.length(),
                            mimeType = mime,
                            type = classified,
                            lastModified = doc.lastModified(),
                            isDirectory = doc.isDirectory,
                            sourceLabel = "SAF: $folderLabel"
                        )
                    )
                }
            }
        }

        // 2. Android Photo Picker selected items (zero-permission ephemeral/session media access)
        pickedMediaUris.forEach { uriStr ->
            val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return@forEach
            queryContentEntry(uri)?.let { entry ->
                if (matchesDirectoryFilter(directoryFilter, entry.type, "PhotoPicker")) {
                    entries.add(entry)
                }
            }
        }

        // 3. App-scoped workspace directories (pictures / videos / documents / general)
        val subDirs = when (directoryFilter.lowercase()) {
            "pictures" -> listOf(File(workspaceDir, "pictures"))
            "videos" -> listOf(File(workspaceDir, "videos"))
            "documents" -> listOf(File(workspaceDir, "documents"))
            else -> listOf(
                File(workspaceDir, "pictures"),
                File(workspaceDir, "videos"),
                File(workspaceDir, "documents"),
                workspaceDir
            )
        }
        val seenPaths = HashSet<String>()
        subDirs.forEach { dir ->
            dir.listFiles()?.forEach { file ->
                if (!seenPaths.add(file.absolutePath)) return@forEach
                val mime = if (file.isDirectory) "inode/directory" else guessMime(file.name)
                val classified = classifyType(file.isDirectory, mime, file.name)
                if (matchesDirectoryFilter(directoryFilter, classified, dir.name)) {
                    entries.add(
                        DeviceFileEntry(
                            id = file.absolutePath,
                            name = file.name,
                            path = file.relativeTo(workspaceDir).path,
                            uriString = Uri.fromFile(file).toString(),
                            sizeBytes = if (file.isDirectory) 0L else file.length(),
                            mimeType = mime,
                            type = classified,
                            lastModified = file.lastModified(),
                            isDirectory = file.isDirectory,
                            sourceLabel = "App Workspace"
                        )
                    )
                }
            }
        }

        entries.sortedWith(compareByDescending<DeviceFileEntry> { !it.isDirectory }.thenByDescending { it.lastModified })
    }

    fun streamFileChunks(
        entry: DeviceFileEntry,
        transferId: String,
        chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE
    ): Flow<Pair<FileChunkPacket, FileTransferProgress>> = flow {
        val uri = Uri.parse(entry.uriString)
        val input: InputStream = when (uri.scheme) {
            "file" -> File(requireNotNull(uri.path)).inputStream()
            else -> appContext.contentResolver.openInputStream(uri)
                ?: error("Unable to open input stream for ${entry.name}")
        }

        input.use { stream ->
            val totalBytes = entry.sizeBytes.coerceAtLeast(1L)
            val totalChunks = ceil(totalBytes.toDouble() / chunkSizeBytes.toDouble()).toInt().coerceAtLeast(1)
            val buffer = ByteArray(chunkSizeBytes)
            var chunkIndex = 0
            var bytesReadTotal = 0L

            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                val slice = buffer.copyOf(read)
                bytesReadTotal += read
                val isLast = bytesReadTotal >= entry.sizeBytes || read < chunkSizeBytes
                val packet = FileChunkPacket(
                    transferId = transferId,
                    fileName = entry.name,
                    mimeType = entry.mimeType,
                    totalBytes = entry.sizeBytes,
                    chunkIndex = chunkIndex,
                    totalChunks = totalChunks.coerceAtLeast(chunkIndex + 1),
                    bytes = slice,
                    isLast = isLast
                )
                val progress = FileTransferProgress(
                    transferId = transferId,
                    fileName = entry.name,
                    chunkIndex = chunkIndex + 1,
                    totalChunks = packet.totalChunks,
                    bytesSent = bytesReadTotal,
                    totalBytes = entry.sizeBytes.coerceAtLeast(bytesReadTotal),
                    completed = isLast
                )
                emit(packet to progress)
                chunkIndex++
            }

            if (chunkIndex == 0) {
                val packet = FileChunkPacket(
                    transferId = transferId,
                    fileName = entry.name,
                    mimeType = entry.mimeType,
                    totalBytes = 0L,
                    chunkIndex = 0,
                    totalChunks = 1,
                    bytes = ByteArray(0),
                    isLast = true
                )
                val progress = FileTransferProgress(
                    transferId = transferId,
                    fileName = entry.name,
                    chunkIndex = 1,
                    totalChunks = 1,
                    bytesSent = 0L,
                    totalBytes = 0L,
                    completed = true
                )
                emit(packet to progress)
            }
        }
    }.flowOn(Dispatchers.IO)

    fun saveCapturePreviewLocally(bytes: ByteArray, fileName: String): DeviceFileEntry {
        val pictures = File(workspaceDir, "pictures").apply { mkdirs() }
        val file = File(pictures, fileName)
        file.writeBytes(bytes)
        return DeviceFileEntry(
            id = file.absolutePath,
            name = file.name,
            path = "pictures/${file.name}",
            uriString = Uri.fromFile(file).toString(),
            sizeBytes = file.length(),
            mimeType = "image/jpeg",
            type = "image",
            lastModified = file.lastModified(),
            isDirectory = false,
            sourceLabel = "CameraX Capture"
        )
    }

    private fun queryContentEntry(uri: Uri): DeviceFileEntry? {
        val mime = appContext.contentResolver.getType(uri) ?: "application/octet-stream"
        var displayName = uri.lastPathSegment ?: "media_item"
        var size = 0L
        appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) displayName = cursor.getString(nameIdx) ?: displayName
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        val classified = classifyType(false, mime, displayName)
        return DeviceFileEntry(
            id = uri.toString(),
            name = displayName,
            path = "picker/$displayName",
            uriString = uri.toString(),
            sizeBytes = size,
            mimeType = mime,
            type = classified,
            lastModified = System.currentTimeMillis(),
            isDirectory = false,
            sourceLabel = "Photo Picker"
        )
    }

    private fun matchesDirectoryFilter(filter: String, type: String, folderLabel: String): Boolean {
        return when (filter.lowercase()) {
            "all", "general", "" -> true
            "pictures", "images" -> type == "image" || folderLabel.contains("pictures", ignoreCase = true)
            "videos" -> type == "video" || folderLabel.contains("videos", ignoreCase = true)
            "documents" -> type == "document" || folderLabel.contains("documents", ignoreCase = true)
            else -> true
        }
    }

    private fun classifyType(isDir: Boolean, mime: String, name: String): String {
        if (isDir) return "folder"
        return when {
            mime.startsWith("image/") -> "image"
            mime.startsWith("video/") -> "video"
            mime.startsWith("text/") || mime == "application/pdf" ||
                name.endsWith(".txt", true) || name.endsWith(".pdf", true) ||
                name.endsWith(".json", true) || name.endsWith(".md", true) -> "document"
            else -> "other"
        }
    }

    private fun guessMime(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 16 * 1024
    }
}
