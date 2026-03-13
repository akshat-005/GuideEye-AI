package com.example.blindassistapp.depth

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer
import java.util.Collections

class DepthEstimator(context: Context) {

    private var ortEnv: OrtEnvironment = OrtEnvironment.getEnvironment()
    private var ortSession: OrtSession? = null

    init {
        try {
            // Copy the 66MB model from assets to a local file so ONNX can memory-map it
            val modelFile = File(context.cacheDir, "midas.onnx")
            if (!modelFile.exists()) {
                context.assets.open("midas.onnx").use { input ->
                    modelFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            ortSession = ortEnv.createSession(modelFile.absolutePath, OrtSession.SessionOptions())
            Log.d("DepthEstimator", "MiDaS model loaded successfully from file")
        } catch (e: Exception) {
            Log.e("DepthEstimator", "Failed to load MiDaS model", e)
        }
    }

    fun estimateDepth(bitmap: Bitmap): Array<FloatArray>? {
        val session = ortSession ?: run {
            Log.w("DepthEstimator", "Session is null, skipping depth estimation")
            return null
        }

        try {
            val midasInputSize = 256
            val resizedBitmap = Bitmap.createScaledBitmap(bitmap, midasInputSize, midasInputSize, true)

            val floatBuffer = allocateBuffer(resizedBitmap, midasInputSize)
            val inputName = session.inputNames.iterator().next()
            val shape = longArrayOf(1, 3, midasInputSize.toLong(), midasInputSize.toLong())

            val inputTensor = OnnxTensor.createTensor(ortEnv, floatBuffer, shape)
            val inputs = Collections.singletonMap(inputName, inputTensor)

            val results = session.run(inputs)
            val outputTensor = results[0]

            val rawOutput = outputTensor.value

            val depthMap: Array<FloatArray>

            when (rawOutput) {
                is Array<*> -> {
                    val first = (rawOutput as Array<*>)[0]
                    if (first is Array<*>) {
                        @Suppress("UNCHECKED_CAST")
                        depthMap = first as Array<FloatArray>
                    } else if (first is FloatArray) {
                        @Suppress("UNCHECKED_CAST")
                        depthMap = rawOutput as Array<FloatArray>
                    } else {
                        Log.e("DepthEstimator", "Unexpected inner type: ${first?.javaClass}")
                        inputTensor.close()
                        results.close()
                        return null
                    }
                }
                else -> {
                    Log.e("DepthEstimator", "Unexpected output type: ${rawOutput?.javaClass}")
                    inputTensor.close()
                    results.close()
                    return null
                }
            }

            Log.d("DepthEstimator", "Depth map shape: [${depthMap.size}, ${depthMap[0].size}]")

            inputTensor.close()
            results.close()

            val targetSize = bitmap.width
            return upsampleDepthMap(depthMap, depthMap.size, targetSize)

        } catch (e: Exception) {
            Log.e("DepthEstimator", "Depth estimation failed", e)
            return null
        }
    }

    private fun allocateBuffer(bitmap: Bitmap, inputSize: Int): FloatBuffer {
        val floatBuffer = FloatBuffer.allocate(3 * inputSize * inputSize)
        floatBuffer.rewind()

        val intValues = IntArray(inputSize * inputSize)
        bitmap.getPixels(intValues, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)

        for (i in 0 until inputSize) {
            for (j in 0 until inputSize) {
                val pixelValue = intValues[i * inputSize + j]
                val r = ((pixelValue shr 16 and 0xFF) / 255.0f - mean[0]) / std[0]
                val g = ((pixelValue shr 8 and 0xFF) / 255.0f - mean[1]) / std[1]
                val b = ((pixelValue and 0xFF) / 255.0f - mean[2]) / std[2]

                floatBuffer.put(0 * inputSize * inputSize + i * inputSize + j, r)
                floatBuffer.put(1 * inputSize * inputSize + i * inputSize + j, g)
                floatBuffer.put(2 * inputSize * inputSize + i * inputSize + j, b)
            }
        }
        return floatBuffer
    }

    private fun upsampleDepthMap(depth: Array<FloatArray>, srcSize: Int, dstSize: Int): Array<FloatArray> {
        val upsampled = Array(dstSize) { FloatArray(dstSize) }
        val scale = srcSize.toFloat() / dstSize.toFloat()

        for (y in 0 until dstSize) {
            for (x in 0 until dstSize) {
                val srcY = (y * scale).toInt().coerceIn(0, srcSize - 1)
                val srcX = (x * scale).toInt().coerceIn(0, srcSize - 1)
                upsampled[y][x] = depth[srcY][srcX]
            }
        }
        return upsampled
    }
}
