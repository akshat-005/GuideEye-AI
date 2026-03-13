package com.example.blindassistapp

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageProxy

object ImageProcessingUtil {

    /**
     * Converts an ImageProxy from CameraX into a resized and correctly rotated Bitmap.
     * 
     * @param imageProxy The frame output from CameraX image analysis.
     * @param targetWidth The desired width for the model (e.g., 320).
     * @param targetHeight The desired height for the model (e.g., 320).
     * @return A resized and rotated Bitmap ready for inference.
     */
    fun processImageProxy(imageProxy: ImageProxy, targetWidth: Int, targetHeight: Int): Bitmap {
        // CameraX 1.3+ conveniently provides toBitmap() for YUV_420_888 proxy images
        val originalBitmap = imageProxy.toBitmap()

        // Get the rotation needed to display the image upright
        val rotationDegrees = imageProxy.imageInfo.rotationDegrees

        // Apply rotation if needed
        val rotatedBitmap = if (rotationDegrees != 0) {
            val matrix = Matrix()
            matrix.postRotate(rotationDegrees.toFloat())
            Bitmap.createBitmap(
                originalBitmap,
                0,
                0,
                originalBitmap.width,
                originalBitmap.height,
                matrix,
                true
            )
        } else {
            originalBitmap
        }

        // Resize the bitmap to the target model dimensions (320x320)
        return Bitmap.createScaledBitmap(rotatedBitmap, targetWidth, targetHeight, true)
    }
}
