package com.example.blindassistapp

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.example.blindassistapp.databinding.ActivityMainBinding
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import com.example.blindassistapp.detection.YoloDetector
import com.example.blindassistapp.depth.DepthEstimator
import com.example.blindassistapp.fusion.DistanceEstimator
import com.example.blindassistapp.fusion.NavigationAdvisor
import com.example.blindassistapp.fusion.SpatialAnalyzer
import com.example.blindassistapp.speech.VoiceFeedbackEngine
import com.example.blindassistapp.ui.BoundingBoxOverlay

class MainActivity : AppCompatActivity() {
    private lateinit var viewBinding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var yoloDetector: YoloDetector
    private lateinit var depthEstimator: DepthEstimator
    private lateinit var voiceFeedbackEngine: VoiceFeedbackEngine

    private val activityResultLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            var permissionGranted = true
            permissions.entries.forEach {
                if (it.key in REQUIRED_PERMISSIONS && !it.value)
                    permissionGranted = false
            }
            if (!permissionGranted) {
                Toast.makeText(baseContext, "Permission request denied", Toast.LENGTH_SHORT).show()
            } else {
                startCamera()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewBinding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(viewBinding.root)

        // Initialize YOLO
        yoloDetector = YoloDetector(this)
        
        // Initialize MiDaS Depth Estimator
        depthEstimator = DepthEstimator(this)

        // Initialize TTS
        voiceFeedbackEngine = VoiceFeedbackEngine(this)

        if (allPermissionsGranted()) {
            startCamera()
        } else {
            activityResultLauncher.launch(REQUIRED_PERMISSIONS)
        }

        cameraExecutor = Executors.newSingleThreadExecutor()
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()

            val preview = Preview.Builder()
                .build()
                .also {
                    it.setSurfaceProvider(viewBinding.viewFinder.surfaceProvider)
                }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        val targetSize = 320
                        val processedBitmap = ImageProcessingUtil.processImageProxy(imageProxy, targetSize, targetSize)

                        // Run YOLO Detection
                        val detections = yoloDetector.detect(processedBitmap)

                        // Run MiDaS Depth Estimation
                        val depthMap = depthEstimator.estimateDepth(processedBitmap)

                        // Calculate normalized distances
                        if (depthMap != null) {
                            val (globalMin, globalMax) = DistanceEstimator.getDepthRange(depthMap)
                            for (det in detections) {
                                DistanceEstimator.calculateDistance(det, depthMap, globalMin, globalMax)
                            }
                        }

                        // Determine spatial position
                        for (det in detections) {
                            det.spatialPosition = SpatialAnalyzer.getSpatialPosition(det.boundingBox, targetSize)
                        }

                        // Smart Navigation: analyze entire scene and produce one instruction
                        val navInstruction = NavigationAdvisor.analyze(detections, depthMap, targetSize)
                        voiceFeedbackEngine.speakNavigation(navInstruction)

                        // We must map the 320x320 bounding boxes back to the actual overlay View size.
                        // For simplicity in this stage, we assume the preview fills the screen and we scale the boxes.
                        val overlay = viewBinding.boundingBoxOverlay
                        val scaleX = overlay.width.toFloat() / targetSize
                        val scaleY = overlay.height.toFloat() / targetSize

                        val scaledDetections = detections.map { det ->
                            det.copy(
                                boundingBox = android.graphics.RectF(
                                    det.boundingBox.left * scaleX,
                                    det.boundingBox.top * scaleY,
                                    det.boundingBox.right * scaleX,
                                    det.boundingBox.bottom * scaleY
                                )
                            )
                        }

                        // Update UI on main thread
                        runOnUiThread {
                            overlay.setResults(scaledDetections)
                        }

                        imageProxy.close()
                    }
                }

            // Prefer ultra-wide rear camera, fallback to default rear
            val cameraSelector = getUltraWideCameraSelector(cameraProvider)

            try {
                // Unbind use cases before rebinding
                cameraProvider.unbindAll()

                // Bind use cases to camera
                cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageAnalyzer
                )

            } catch(exc: Exception) {
                Log.e("BlindAssistApp", "Use case binding failed", exc)
            }

        }, ContextCompat.getMainExecutor(this))
    }

    @androidx.camera.camera2.interop.ExperimentalCamera2Interop
    private fun getUltraWideCameraSelector(provider: ProcessCameraProvider): CameraSelector {
        try {
            val cameraInfos = provider.availableCameraInfos
            var widestCamera: androidx.camera.core.CameraInfo? = null
            var shortestFocalLength = Float.MAX_VALUE

            for (info in cameraInfos) {
                val camera2Info = Camera2CameraInfo.from(info)
                val lensFacing = camera2Info.getCameraCharacteristic(CameraCharacteristics.LENS_FACING)
                
                // Only consider rear-facing cameras
                if (lensFacing != CameraCharacteristics.LENS_FACING_BACK) continue

                val focalLengths = camera2Info.getCameraCharacteristic(
                    CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
                )

                if (focalLengths != null && focalLengths.isNotEmpty()) {
                    val minFocal = focalLengths.min()
                    Log.d("BlindAssistApp", "Rear camera found: focal=${minFocal}mm, id=${camera2Info.cameraId}")
                    if (minFocal < shortestFocalLength) {
                        shortestFocalLength = minFocal
                        widestCamera = info
                    }
                }
            }

            if (widestCamera != null) {
                Log.d("BlindAssistApp", "Selected ultra-wide camera: focal=${shortestFocalLength}mm")
                return CameraSelector.Builder()
                    .addCameraFilter { cameras -> cameras.filter { it == widestCamera } }
                    .build()
            }
        } catch (e: Exception) {
            Log.w("BlindAssistApp", "Ultra-wide selection failed, using default", e)
        }

        Log.d("BlindAssistApp", "No ultra-wide found, using default rear camera")
        return CameraSelector.DEFAULT_BACK_CAMERA
    }

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        voiceFeedbackEngine.shutdown()
    }

    companion object {
        private val REQUIRED_PERMISSIONS = mutableListOf(
            Manifest.permission.CAMERA
        ).apply {
        }.toTypedArray()
    }
}
