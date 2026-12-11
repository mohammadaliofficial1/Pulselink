package com.example.bridge

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import com.example.service.RemoteSessionForegroundService

/**
 * Platform-Native Bridge: MediaProjection Consent & Screen Capture Coordinator
 *
 * Holds the user-approved MediaProjection consent Intent and manages the mandatory
 * Android 14+ foreground service lifecycle before WebRTC ScreenCapturerAndroid starts.
 */
class ScreenCaptureBridge(private val context: Context) {

    private val appContext = context.applicationContext

    @Volatile
    var projectionResultCode: Int? = null
        private set

    @Volatile
    var projectionDataIntent: Intent? = null
        private set

    fun createConsentIntent(): Intent {
        val manager = appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return manager.createScreenCaptureIntent()
    }

    fun hasConsent(): Boolean {
        return projectionResultCode == Activity.RESULT_OK && projectionDataIntent != null
    }

    fun storeConsent(resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK && data != null) {
            projectionResultCode = resultCode
            projectionDataIntent = data
        } else {
            clearConsent()
        }
    }

    fun startForegroundProjectionService() {
        RemoteSessionForegroundService.start(appContext)
    }

    fun stopForegroundProjectionService() {
        RemoteSessionForegroundService.stop(appContext)
    }

    fun clearConsent() {
        projectionResultCode = null
        projectionDataIntent = null
        stopForegroundProjectionService()
    }
}
