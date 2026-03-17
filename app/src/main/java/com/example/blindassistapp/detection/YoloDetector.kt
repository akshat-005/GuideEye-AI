package com.example.blindassistapp.detection

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.util.Log
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.util.Collections

class YoloDetector(context: Context) {

    private var ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var ortSession: OrtSession? = null

    private val INPUT_SIZE = 320
    private val NUM_CLASSES = 80
    private val CONFIDENCE_THRESHOLD = 0.25f
    private val IOU_THRESHOLD = 0.45f

    // Minimum bounding box area as fraction of image (ignore tiny detections)
    private val MIN_BOX_AREA_FRACTION = 0.03f

    // Navigation-relevant object classes only
    private val NAVIGATION_WHITELIST = setOf(
        "person", "bicycle", "car", "motorcycle", "bus", "truck",
        "bench", "cat", "dog",
        "backpack", "suitcase",
        "bottle", "cup",
        "chair", "couch", "potted plant", "bed",
        "dining table", "toilet", "tv", "laptop",
        "refrigerator", "book", "clock", "vase"
    )

    init {
        try {
            // Always copy fresh to ensure latest model is used
            val modelFile = File(context.cacheDir, "yolov8n.onnx")
            context.assets.open("yolov8n.onnx").use { input ->
                modelFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            Log.d("YoloDetector", "Model copied to ${modelFile.absolutePath}, size: ${modelFile.length()}")
            ortSession = ortEnv.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
            Log.d("YoloDetector", "ONNX model loaded successfully")
        } catch (e: Exception) {
            Log.e("YoloDetector", "Failed to load ONNX model", e)
        }
    }

    fun detect(bitmap: Bitmap): List<DetectionResult> {
        val session = ortSession ?: run {
            Log.w("YoloDetector", "Session is null, skipping detection")
            return emptyList()
        }

        try {
            val floatBuffer = allocateBuffer(bitmap)
            val inputName = session.inputNames.iterator().next()
            val shape = longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())

            val inputTensor = OnnxTensor.createTensor(ortEnv, floatBuffer, shape)
            val inputs = Collections.singletonMap(inputName, inputTensor)

            val results = session.run(inputs)
            val outputTensor = results[0]

            val rawOutput = outputTensor.value

            val output2D: Array<FloatArray>

            when (rawOutput) {
                is Array<*> -> {
                    val first = (rawOutput as Array<*>)[0]
                    if (first is Array<*>) {
                        @Suppress("UNCHECKED_CAST")
                        output2D = first as Array<FloatArray>
                    } else if (first is FloatArray) {
                        @Suppress("UNCHECKED_CAST")
                        output2D = rawOutput as Array<FloatArray>
                    } else {
                        Log.e("YoloDetector", "Unexpected inner type: ${first?.javaClass}")
                        inputTensor.close()
                        results.close()
                        return emptyList()
                    }
                }
                else -> {
                    Log.e("YoloDetector", "Unexpected output type: ${rawOutput?.javaClass}")
                    inputTensor.close()
                    results.close()
                    return emptyList()
                }
            }

            Log.d("YoloDetector", "Output shape: [${output2D.size}, ${output2D[0].size}]")

            val detections = postprocess(output2D)

            // Filter: only navigation-relevant objects, and minimum box size
            val imageArea = (INPUT_SIZE * INPUT_SIZE).toFloat()
            val filtered = detections.filter { det ->
                val boxArea = (det.boundingBox.width() * det.boundingBox.height())
                det.text in NAVIGATION_WHITELIST && (boxArea / imageArea) >= MIN_BOX_AREA_FRACTION
            }

            inputTensor.close()
            results.close()

            Log.d("YoloDetector", "Detections: ${detections.size} raw, ${filtered.size} after filtering")
            return filtered

        } catch (e: Exception) {
            Log.e("YoloDetector", "Detection failed", e)
            return emptyList()
        }
    }

    private fun allocateBuffer(bitmap: Bitmap): FloatBuffer {
        val floatBuffer = FloatBuffer.allocate(3 * INPUT_SIZE * INPUT_SIZE)
        floatBuffer.rewind()

        val intValues = IntArray(INPUT_SIZE * INPUT_SIZE)
        bitmap.getPixels(intValues, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

        for (i in 0 until INPUT_SIZE) {
            for (j in 0 until INPUT_SIZE) {
                val pixelValue = intValues[i * INPUT_SIZE + j]
                floatBuffer.put(0 * INPUT_SIZE * INPUT_SIZE + i * INPUT_SIZE + j, ((pixelValue shr 16 and 0xFF) / 255.0f))
                floatBuffer.put(1 * INPUT_SIZE * INPUT_SIZE + i * INPUT_SIZE + j, ((pixelValue shr 8 and 0xFF) / 255.0f))
                floatBuffer.put(2 * INPUT_SIZE * INPUT_SIZE + i * INPUT_SIZE + j, ((pixelValue and 0xFF) / 255.0f))
            }
        }
        return floatBuffer
    }

    private fun postprocess(output: Array<FloatArray>): List<DetectionResult> {
        val detections = mutableListOf<DetectionResult>()
        val numAnchors = output[0].size
        val numMetrics = output.size

        for (i in 0 until numAnchors) {
            var maxClassScore = 0f
            var classId = -1

            for (c in 0 until NUM_CLASSES) {
                if (4 + c >= numMetrics) break
                val score = output[4 + c][i]
                if (score > maxClassScore) {
                    maxClassScore = score
                    classId = c
                }
            }

            if (maxClassScore > CONFIDENCE_THRESHOLD) {
                val x = output[0][i]
                val y = output[1][i]
                val w = output[2][i]
                val h = output[3][i]

                val left = x - w / 2
                val top = y - h / 2
                val right = x + w / 2
                val bottom = y + h / 2

                detections.add(
                    DetectionResult(
                        boundingBox = RectF(left, top, right, bottom),
                        text = LABELS.getOrElse(classId) { "Unknown" },
                        score = maxClassScore
                    )
                )
            }
        }

        return applyNMS(detections)
    }

    private fun applyNMS(detections: List<DetectionResult>): List<DetectionResult> {
        val sortedDetections = detections.sortedByDescending { it.score }
        val selected = mutableListOf<DetectionResult>()

        for (detection in sortedDetections) {
            var shouldSelect = true
            for (selectedDetection in selected) {
                if (detection.text == selectedDetection.text && calculateIoU(detection.boundingBox, selectedDetection.boundingBox) > IOU_THRESHOLD) {
                    shouldSelect = false
                    break
                }
            }
            if (shouldSelect) {
                selected.add(detection)
            }
        }
        return selected
    }

    private fun calculateIoU(box1: RectF, box2: RectF): Float {
        val x1 = Math.max(box1.left, box2.left)
        val y1 = Math.max(box1.top, box2.top)
        val x2 = Math.min(box1.right, box2.right)
        val y2 = Math.min(box1.bottom, box2.bottom)

        val intersectionArea = Math.max(0f, x2 - x1) * Math.max(0f, y2 - y1)
        val box1Area = (box1.right - box1.left) * (box1.bottom - box1.top)
        val box2Area = (box2.right - box2.left) * (box2.bottom - box2.top)

        return intersectionArea / (box1Area + box2Area - intersectionArea)
    }

    companion object {
        val LABELS = arrayOf(
            "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat", "traffic light",
            "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat", "dog", "horse", "sheep", "cow",
            "elephant", "bear", "zebra", "giraffe", "backpack", "umbrella", "handbag", "tie", "suitcase", "frisbee",
            "skis", "snowboard", "sports ball", "kite", "baseball bat", "baseball glove", "skateboard", "surfboard", "tennis racket", "bottle",
            "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple", "sandwich", "orange",
            "broccoli", "carrot", "hot dog", "pizza", "donut", "cake", "chair", "couch", "potted plant", "bed",
            "dining table", "toilet", "tv", "laptop", "mouse", "remote", "keyboard", "cell phone", "microwave", "oven",
            "toaster", "sink", "refrigerator", "book", "clock", "vase", "scissors", "teddy bear", "hair drier", "toothbrush"
        )
    }
}
