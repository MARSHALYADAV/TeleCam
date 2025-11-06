package com.example.telecam

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.telecam.databinding.ActivityMainBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var viewBinding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService
    private var imageCapture: ImageCapture? = null

    private val botToken = BuildConfig.TELEGRAM_BOT_TOKEN
    private val chatId = BuildConfig.TELEGRAM_CHAT_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d(TAG, "onCreate: Starting.")
        viewBinding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(viewBinding.root)
        Log.d(TAG, "onCreate: View is set.")

        cameraExecutor = Executors.newSingleThreadExecutor()
        Log.d(TAG, "onCreate: Camera executor created.")

        if (allPermissionsGranted()) {
            Log.d(TAG, "onCreate: Permissions already granted.")
            startCamera()
        } else {
            Log.d(TAG, "onCreate: Requesting permissions.")
            ActivityCompat.requestPermissions(
                this,
                REQUIRED_PERMISSIONS,
                REQUEST_CODE_PERMISSIONS
            )
        }
        Log.d(TAG, "onCreate: Finished.")
    }

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(
            baseContext, it
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startCamera() {
        Log.d(TAG, "startCamera: Initializing.")
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            Log.d(TAG, "startCamera: CameraProvider future is ready.")
            val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build()
                .also {
                    it.setSurfaceProvider(viewBinding.viewFinder.surfaceProvider)
                }
            Log.d(TAG, "startCamera: Preview is ready.")

            imageCapture = ImageCapture.Builder().build()
            Log.d(TAG, "startCamera: ImageCapture is ready.")

            val cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA

            try {
                cameraProvider.unbindAll()
                Log.d(TAG, "startCamera: Binding to lifecycle...")
                cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageCapture
                )
                Log.d(TAG, "startCamera: Bind successful. Scheduling photo capture.")
                viewBinding.viewFinder.postDelayed({ takePhoto() }, 1000)
            } catch (exc: Exception) {
                Log.e(TAG, "startCamera: Use case binding failed", exc)
                finish()
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun takePhoto() {
        Log.d(TAG, "takePhoto: Attempting to capture photo.")
        val imageCapture = imageCapture ?: return

        imageCapture.takePicture(
            cameraExecutor, // Changed to background executor
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    Log.d(TAG, "onCaptureSuccess: Photo captured successfully.")
                    try {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        sendPhotoToTelegram(bytes)
                    } finally {
                        image.close() // Ensure the image is closed
                    }
                }

                override fun onError(exc: ImageCaptureException) {
                    Log.e(TAG, "Photo capture failed: ${exc.message}", exc)
                }
            }
        )
    }

    private fun sendPhotoToTelegram(imageBytes: ByteArray) {
        Log.d(TAG, "sendPhotoToTelegram: Preparing to send photo.")
        // Increase the timeout to handle potentially slow network connections
        val client = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        val requestBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId)
            .addFormDataPart(
                "photo",
                "photo.jpg",
                imageBytes.toRequestBody("image/jpeg".toMediaType())
            )
            .build()

        val request = Request.Builder()
            .url("https://api.telegram.org/bot$botToken/sendPhoto")
            .post(requestBody)
            .build()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        Log.d(TAG, "sendPhotoToTelegram: Photo sent successfully")
                    } else {
                        Log.e(TAG, "sendPhotoToTelegram: Failed to send photo: ${response.code} ${response.body?.string()}")
                    }
                }
            } catch (e: Exception) {
                // Log the exception to get more details on the failure
                Log.e(TAG, "sendPhotoToTelegram: Exception while sending photo", e)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        Log.d(TAG, "onRequestPermissionsResult: Result received.")
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                Log.d(TAG, "onRequestPermissionsResult: Permissions granted.")
                startCamera()
            } else {
                Log.e(TAG, "onRequestPermissionsResult: Permissions not granted by the user.")
                finish()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "onDestroy: Activity is being destroyed.")
        cameraExecutor.shutdown()
    }

    companion object {
        private const val TAG = "TeleCam"
        private const val REQUEST_CODE_PERMISSIONS = 10
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA)
    }
}