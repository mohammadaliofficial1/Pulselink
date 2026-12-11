package com.example.bridge

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjection
import android.util.Base64
import android.util.Log
import com.example.accessibility.RemoteInputDispatcher
import com.example.model.DeviceFileEntry
import com.example.model.FileTransferProgress
import com.example.model.RemoteInputEvent
import com.example.model.WebRtcSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.math.ceil

/**
 * Platform-Native Bridge: WebRTC PeerConnection, DataChannel & MediaStream Engine
 *
 * Implements:
 * - Peer-to-peer connection using Firebase RTDB signaling (offer, answer, ICE candidates)
 * - Ordered DataChannel (`remote-pulse-p2p`) for:
 *   1) Chunked file / photo transfer without server storage
 *   2) Remote input JSON events forwarded to Android AccessibilityService bridge
 * - MediaProjection ScreenCapturerAndroid VideoTrack attachment when screen capture is active
 */
class WebRtcPeerBridge(
    private val context: Context,
    private val fileStreamBridge: FileStreamBridge,
    private val inputDispatcher: RemoteInputDispatcher,
    private val scope: CoroutineScope
) {

    private val appContext = context.applicationContext

    private val _sessionState = MutableStateFlow(WebRtcSessionState())
    val sessionState: StateFlow<WebRtcSessionState> = _sessionState.asStateFlow()

    private val _events = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 32)
    val events: SharedFlow<Pair<String, String>> = _events.asSharedFlow()

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    private var screenCapturer: ScreenCapturerAndroid? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null

    @Volatile
    var remoteInputConsentProvider: () -> Boolean = { false }

    @Volatile
    var availableFilesProvider: suspend () -> List<DeviceFileEntry> = { emptyList() }

    private var onLocalIceCandidateCallback: ((sdpMid: String, sdpMLineIndex: Int, candidate: String) -> Unit)? = null
    private var onLocalAnswerCallback: ((type: String, sdp: String) -> Unit)? = null
    private var onLocalOfferCallback: ((type: String, sdp: String) -> Unit)? = null

    @Synchronized
    fun ensureInitialized() {
        if (factory != null) return
        val initOptions = PeerConnectionFactory.InitializationOptions.builder(appContext)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(initOptions)

        val egl = EglBase.create()
        eglBase = egl
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
    }

    fun startPeerSession(
        screenProjectionIntent: Intent? = null,
        createOfferIfInitiator: Boolean = true,
        onLocalIceCandidate: (sdpMid: String, sdpMLineIndex: Int, candidate: String) -> Unit,
        onLocalOffer: (type: String, sdp: String) -> Unit,
        onLocalAnswer: (type: String, sdp: String) -> Unit
    ) {
        ensureInitialized()
        closePeerSession()

        onLocalIceCandidateCallback = onLocalIceCandidate
        onLocalOfferCallback = onLocalOffer
        onLocalAnswerCallback = onLocalAnswer

        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        val pc = factory?.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(newState: PeerConnection.SignalingState?) {
                _sessionState.update { it.copy(peerState = newState?.name ?: "UNKNOWN") }
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                _sessionState.update { it.copy(iceConnectionState = newState?.name ?: "UNKNOWN") }
                emitEvent("WebRTC ICE", "ICE state -> ${newState?.name}")
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) {}

            override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {}

            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate ?: return
                _sessionState.update { it.copy(iceCandidatesExchanged = it.iceCandidatesExchanged + 1) }
                onLocalIceCandidateCallback?.invoke(
                    candidate.sdpMid ?: "0",
                    candidate.sdpMLineIndex,
                    candidate.sdp
                )
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}

            override fun onAddStream(stream: MediaStream?) {}

            override fun onRemoveStream(stream: MediaStream?) {}

            override fun onDataChannel(channel: DataChannel?) {
                channel ?: return
                attachDataChannel(channel)
            }

            override fun onRenegotiationNeeded() {}

            override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) {}
        })

        if (pc == null) {
            _sessionState.update { it.copy(peerState = "FAILED", lastError = "Failed to create PeerConnection") }
            return
        }
        peerConnection = pc

        // Create client-side DataChannel for P2P file streaming & remote input
        val dcInit = DataChannel.Init().apply {
            ordered = true
        }
        pc.createDataChannel("remote-pulse-p2p", dcInit)?.let { attachDataChannel(it) }

        if (screenProjectionIntent != null) {
            attachScreenProjectionTrack(screenProjectionIntent)
        }

        _sessionState.update {
            it.copy(
                peerState = "READY",
                iceConnectionState = "GATHERING",
                lastError = null
            )
        }

        if (createOfferIfInitiator) {
            val constraints = MediaConstraints()
            pc.createOffer(object : SimpleSdpObserver("CreateOffer") {
                override fun onCreateSuccess(sdp: SessionDescription?) {
                    sdp ?: return
                    pc.setLocalDescription(SimpleSdpObserver("SetLocalOffer") {
                        _sessionState.update { it.copy(localSdpType = sdp.type.canonicalForm()) }
                        onLocalOfferCallback?.invoke(sdp.type.canonicalForm(), sdp.description)
                    }, sdp)
                }
            }, constraints)
        }
    }

    fun handleRemoteOffer(type: String, sdp: String) {
        val pc = peerConnection ?: return
        val sdpType = SessionDescription.Type.fromCanonicalForm(type)
        val remoteDesc = SessionDescription(sdpType, sdp)
        _sessionState.update { it.copy(remoteOfferReceived = true) }

        pc.setRemoteDescription(SimpleSdpObserver("SetRemoteOffer") {
            pc.createAnswer(object : SimpleSdpObserver("CreateAnswer") {
                override fun onCreateSuccess(answerSdp: SessionDescription?) {
                    answerSdp ?: return
                    pc.setLocalDescription(SimpleSdpObserver("SetLocalAnswer") {
                        _sessionState.update { it.copy(localSdpType = answerSdp.type.canonicalForm()) }
                        onLocalAnswerCallback?.invoke(answerSdp.type.canonicalForm(), answerSdp.description)
                        emitEvent("WebRTC SDP", "Published local SDP answer")
                    }, answerSdp)
                }
            }, MediaConstraints())
        }, remoteDesc)
    }

    fun addRemoteIceCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        peerConnection?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
        _sessionState.update { it.copy(iceCandidatesExchanged = it.iceCandidatesExchanged + 1) }
    }

    fun attachScreenProjectionTrack(projectionIntent: Intent): Boolean {
        val pc = peerConnection ?: return false
        val currentFactory = factory ?: return false
        val currentEgl = eglBase ?: return false

        return try {
            stopScreenCaptureOnly()
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    stopScreenCaptureOnly()
                    emitEvent("Screen Mirror", "MediaProjection stopped by system")
                }
            }
            val capturer = ScreenCapturerAndroid(projectionIntent, callback)
            val helper = SurfaceTextureHelper.create("RemotePulseScreenThread", currentEgl.eglBaseContext)
            val source = currentFactory.createVideoSource(true)
            capturer.initialize(helper, appContext, source.capturerObserver)
            capturer.startCapture(720, 1280, 24)
            val track = currentFactory.createVideoTrack("remotepulse_screen_0", source)
            pc.addTrack(track, listOf("remotepulse_stream"))

            screenCapturer = capturer
            surfaceTextureHelper = helper
            videoSource = source
            localVideoTrack = track
            _sessionState.update { it.copy(screenMirrorActive = true) }
            emitEvent("Screen Mirror", "Attached live MediaProjection VideoTrack (720x1280@24fps)")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach ScreenCapturerAndroid", e)
            _sessionState.update { it.copy(screenMirrorActive = false, lastError = e.localizedMessage) }
            false
        }
    }

    fun stopScreenCaptureOnly() {
        runCatching { screenCapturer?.stopCapture() }
        runCatching { screenCapturer?.dispose() }
        runCatching { surfaceTextureHelper?.dispose() }
        runCatching { localVideoTrack?.dispose() }
        runCatching { videoSource?.dispose() }
        screenCapturer = null
        surfaceTextureHelper = null
        localVideoTrack = null
        videoSource = null
        _sessionState.update { it.copy(screenMirrorActive = false) }
    }

    fun streamFileOverDataChannel(entry: DeviceFileEntry) {
        scope.launch(Dispatchers.IO) {
            val transferId = "xfer_${UUID.randomUUID().toString().take(8)}"
            emitEvent("P2P Transfer", "Streaming ${entry.name} (${entry.sizeBytes} bytes) in 16 KB chunks")
            try {
                fileStreamBridge.streamFileChunks(entry, transferId).collect { (packet, progress) ->
                    val envelope = JSONObject().apply {
                        put("kind", "file_chunk")
                        put("transferId", packet.transferId)
                        put("fileName", packet.fileName)
                        put("mimeType", packet.mimeType)
                        put("totalBytes", packet.totalBytes)
                        put("chunkIndex", packet.chunkIndex)
                        put("totalChunks", packet.totalChunks)
                        put("progress", progress.progressFraction.toDouble())
                        put("isLast", packet.isLast)
                        put("payloadBase64", Base64.encodeToString(packet.bytes, Base64.NO_WRAP))
                    }.toString()

                    sendDataChannelText(envelope)
                    _sessionState.update { it.copy(activeTransfer = progress) }
                }
                emitEvent("P2P Transfer", "Completed direct P2P stream for ${entry.name}")
            } catch (e: Exception) {
                _sessionState.update { it.copy(lastError = e.localizedMessage) }
                emitEvent("P2P Transfer Error", e.localizedMessage ?: "Chunk stream failed")
            }
        }
    }

    fun sendInMemoryBytesOverDataChannel(
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        chunkSize: Int = FileStreamBridge.DEFAULT_CHUNK_SIZE
    ) {
        scope.launch(Dispatchers.IO) {
            val transferId = "cam_${UUID.randomUUID().toString().take(8)}"
            val totalChunks = ceil(bytes.size.toDouble() / chunkSize.toDouble()).toInt().coerceAtLeast(1)
            var offset = 0
            var idx = 0
            while (offset < bytes.size) {
                val end = (offset + chunkSize).coerceAtMost(bytes.size)
                val slice = bytes.copyOfRange(offset, end)
                val isLast = end >= bytes.size
                val progress = FileTransferProgress(
                    transferId = transferId,
                    fileName = fileName,
                    chunkIndex = idx + 1,
                    totalChunks = totalChunks,
                    bytesSent = end.toLong(),
                    totalBytes = bytes.size.toLong(),
                    completed = isLast
                )
                val json = JSONObject().apply {
                    put("kind", "camera_photo_chunk")
                    put("transferId", transferId)
                    put("fileName", fileName)
                    put("mimeType", mimeType)
                    put("totalBytes", bytes.size)
                    put("chunkIndex", idx)
                    put("totalChunks", totalChunks)
                    put("progress", progress.progressFraction.toDouble())
                    put("isLast", isLast)
                    put("payloadBase64", Base64.encodeToString(slice, Base64.NO_WRAP))
                }.toString()
                sendDataChannelText(json)
                _sessionState.update {
                    it.copy(
                        activeTransfer = progress,
                        lastCameraCaptureBytes = bytes.size
                    )
                }
                offset = end
                idx++
            }
            emitEvent("Camera P2P", "Prepared & framed ${bytes.size} bytes ($totalChunks chunks) for P2P DataChannel")
        }
    }

    private fun attachDataChannel(channel: DataChannel) {
        dataChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}

            override fun onStateChange() {
                val stateName = channel.state()?.name ?: "CLOSED"
                _sessionState.update { it.copy(dataChannelState = stateName) }
                emitEvent("DataChannel", "State -> $stateName")
            }

            override fun onMessage(buffer: DataChannel.Buffer?) {
                buffer ?: return
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                val text = String(bytes, StandardCharsets.UTF_8)
                handleIncomingDataChannelMessage(text)
            }
        })
        _sessionState.update { it.copy(dataChannelState = channel.state()?.name ?: "CONNECTING") }
    }

    fun handleIncomingDataChannelMessage(rawJson: String) {
        scope.launch {
            runCatching {
                val json = JSONObject(rawJson)
                when (json.optString("kind")) {
                    "request_file" -> {
                        val targetPath = json.optString("path")
                        val targetUri = json.optString("uri")
                        val entry = availableFilesProvider().firstOrNull {
                            it.uriString == targetUri || it.path == targetPath || it.name == targetPath
                        }
                        if (entry != null) {
                            streamFileOverDataChannel(entry)
                        } else {
                            emitEvent("File Request", "Requested file not found in scoped directories: $targetPath")
                        }
                    }

                    "remote_input" -> {
                        val event = parseRemoteInput(json)
                        if (event != null) {
                            val result = inputDispatcher.dispatch(event, remoteInputConsentProvider())
                            result.onSuccess { msg -> emitEvent("Remote Input", msg) }
                            result.onFailure { err -> emitEvent("Remote Input Blocked", err.message ?: "Denied") }
                        }
                    }
                }
            }.onFailure { err ->
                emitEvent("DataChannel Parse", err.message ?: "Malformed message")
            }
        }
    }

    private fun parseRemoteInput(json: JSONObject): RemoteInputEvent? {
        return when (json.optString("action").lowercase()) {
            "tap" -> RemoteInputEvent.Tap(
                x = json.optDouble("x", 0.0).toFloat(),
                y = json.optDouble("y", 0.0).toFloat()
            )
            "scroll" -> RemoteInputEvent.Scroll(
                startX = json.optDouble("startX", 500.0).toFloat(),
                startY = json.optDouble("startY", 1200.0).toFloat(),
                endX = json.optDouble("endX", 500.0).toFloat(),
                endY = json.optDouble("endY", 400.0).toFloat(),
                durationMs = json.optLong("durationMs", 280L)
            )
            "text" -> RemoteInputEvent.TextInput(json.optString("text"))
            "back", "home", "recents", "notifications" ->
                RemoteInputEvent.GlobalKey(json.optString("action"))
            else -> null
        }
    }

    private fun sendDataChannelText(payload: String): Boolean {
        val dc = dataChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false
        val bytes = payload.toByteArray(StandardCharsets.UTF_8)
        val buffer = DataChannel.Buffer(ByteBuffer.wrap(bytes), false)
        return dc.send(buffer)
    }

    fun closePeerSession() {
        stopScreenCaptureOnly()
        runCatching { dataChannel?.close() }
        runCatching { dataChannel?.dispose() }
        runCatching { peerConnection?.close() }
        runCatching { peerConnection?.dispose() }
        dataChannel = null
        peerConnection = null
        _sessionState.update {
            it.copy(
                peerState = "CLOSED",
                iceConnectionState = "CLOSED",
                dataChannelState = "CLOSED",
                screenMirrorActive = false,
                remoteOfferReceived = false
            )
        }
    }

    fun disposeAll() {
        closePeerSession()
        runCatching { factory?.dispose() }
        runCatching { eglBase?.release() }
        factory = null
        eglBase = null
    }

    private fun emitEvent(source: String, detail: String) {
        _events.tryEmit(source to detail)
    }

    private open class SimpleSdpObserver(
        private val label: String,
        private val onSetSuccessCallback: (() -> Unit)? = null
    ) : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) {}
        override fun onSetSuccess() {
            onSetSuccessCallback?.invoke()
        }
        override fun onCreateFailure(error: String?) {
            Log.w(TAG, "$label create failure: $error")
        }
        override fun onSetFailure(error: String?) {
            Log.w(TAG, "$label set failure: $error")
        }
    }

    private companion object {
        const val TAG = "WebRtcPeerBridge"
    }
}
