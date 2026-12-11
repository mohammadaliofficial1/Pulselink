package com.example.bridge

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.accessibility.RemoteControlAccessibilityService
import com.example.model.DeviceStatus
import com.example.model.LocationSnapshot
import com.example.model.NetworkTransport
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

/**
 * Platform-Native Bridge: Device Telemetry Collector
 *
 * Collects live Android device telemetry:
 * - Battery level (%) and charging state via ACTION_BATTERY_CHANGED & BatteryManager
 * - Active network transport ("wifi" | "mobile_data" | "none") via ConnectivityManager.NetworkCallback
 * - Foreground GPS/Network location via FusedLocationProviderClient (when permission granted)
 * - Active foreground app package via RemoteControlAccessibilityService (fallback to self package)
 */
class TelemetryMonitorBridge(private val context: Context) {

    private val appContext = context.applicationContext
    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(appContext)

    fun observeHardwareEvents(): Flow<Pair<Int, Boolean>> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val (level, charging) = readBattery(intent)
                trySend(level to charging)
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(receiver, filter)
        }
        trySend(readBattery(sticky))
        awaitClose {
            runCatching { appContext.unregisterReceiver(receiver) }
        }
    }

    fun observeNetworkTransport(): Flow<NetworkTransport> = callbackFlow {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(readNetworkTransport())
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(readNetworkTransport())
            }

            override fun onLost(network: Network) {
                trySend(readNetworkTransport())
            }
        }
        trySend(readNetworkTransport())
        runCatching { cm.registerDefaultNetworkCallback(callback) }
        awaitClose {
            runCatching { cm.unregisterNetworkCallback(callback) }
        }
    }

    suspend fun collectCurrentStatus(online: Boolean): DeviceStatus {
        val batteryIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val (batteryLevel, isCharging) = readBattery(batteryIntent)
        val networkType = readNetworkTransport()
        val location = fetchLocationIfPermitted()
        val activePkg = RemoteControlAccessibilityService.activePackage.value
            .ifBlank { appContext.packageName }

        return DeviceStatus(
            online = online,
            batteryLevel = batteryLevel,
            isCharging = isCharging,
            networkType = networkType,
            location = location,
            activeApp = activePkg,
            lastUpdated = System.currentTimeMillis()
        )
    }

    fun readBattery(intent: Intent?): Pair<Int, Boolean> {
        val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = if (intent != null) {
            val raw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (raw >= 0 && scale > 0) ((raw * 100f) / scale).toInt().coerceIn(0, 100)
            else bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        } else {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        }
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            bm.isCharging
        return level to charging
    }

    fun readNetworkTransport(): NetworkTransport {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return NetworkTransport.NONE
        val caps = cm.getNetworkCapabilities(network) ?: return NetworkTransport.NONE
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkTransport.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkTransport.MOBILE_DATA
            else -> NetworkTransport.NONE
        }
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private suspend fun fetchLocationIfPermitted(): LocationSnapshot? {
        if (!hasLocationPermission()) return null
        return try {
            val cts = CancellationTokenSource()
            val loc = fusedLocationClient
                .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
                .await()
                ?: fusedLocationClient.lastLocation.await()
            loc?.let {
                LocationSnapshot(
                    latitude = it.latitude,
                    longitude = it.longitude,
                    accuracy = it.accuracy,
                    timestamp = it.time
                )
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Location security exception: ${e.message}")
            null
        } catch (e: Exception) {
            Log.w(TAG, "Location unavailable: ${e.message}")
            null
        }
    }

    private companion object {
        const val TAG = "TelemetryMonitorBridge"
    }
}
