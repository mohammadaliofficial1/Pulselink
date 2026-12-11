package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.model.RemoteInputEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Platform-Native Bridge: Android AccessibilityService
 *
 * Responsibilities:
 * 1. Reports the current foreground application package name (when Accessibility permission is granted).
 * 2. Executes user-approved remote input events (Tap, Scroll, Text, Back/Home/Recents) dispatched
 *    from a paired Controller over WebRTC DataChannel.
 *
 * Security & Transparency:
 * - Requires BOTH system AccessibilityService activation AND the explicit in-app
 *   "Allow Remote Input" consent toggle before any gesture or global action is executed.
 */
class RemoteControlAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _serviceRunning.value = true
        Log.i(TAG, "RemoteControlAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()?.trim()
            if (!pkg.isNullOrBlank()) {
                _activePackage.value = pkg
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "RemoteControlAccessibilityService interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        _serviceRunning.value = false
    }

    fun executeRemoteInput(event: RemoteInputEvent): Result<String> {
        return when (event) {
            is RemoteInputEvent.Tap -> {
                val path = Path().apply { moveTo(event.x.coerceAtLeast(0f), event.y.coerceAtLeast(0f)) }
                val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
                val gesture = GestureDescription.Builder().addStroke(stroke).build()
                val dispatched = dispatchGesture(gesture, null, null)
                if (dispatched) Result.success("Tap dispatched at (${event.x.toInt()}, ${event.y.toInt()})")
                else Result.failure(IllegalStateException("Accessibility gesture dispatcher rejected tap"))
            }

            is RemoteInputEvent.Scroll -> {
                val path = Path().apply {
                    moveTo(event.startX.coerceAtLeast(0f), event.startY.coerceAtLeast(0f))
                    lineTo(event.endX.coerceAtLeast(0f), event.endY.coerceAtLeast(0f))
                }
                val stroke = GestureDescription.StrokeDescription(
                    path,
                    0L,
                    event.durationMs.coerceIn(100L, 1200L)
                )
                val gesture = GestureDescription.Builder().addStroke(stroke).build()
                val dispatched = dispatchGesture(gesture, null, null)
                if (dispatched) Result.success("Scroll dispatched (${event.startX.toInt()},${event.startY.toInt()} -> ${event.endX.toInt()},${event.endY.toInt()})")
                else Result.failure(IllegalStateException("Accessibility gesture dispatcher rejected scroll"))
            }

            is RemoteInputEvent.GlobalKey -> {
                val actionId = when (event.action.lowercase()) {
                    "back" -> GLOBAL_ACTION_BACK
                    "home" -> GLOBAL_ACTION_HOME
                    "recents" -> GLOBAL_ACTION_RECENTS
                    "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
                    else -> return Result.failure(IllegalArgumentException("Unsupported key action: ${event.action}"))
                }
                val ok = performGlobalAction(actionId)
                if (ok) Result.success("Global action '${event.action}' executed")
                else Result.failure(IllegalStateException("Failed global action '${event.action}'"))
            }

            is RemoteInputEvent.TextInput -> {
                val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (focused == null) {
                    Result.failure(IllegalStateException("No editable input node is currently focused"))
                } else {
                    val args = Bundle().apply {
                        putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                            event.text
                        )
                    }
                    val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    if (ok) Result.success("Injected ${event.text.length} chars into focused field")
                    else Result.failure(IllegalStateException("Focused node rejected ACTION_SET_TEXT"))
                }
            }
        }
    }

    companion object {
        private const val TAG = "RemoteAccessibility"

        @Volatile
        var instance: RemoteControlAccessibilityService? = null
            private set

        private val _serviceRunning = MutableStateFlow(false)
        val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

        private val _activePackage = MutableStateFlow("")
        val activePackage: StateFlow<String> = _activePackage.asStateFlow()

        fun isAccessibilityEnabledInSettings(context: Context): Boolean {
            val expectedComponent = ComponentName(context, RemoteControlAccessibilityService::class.java)
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val componentName = ComponentName.unflattenFromString(splitter.next())
                if (componentName == expectedComponent) return true
            }
            return false
        }
    }
}

/**
 * Clean modular bridge interface decoupling WebRTC DataChannel input parsing from
 * the Android AccessibilityService runtime.
 */
interface RemoteInputDispatcher {
    fun dispatch(event: RemoteInputEvent, userConsentGranted: Boolean): Result<String>
}

class AndroidRemoteInputDispatcher(
    private val context: Context
) : RemoteInputDispatcher {

    override fun dispatch(event: RemoteInputEvent, userConsentGranted: Boolean): Result<String> {
        if (!userConsentGranted) {
            return Result.failure(SecurityException("Remote input rejected: user consent toggle is OFF"))
        }
        val service = RemoteControlAccessibilityService.instance
            ?: return Result.failure(
                IllegalStateException(
                    if (RemoteControlAccessibilityService.isAccessibilityEnabledInSettings(context)) {
                        "Accessibility service is binding; please wait a moment"
                    } else {
                        "Accessibility service is not enabled in Android Settings"
                    }
                )
            )
        return service.executeRemoteInput(event)
    }
}
