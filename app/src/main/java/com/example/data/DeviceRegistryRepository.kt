package com.example.data

import com.example.model.DeviceIdentity
import com.example.model.DeviceRegistration
import com.example.model.DeviceStatus
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class DeviceRegistryRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
    }

    fun observeDevices(userId: String): Flow<List<DeviceRegistration>> = flow {
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch" }
        val path = "users/$uid/devices"
        emitAll(
            db.collection("users")
                .document(uid)
                .collection("devices")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        DeviceRegistration::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertDeviceRegistration(
        identity: DeviceIdentity,
        status: DeviceStatus
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/devices/${identity.deviceId}"
        return try {
            val uid = requireUserId()
            require(identity.deviceId.isNotBlank() && identity.deviceId.length <= 128) {
                "Invalid deviceId"
            }
            val safeName = identity.deviceName.trim().ifBlank { "Android Client" }.take(80)
            val safeCode = identity.pairingCode.trim().take(16)
            require(safeCode.length in 6..16) { "Invalid pairingCode length" }

            val docRef = db.collection("users")
                .document(uid)
                .collection("devices")
                .document(identity.deviceId)
            docPath = docRef.path

            val existing = docRef.get().await()
            if (existing.exists()) {
                val updatePayload = mutableMapOf<String, Any>(
                    "deviceName" to safeName,
                    "pairingCode" to safeCode,
                    "pairingStatus" to identity.pairingStatus.wireValue,
                    "online" to status.online,
                    "batteryLevel" to status.batteryLevel.coerceIn(0, 100),
                    "networkType" to status.networkType.wireValue,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (identity.rtdbUrl.isNotBlank()) {
                    updatePayload["rtdbUrl"] = identity.rtdbUrl.take(300)
                }
                docRef.update(updatePayload).await()
            } else {
                val createPayload = mutableMapOf<String, Any>(
                    "userId" to uid,
                    "deviceId" to identity.deviceId,
                    "deviceName" to safeName,
                    "pairingCode" to safeCode,
                    "pairingStatus" to identity.pairingStatus.wireValue,
                    "online" to status.online,
                    "batteryLevel" to status.batteryLevel.coerceIn(0, 100),
                    "networkType" to status.networkType.wireValue,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (identity.rtdbUrl.isNotBlank()) {
                    createPayload["rtdbUrl"] = identity.rtdbUrl.take(300)
                }
                docRef.set(createPayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }
}
