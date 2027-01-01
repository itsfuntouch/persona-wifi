package com.example.service

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.max
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Downloads optional notification images (JPEG, PNG, WebP, max 10 MB) using the app's
 * existing OkHttp dependency and safely downscales them for NotificationCompat.BigPictureStyle.
 * Returns null on any error, timeout, disallowed MIME type, or oversized payload so callers
 * cleanly fall back to a text-only notification.
 */
object NotificationImageLoader {
    private const val TAG = "NotifImageLoader"

    const val MAX_IMAGE_BYTES = 10L * 1024L * 1024L
    const val MAX_DECODED_DIMENSION_PX = 1024

    val ALLOWED_MIME_TYPES = setOf(
        "image/jpeg",
        "image/png",
        "image/webp"
    )

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Pure-JVM validation helper for allowed attachment MIME types (JPEG, PNG, WebP).
     * Strips optional parameters like "; charset=utf-8".
     */
    fun isAllowedImageMimeType(rawMimeType: String?): Boolean {
        val base = rawMimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase(Locale.US)
            ?: return false
        return base in ALLOWED_MIME_TYPES
    }

    /**
     * Pure-JVM helper computing a power-of-two BitmapFactory inSampleSize so the decoded
     * image fits safely within maxDimensionPx without triggering OOM or binder limits.
     */
    fun calculateInSampleSize(width: Int, height: Int, maxDimensionPx: Int = MAX_DECODED_DIMENSION_PX): Int {
        if (width <= 0 || height <= 0 || maxDimensionPx <= 0) return 1
        var sampleSize = 1
        val largest = max(width, height)
        while (largest / (sampleSize * 2) >= maxDimensionPx) {
            sampleSize *= 2
        }
        return sampleSize
    }

    /**
     * Downloads and decodes an image from a validated http/https URL on a background thread.
     * Enforces MIME type allowlist and a hard 10 MB streaming cap.
     */
    fun loadBitmap(rawUrl: String?, expectedMimeType: String? = null): Bitmap? {
        val validUri = WebNotificationDispatcher.validateExternalHttpUrl(rawUrl) ?: return null
        if (!expectedMimeType.isNullOrBlank() && !isAllowedImageMimeType(expectedMimeType)) {
            Log.w(TAG, "Rejected disallowed notification image MIME type: $expectedMimeType")
            return null
        }

        val request = Request.Builder()
            .url(validUri.toString())
            .get()
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Image download failed with HTTP ${response.code} for host=${validUri.host}")
                    return null
                }

                val body = response.body ?: return null
                val contentType = response.header("Content-Type")
                    ?: body.contentType()?.toString()
                val baseType = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
                val isOctetStreamWithValidHint = baseType == "application/octet-stream" && isAllowedImageMimeType(expectedMimeType)
                if (baseType.isNotEmpty() && !isAllowedImageMimeType(baseType) && !isOctetStreamWithValidHint) {
                    Log.w(TAG, "Server returned disallowed Content-Type: $contentType")
                    return null
                }

                val contentLength = body.contentLength()
                if (contentLength > MAX_IMAGE_BYTES) {
                    Log.w(TAG, "Notification image exceeds 10 MB limit ($contentLength bytes)")
                    return null
                }

                val bytes = readBoundedBytes(body.byteStream(), MAX_IMAGE_BYTES) ?: run {
                    Log.w(TAG, "Notification image stream exceeded 10 MB cap while downloading")
                    return null
                }
                if (bytes.isEmpty()) return null

                decodeBoundedBitmap(bytes, MAX_DECODED_DIMENSION_PX)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to download notification image: ${e.message}")
            null
        }
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Long): ByteArray? {
        val buffer = ByteArray(16 * 1024)
        val output = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun decodeBoundedBitmap(bytes: ByteArray, maxDimensionPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
    }
}
