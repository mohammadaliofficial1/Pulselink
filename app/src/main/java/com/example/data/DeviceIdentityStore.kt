package com.example.data

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.DeviceIdentity
import com.example.model.PairingStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom
import java.util.UUID

private val Context.identityDataStore: DataStore<Preferences> by preferencesDataStore(name = "remotepulse_identity")

class DeviceIdentityStore(private val context: Context) {

    private val appContext = context.applicationContext
    private val random = SecureRandom()

    val identityFlow: Flow<DeviceIdentity> = appContext.identityDataStore.data.map { prefs ->
        val deviceId = prefs[KEY_DEVICE_ID].orEmpty()
        val deviceName = prefs[KEY_DEVICE_NAME] ?: defaultDeviceLabel()
        val pairingCode = prefs[KEY_PAIRING_CODE].orEmpty()
        val pairingStatus = PairingStatus.fromWire(prefs[KEY_PAIRING_STATUS])
        val rtdbUrl = prefs[KEY_RTDB_URL] ?: DeviceIdentity.DEFAULT_RTDB_URL
        val controllerUid = prefs[KEY_CONTROLLER_UID]
        val remoteInput = prefs[KEY_REMOTE_INPUT_CONSENT] ?: false
        val scopedUris = prefs[KEY_SCOPED_TREE_URIS]?.toList()?.sorted().orEmpty()
        DeviceIdentity(
            deviceId = deviceId,
            deviceName = deviceName,
            pairingCode = pairingCode,
            pairingStatus = pairingStatus,
            rtdbUrl = rtdbUrl,
            controllerUid = controllerUid,
            remoteInputConsentEnabled = remoteInput,
            scopedFolderUris = scopedUris
        )
    }

    suspend fun ensureInitialized(): DeviceIdentity {
        val current = identityFlow.first()
        if (current.deviceId.isNotBlank() && current.pairingCode.isNotBlank()) {
            return current
        }
        val newId = current.deviceId.ifBlank { generateDeviceId() }
        val newCode = current.pairingCode.ifBlank { generatePairingCode() }
        val newName = current.deviceName.ifBlank { defaultDeviceLabel() }
        appContext.identityDataStore.edit { prefs ->
            prefs[KEY_DEVICE_ID] = newId
            prefs[KEY_PAIRING_CODE] = newCode
            prefs[KEY_DEVICE_NAME] = newName
            if (prefs[KEY_PAIRING_STATUS] == null) {
                prefs[KEY_PAIRING_STATUS] = PairingStatus.AWAITING_PAIR.wireValue
            }
            if (prefs[KEY_RTDB_URL] == null) {
                prefs[KEY_RTDB_URL] = DeviceIdentity.DEFAULT_RTDB_URL
            }
        }
        return identityFlow.first()
    }

    suspend fun rotatePairingCode(): String {
        val code = generatePairingCode()
        appContext.identityDataStore.edit { prefs ->
            prefs[KEY_PAIRING_CODE] = code
            prefs[KEY_PAIRING_STATUS] = PairingStatus.AWAITING_PAIR.wireValue
            prefs.remove(KEY_CONTROLLER_UID)
        }
        return code
    }

    suspend fun updatePairingStatus(status: PairingStatus, controllerUid: String? = null) {
        appContext.identityDataStore.edit { prefs ->
            prefs[KEY_PAIRING_STATUS] = status.wireValue
            if (controllerUid != null) {
                prefs[KEY_CONTROLLER_UID] = controllerUid
            } else if (status != PairingStatus.PAIRED) {
                prefs.remove(KEY_CONTROLLER_UID)
            }
        }
    }

    suspend fun updateRtdbUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        if (clean.isBlank()) return
        appContext.identityDataStore.edit { prefs ->
            prefs[KEY_RTDB_URL] = clean
        }
    }

    suspend fun updateDeviceName(name: String) {
        val clean = name.trim().take(80)
        if (clean.isBlank()) return
        appContext.identityDataStore.edit { prefs ->
            prefs[KEY_DEVICE_NAME] = clean
        }
    }

    suspend fun setRemoteInputConsent(enabled: Boolean) {
        appContext.identityDataStore.edit { prefs ->
            prefs[KEY_REMOTE_INPUT_CONSENT] = enabled
        }
    }

    suspend fun addScopedFolderUri(uriString: String) {
        appContext.identityDataStore.edit { prefs ->
            val current = prefs[KEY_SCOPED_TREE_URIS]?.toMutableSet() ?: mutableSetOf()
            current.add(uriString)
            prefs[KEY_SCOPED_TREE_URIS] = current
        }
    }

    suspend fun removeScopedFolderUri(uriString: String) {
        appContext.identityDataStore.edit { prefs ->
            val current = prefs[KEY_SCOPED_TREE_URIS]?.toMutableSet() ?: mutableSetOf()
            current.remove(uriString)
            prefs[KEY_SCOPED_TREE_URIS] = current
        }
    }

    private fun generateDeviceId(): String {
        val suffix = UUID.randomUUID().toString().replace("-", "").take(10)
        return "rp-$suffix"
    }

    private fun generatePairingCode(): String {
        val part1 = 100 + random.nextInt(900)
        val part2 = 100 + random.nextInt(900)
        return "$part1-$part2"
    }

    private fun defaultDeviceLabel(): String {
        val manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercaseChar() }
        val model = Build.MODEL
        return if (model.startsWith(manufacturer, ignoreCase = true)) {
            model.take(80)
        } else {
            "$manufacturer $model".take(80)
        }
    }

    private companion object {
        val KEY_DEVICE_ID = stringPreferencesKey("device_id")
        val KEY_DEVICE_NAME = stringPreferencesKey("device_name")
        val KEY_PAIRING_CODE = stringPreferencesKey("pairing_code")
        val KEY_PAIRING_STATUS = stringPreferencesKey("pairing_status")
        val KEY_RTDB_URL = stringPreferencesKey("rtdb_url")
        val KEY_CONTROLLER_UID = stringPreferencesKey("controller_uid")
        val KEY_REMOTE_INPUT_CONSENT = booleanPreferencesKey("remote_input_consent")
        val KEY_SCOPED_TREE_URIS = stringSetPreferencesKey("scoped_tree_uris")
    }
}
