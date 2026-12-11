package com.example.data

import android.util.Log
import com.example.model.CommandResponse
import com.example.model.CommandType
import com.example.model.DeviceIdentity
import com.example.model.DeviceStatus
import com.example.model.PairingStatus
import com.example.model.RemoteCommand
import com.example.model.RtdbConnectionState
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Firebase Realtime Database signaling & device telemetry repository.
 *
 * Syncs under `devices/{deviceId}/`:
 * - `meta`: ownerUid, controllerUid, deviceName, pairingCode, pairingStatus
 * - `status`: online, batteryLevel, isCharging, networkType, location, activeApp, lastUpdated
 * - `commands/{commandId}`: incoming controller commands
 * - `responses/{commandId}`: device execution results/acknowledgments
 * - `webrtc/{offer, answer, iceCandidates}`: WebRTC SDP & ICE signaling
 */
class RealtimeSignalingRepository(
    private val auth: FirebaseAuth = Firebase.auth
) {
    private var cachedUrl: String? = null
    private var cachedDb: FirebaseDatabase? = null

    private fun getDatabase(rtdbUrl: String): FirebaseDatabase {
        val normalized = rtdbUrl.trim().trimEnd('/').ifBlank { DeviceIdentity.DEFAULT_RTDB_URL }
        if (cachedDb != null && cachedUrl == normalized) {
            return cachedDb!!
        }
        val db = FirebaseDatabase.getInstance(normalized)
        cachedUrl = normalized
        cachedDb = db
        return db
    }

    private fun deviceRoot(rtdbUrl: String, deviceId: String): DatabaseReference {
        return getDatabase(rtdbUrl).reference.child("devices").child(deviceId)
    }

    fun observeConnectionState(rtdbUrl: String, deviceId: String): Flow<RtdbConnectionState> = callbackFlow {
        val db = runCatching { getDatabase(rtdbUrl) }.getOrElse { error ->
            trySend(
                RtdbConnectionState(
                    connected = false,
                    statusLabel = "Invalid RTDB URL",
                    errorMessage = error.localizedMessage ?: "Invalid Realtime Database URL"
                )
            )
            awaitClose { }
            return@callbackFlow
        }

        val connectedRef = db.getReference(".info/connected")
        val statusOnlineRef = db.reference.child("devices").child(deviceId).child("status").child("online")
        val lastUpdatedRef = db.reference.child("devices").child(deviceId).child("status").child("lastUpdated")

        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val connected = snapshot.getValue(Boolean::class.java) == true
                if (connected && auth.currentUser != null) {
                    statusOnlineRef.onDisconnect().setValue(false)
                    lastUpdatedRef.onDisconnect().setValue(ServerValue.TIMESTAMP)
                    statusOnlineRef.setValue(true)
                }
                trySend(
                    RtdbConnectionState(
                        connected = connected,
                        statusLabel = if (connected) "RTDB Connected" else "Connecting to RTDB",
                        lastSyncedAt = if (connected) System.currentTimeMillis() else 0L,
                        errorMessage = null
                    )
                )
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "RTDB connection listener cancelled: ${error.message}")
                trySend(
                    RtdbConnectionState(
                        connected = false,
                        statusLabel = "RTDB Unavailable",
                        errorMessage = error.message
                    )
                )
            }
        }
        connectedRef.addValueEventListener(listener)
        awaitClose { connectedRef.removeEventListener(listener) }
    }

    suspend fun syncDeviceMeta(identity: DeviceIdentity): Result<Unit> = try {
        val uid = auth.currentUser?.uid ?: error("User not signed in")
        val metaRef = deviceRoot(identity.rtdbUrl, identity.deviceId).child("meta")
        val payload = mutableMapOf<String, Any?>(
            "ownerUid" to uid,
            "controllerUid" to identity.controllerUid,
            "deviceName" to identity.deviceName,
            "pairingCode" to identity.pairingCode,
            "pairingStatus" to identity.pairingStatus.wireValue,
            "updatedAt" to ServerValue.TIMESTAMP
        )
        metaRef.updateChildren(payload).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to sync RTDB meta: ${e.message}")
        Result.failure(e)
    }

    suspend fun pushDeviceStatus(identity: DeviceIdentity, status: DeviceStatus): Result<Unit> = try {
        val uid = auth.currentUser?.uid ?: error("User not signed in")
        val root = deviceRoot(identity.rtdbUrl, identity.deviceId)
        val locationMap = status.location?.let {
            mapOf(
                "latitude" to it.latitude,
                "longitude" to it.longitude,
                "accuracy" to it.accuracy,
                "timestamp" to it.timestamp
            )
        }
        val statusMap = mutableMapOf<String, Any?>(
            "online" to status.online,
            "batteryLevel" to status.batteryLevel,
            "isCharging" to status.isCharging,
            "networkType" to status.networkType.wireValue,
            "activeApp" to status.activeApp,
            "lastUpdated" to ServerValue.TIMESTAMP
        )
        if (locationMap != null) {
            statusMap["location"] = locationMap
        }
        // Ensure meta/ownerUid exists before writing status per database.rules.json
        val metaSnap = root.child("meta").child("ownerUid").get().await()
        if (!metaSnap.exists()) {
            root.child("meta").updateChildren(
                mapOf(
                    "ownerUid" to uid,
                    "deviceName" to identity.deviceName,
                    "pairingCode" to identity.pairingCode,
                    "pairingStatus" to identity.pairingStatus.wireValue
                )
            ).await()
        }
        root.child("status").updateChildren(statusMap).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to push RTDB status: ${e.message}")
        Result.failure(e)
    }

    fun observePairingMeta(rtdbUrl: String, deviceId: String): Flow<Pair<PairingStatus, String?>> = callbackFlow {
        val metaRef = deviceRoot(rtdbUrl, deviceId).child("meta")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val statusStr = snapshot.child("pairingStatus").getValue(String::class.java)
                val controllerUid = snapshot.child("controllerUid").getValue(String::class.java)
                trySend(PairingStatus.fromWire(statusStr) to controllerUid)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observePairingMeta cancelled: ${error.message}")
            }
        }
        metaRef.addValueEventListener(listener)
        awaitClose { metaRef.removeEventListener(listener) }
    }

    fun observeCommands(rtdbUrl: String, deviceId: String): Flow<RemoteCommand> = callbackFlow {
        val commandsRef = deviceRoot(rtdbUrl, deviceId).child("commands")
        val processedIds = mutableSetOf<String>()
        val listener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val cmdId = snapshot.key ?: return
                if (!processedIds.add(cmdId)) return
                parseCommand(cmdId, snapshot)?.let { trySend(it) }
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
                val cmdId = snapshot.key ?: return
                parseCommand(cmdId, snapshot)?.let { trySend(it) }
            }

            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observeCommands cancelled: ${error.message}")
            }
        }
        commandsRef.addChildEventListener(listener)
        awaitClose { commandsRef.removeEventListener(listener) }
    }

    suspend fun writeCommandResponse(
        rtdbUrl: String,
        deviceId: String,
        response: CommandResponse
    ): Result<Unit> = try {
        val ref = deviceRoot(rtdbUrl, deviceId).child("responses").child(response.commandId)
        val payload = mutableMapOf<String, Any?>(
            "commandId" to response.commandId,
            "type" to response.type,
            "status" to response.status,
            "data" to response.data,
            "errorMessage" to response.errorMessage,
            "respondedAt" to ServerValue.TIMESTAMP
        )
        ref.setValue(payload).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Failed to write RTDB response: ${e.message}")
        Result.failure(e)
    }

    suspend fun enqueueSelfTestCommand(
        rtdbUrl: String,
        deviceId: String,
        type: CommandType,
        payload: Map<String, Any?> = emptyMap()
    ): Result<String> = try {
        val uid = auth.currentUser?.uid ?: error("User not signed in")
        val cmdRef = deviceRoot(rtdbUrl, deviceId).child("commands").push()
        val cmdId = cmdRef.key ?: "cmd_${System.currentTimeMillis()}"
        cmdRef.setValue(
            mapOf(
                "type" to type.wireValue,
                "payload" to payload,
                "issuedBy" to uid,
                "createdAt" to ServerValue.TIMESTAMP
            )
        ).await()
        Result.success(cmdId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    fun observeWebRtcOffer(rtdbUrl: String, deviceId: String): Flow<Pair<String, String>?> = callbackFlow {
        val offerRef = deviceRoot(rtdbUrl, deviceId).child("webrtc").child("offer")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val sdp = snapshot.child("sdp").getValue(String::class.java)
                val type = snapshot.child("type").getValue(String::class.java)
                if (!sdp.isNullOrBlank() && !type.isNullOrBlank()) {
                    trySend(type to sdp)
                } else {
                    trySend(null)
                }
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observeWebRtcOffer cancelled: ${error.message}")
            }
        }
        offerRef.addValueEventListener(listener)
        awaitClose { offerRef.removeEventListener(listener) }
    }

    fun observeControllerIceCandidates(
        rtdbUrl: String,
        deviceId: String
    ): Flow<Triple<String, Int, String>> = callbackFlow {
        val iceRef = deviceRoot(rtdbUrl, deviceId).child("webrtc").child("iceCandidates").child("controller")
        val listener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val sdpMid = snapshot.child("sdpMid").getValue(String::class.java) ?: return
                val sdpMLineIndex = (snapshot.child("sdpMLineIndex").value as? Number)?.toInt() ?: 0
                val candidate = snapshot.child("candidate").getValue(String::class.java) ?: return
                trySend(Triple(sdpMid, sdpMLineIndex, candidate))
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onChildRemoved(snapshot: DataSnapshot) {}
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) {}
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observeControllerIceCandidates cancelled: ${error.message}")
            }
        }
        iceRef.addChildEventListener(listener)
        awaitClose { iceRef.removeEventListener(listener) }
    }

    suspend fun publishWebRtcAnswer(
        rtdbUrl: String,
        deviceId: String,
        sdpType: String,
        sdp: String
    ): Result<Unit> = try {
        val uid = auth.currentUser?.uid ?: error("User not signed in")
        val answerRef = deviceRoot(rtdbUrl, deviceId).child("webrtc").child("answer")
        answerRef.setValue(
            mapOf(
                "type" to sdpType,
                "sdp" to sdp,
                "senderUid" to uid,
                "createdAt" to ServerValue.TIMESTAMP
            )
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun publishDeviceIceCandidate(
        rtdbUrl: String,
        deviceId: String,
        sdpMid: String,
        sdpMLineIndex: Int,
        candidate: String
    ): Result<Unit> = try {
        val ref = deviceRoot(rtdbUrl, deviceId)
            .child("webrtc")
            .child("iceCandidates")
            .child("device")
            .push()
        ref.setValue(
            mapOf(
                "sdpMid" to sdpMid,
                "sdpMLineIndex" to sdpMLineIndex,
                "candidate" to candidate,
                "createdAt" to ServerValue.TIMESTAMP
            )
        ).await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    suspend fun clearWebRtcSignaling(rtdbUrl: String, deviceId: String): Result<Unit> = try {
        deviceRoot(rtdbUrl, deviceId).child("webrtc").removeValue().await()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun parseCommand(cmdId: String, snapshot: DataSnapshot): RemoteCommand? {
        val typeRaw = snapshot.child("type").getValue(String::class.java)
        val cmdType = CommandType.fromWire(typeRaw) ?: return null
        val issuedBy = snapshot.child("issuedBy").getValue(String::class.java).orEmpty()
        val createdAt = (snapshot.child("createdAt").value as? Number)?.toLong() ?: System.currentTimeMillis()
        @Suppress("UNCHECKED_CAST")
        val payload = (snapshot.child("payload").value as? Map<String, Any?>) ?: emptyMap()
        return RemoteCommand(
            commandId = cmdId,
            type = cmdType,
            payload = payload,
            issuedBy = issuedBy,
            createdAt = createdAt
        )
    }

    private companion object {
        const val TAG = "RealtimeSignalingRepo"
    }
}
