package com.example.bridge

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CapturedPhotoResult(
    val lens: String,
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val timestamp: Long
)

/**
 * Platform-Native Bridge: CameraX In-Memory Photo Capture
 *
 * Captures front or back camera JPEG bytes directly into memory for peer-to-peer WebRTC
 * DataChannel chunk transfer — zero server storage.
 */
class CameraCaptureBridge(private val context: Context) {

    private val appContext = context.applicationContext

    fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun captureInMemoryPhoto(
        lifecycleOwner: LifecycleOwner,
        lens: String = "back"
    ): Result<CapturedPhotoResult> {
        if (!hasCameraPermission()) {
            return Result.failure(SecurityException("CAMERA permission is not granted"))
        }

        return try {
            val provider = getCameraProvider()
            val selector = if (lens.equals("front", ignoreCase = true)) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            val imageCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()

            withContext(Dispatchers.Main) {
                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, selector, imageCapture)
            }

            val jpegBytesAndSize = suspendCancellableCoroutine<Triple<ByteArray, Int, Int>> { cont ->
                val executor = ContextCompat.getMainExecutor(appContext)
                imageCapture.takePicture(
                    executor,
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) {
                            try {
                                val bytes = extractJpegBytes(image)
                                val w = image.width
                                val h = image.height
                                image.close()
                                cont.resume(Triple(bytes, w, h))
                            } catch (e: Exception) {
                                image.close()
                                cont.resumeWithException(e)
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            cont.resumeWithException(exception)
                        }
                    }
                )
            }

            withContext(Dispatchers.Main) {
                provider.unbindAll()
            }

            Result.success(
                CapturedPhotoResult(
                    lens = if (lens.equals("front", ignoreCase = true)) "front" else "back",
                    jpegBytes = jpegBytesAndSize.first,
                    width = jpegBytesAndSize.second,
                    height = jpegBytesAndSize.third,
                    timestamp = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun getCameraProvider(): ProcessCameraProvider =
        suspendCancellableCoroutine { cont ->
            val future = ProcessCameraProvider.getInstance(appContext)
            future.addListener(
                {
                    try {
                        cont.resume(future.get())
                    } catch (e: Exception) {
                        cont.resumeWithException(e)
                    }
                },
                ContextCompat.getMainExecutor(appContext)
            )
        }

    private fun extractJpegBytes(image: ImageProxy): ByteArray {
        val plane = image.planes.firstOrNull()
            ?: error("CameraX ImageProxy contained no image planes")
        val buffer = plane.buffer
        buffer.rewind()
        val raw = ByteArray(buffer.remaining())
        buffer.get(raw)
        // Re-encode via Bitmap if needed to ensure compact P2P transfer size
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return raw
        val out = ByteArrayOutputStream()
        decoded.compress(Bitmap.CompressFormat.JPEG, 82, out)
        decoded.recycle()
        return out.toByteArray()
    }
}
