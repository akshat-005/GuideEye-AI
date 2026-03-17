package com.example.blindassistapp

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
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
import com.example.blindassistapp.fusion.HazardAnalyzer
import com.example.blindassistapp.fusion.NavigationAdvisor
import com.example.blindassistapp.fusion.ObstacleTracker
import com.example.blindassistapp.fusion.SpatialAnalyzer
import com.example.blindassistapp.speech.VoiceFeedbackEngine

class MainActivity : AppCompatActivity() {
    private lateinit var viewBinding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var yoloDetector: YoloDetector
    private lateinit var depthEstimator: DepthEstimator
    private lateinit var voiceFeedbackEngine: VoiceFeedbackEngine
    private val obstacleTracker = ObstacleTracker()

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

        yoloDetector = YoloDetector(this)
        depthEstimator = DepthEstimator(this)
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

                        // ── Step 1: Process camera frame ──
                        val processedBitmap = ImageProcessingUtil.processImageProxy(imageProxy, targetSize, targetSize)

                        // ── Step 2: YOLO Detection (filtered for nav objects) ──
                        val detections = yoloDetector.detect(processedBitmap).toMutableList()

                        // ── Step 3: MiDaS Depth Estimation ──
                        val depthMap = depthEstimator.estimateDepth(processedBitmap)

                        // ── Step 4: Calculate distances (cm) ──
                        var globalMin = 0f
                        var globalMax = 1f
                        if (depthMap != null) {
                            val range = DistanceEstimator.getDepthRange(depthMap)
                            globalMin = range.first
                            globalMax = range.second
                            for (det in detections) {
                                DistanceEstimator.calculateDistance(det, depthMap, globalMin, globalMax, targetSize)
                            }
                        }

                        // ── Step 5: Spatial + Vertical region ──
                        for (det in detections) {
                            det.spatialPosition = SpatialAnalyzer.getSpatialPosition(det.boundingBox, targetSize)
                            det.verticalRegion = SpatialAnalyzer.getVerticalRegion(det.boundingBox, targetSize)
                        }

                        // ── Step 6: Hazard Analysis (ground + structural) ──
                        if (depthMap != null) {
                            val hazards = HazardAnalyzer.analyzeHazards(depthMap, globalMin, globalMax, targetSize)
                            for (h in hazards) {
                                if (h.spatialPosition == null) {
                                    h.spatialPosition = SpatialAnalyzer.getSpatialPosition(h.boundingBox, targetSize)
                                }
                                if (h.verticalRegion == null) {
                                    h.verticalRegion = SpatialAnalyzer.getVerticalRegion(h.boundingBox, targetSize)
                                }
                            }
                            detections.addAll(hazards)
                        }

                        // ── Step 7: Obstacle tracking with memory ──
                        val trackedObstacles = obstacleTracker.processFrame(detections)

                        // ── Step 8: Predictive navigation (4-tier warnings) ──
                        val navInstruction = NavigationAdvisor.analyze(trackedObstacles, detections, targetSize)

                        // ── Step 9: Voice guidance ──
                        voiceFeedbackEngine.speakNavigation(navInstruction)

                        // ── Step 10: Update NavigationOverlay UI ──
                        val overlay = viewBinding.navigationOverlay
                        val scaleX = overlay.width.toFloat() / targetSize
                        val scaleY = overlay.height.toFloat() / targetSize

                        // Scale primary obstacle bbox
                        val primaryObstacle = navInstruction.primaryObstacle?.let { det ->
                            det.copy(
                                boundingBox = android.graphics.RectF(
                                    det.boundingBox.left * scaleX,
                                    det.boundingBox.top * scaleY,
                                    det.boundingBox.right * scaleX,
                                    det.boundingBox.bottom * scaleY
                                )
                            )
                        }

                        // Scale remembered (not currently visible) obstacles
                        val rememberedDets = trackedObstacles
                            .filter { !it.isCurrentlyVisible }
                            .mapNotNull { track ->
                                val scaledBox = android.graphics.RectF(
                                    track.bbox.left * scaleX,
                                    track.bbox.top * scaleY,
                                    track.bbox.right * scaleX,
                                    track.bbox.bottom * scaleY
                                )
                                com.example.blindassistapp.detection.DetectionResult(
                                    boundingBox = scaledBox,
                                    text = track.label,
                                    score = 0.5f,
                                    distanceMeters = track.distanceCm
                                )
                            }

                        // Zone clearance (0 = blocked, 1 = clear)
                        val clearThreshold = 150f
                        val leftDist = trackedObstacles
                            .filter { it.zone == SpatialAnalyzer.Position.LEFT }
                            .minByOrNull { it.distanceCm }?.distanceCm ?: Float.MAX_VALUE
                        val centerDist = trackedObstacles
                            .filter { it.zone == SpatialAnalyzer.Position.CENTER }
                            .minByOrNull { it.distanceCm }?.distanceCm ?: Float.MAX_VALUE
                        val rightDist = trackedObstacles
                            .filter { it.zone == SpatialAnalyzer.Position.RIGHT }
                            .minByOrNull { it.distanceCm }?.distanceCm ?: Float.MAX_VALUE

                        val hasGroundHazard = detections.any {
                            it.text.contains("ground hazard", true) ||
                            it.text.contains("wall", true)
                        }

                        runOnUiThread {
                            overlay.update(
                                navInstruction,
                                primaryObstacle,
                                (leftDist / clearThreshold).coerceIn(0f, 1f),
                                (centerDist / clearThreshold).coerceIn(0f, 1f),
                                (rightDist / clearThreshold).coerceIn(0f, 1f),
                                hasGroundHazard,
                                rememberedDets
                            )
                        }

                        imageProxy.close()
                    }
                }

            // Prefer ultra-wide rear camera
            val cameraSelector = getUltraWideCameraSelector(cameraProvider)

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalyzer)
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
                if (lensFacing != CameraCharacteristics.LENS_FACING_BACK) continue

                val focalLengths = camera2Info.getCameraCharacteristic(
                    CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS
                )
                if (focalLengths != null && focalLengths.isNotEmpty()) {
                    val minFocal = focalLengths.min()
                    Log.d("BlindAssistApp", "Rear camera: focal=${minFocal}mm, id=${camera2Info.cameraId}")
                    if (minFocal < shortestFocalLength) {
                        shortestFocalLength = minFocal
                        widestCamera = info
                    }
                }
            }

            if (widestCamera != null) {
                Log.d("BlindAssistApp", "Selected ultra-wide: focal=${shortestFocalLength}mm")
                return CameraSelector.Builder()
                    .addCameraFilter { cameras -> cameras.filter { it == widestCamera } }
                    .build()
            }
        } catch (e: Exception) {
            Log.w("BlindAssistApp", "Ultra-wide selection failed", e)
        }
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
        ).apply { }.toTypedArray()
    }
}
