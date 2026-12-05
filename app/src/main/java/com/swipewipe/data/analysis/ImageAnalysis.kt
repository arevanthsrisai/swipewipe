package com.swipewipe.data.analysis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sqrt

internal data class BitmapAnalysis(
    val perceptualHash: Long,
    val averageHash: Long,
    val blurScore: Double,
    val qualityScore: Double,
)

internal object ImageAnalysis {
    fun analyze(context: Context, uri: Uri, sourcePixels: Long): BitmapAnalysis {
        val bitmap = decodeSampled(context, uri)
        try {
            val small = Bitmap.createScaledBitmap(bitmap, 32, 32, true)
            val large = Bitmap.createScaledBitmap(bitmap, 64, 64, true)
            val average = Bitmap.createScaledBitmap(bitmap, 8, 8, true)
            val pHash = perceptualHash(small)
            val aHash = averageHash(average)
            val blur = laplacianVariance(large)
            val sharpness = blur / (blur + 80.0)
            val resolution = min(1.0, sourcePixels.toDouble() / 12_000_000.0)
            if (small != bitmap) small.recycle()
            if (large != bitmap) large.recycle()
            if (average != bitmap) average.recycle()
            return BitmapAnalysis(pHash, aHash, blur, 0.6 * sharpness + 0.4 * resolution)
        } finally {
            bitmap.recycle()
        }
    }

    fun hammingDistance(left: Long, right: Long): Int = (left xor right).countOneBits()

    private fun decodeSampled(context: Context, uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("Photo could not be decoded")
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 64 && bounds.outHeight / (sample * 2) >= 64) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: throw IllegalArgumentException("Photo is not accessible")
    }

    private fun gray(bitmap: Bitmap): DoubleArray {
        val values = DoubleArray(bitmap.width * bitmap.height)
        var index = 0
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val color = bitmap.getPixel(x, y)
                values[index++] = ((color ushr 16 and 0xff) * 0.299 + (color ushr 8 and 0xff) * 0.587 + (color and 0xff) * 0.114)
            }
        }
        return values
    }

    private fun perceptualHash(bitmap: Bitmap): Long {
        require(bitmap.width == 32 && bitmap.height == 32)
        val gray = gray(bitmap)
        val coefficients = DoubleArray(64)
        for (v in 0 until 8) {
            for (u in 0 until 8) {
                var sum = 0.0
                for (y in 0 until 32) {
                    for (x in 0 until 32) {
                        sum += gray[y * 32 + x] * cos((2 * x + 1) * u * Math.PI / 64.0) * cos((2 * y + 1) * v * Math.PI / 64.0)
                    }
                }
                coefficients[v * 8 + u] = sum
            }
        }
        val sorted = coefficients.drop(1).sorted()
        val median = sorted[sorted.size / 2]
        var hash = 0L
        for (index in 1 until 64) {
            if (coefficients[index] > median) hash = hash or (1L shl index)
        }
        return hash
    }

    private fun averageHash(bitmap: Bitmap): Long {
        val gray = gray(bitmap)
        val average = gray.average()
        var hash = 0L
        gray.forEachIndexed { index, value -> if (value > average) hash = hash or (1L shl index) }
        return hash
    }

    private fun laplacianVariance(bitmap: Bitmap): Double {
        val gray = gray(bitmap)
        val values = DoubleArray((bitmap.width - 2) * (bitmap.height - 2))
        var index = 0
        var sum = 0.0
        var squared = 0.0
        for (y in 1 until bitmap.height - 1) {
            for (x in 1 until bitmap.width - 1) {
                val laplacian = 4 * gray[y * bitmap.width + x] - gray[y * bitmap.width + x - 1] -
                    gray[y * bitmap.width + x + 1] - gray[(y - 1) * bitmap.width + x] - gray[(y + 1) * bitmap.width + x]
                values[index++] = laplacian
                sum += laplacian
                squared += laplacian * laplacian
            }
        }
        val mean = sum / values.size
        return (squared / values.size - mean * mean).coerceAtLeast(0.0)
    }
}
