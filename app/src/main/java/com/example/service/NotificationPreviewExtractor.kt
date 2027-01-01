package com.example.service

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Extracted preview metadata (links + optional compact image preview) from a notification.
 */
data class NotificationPreview(
    val targetUrl: String = "",
    val previewLinks: List<String> = emptyList(),
    val previewImageDataUrl: String = "",
    val previewImageType: String = IMAGE_TYPE_NONE,
    val previewImageUri: String = ""
) {
    companion object {
        const val IMAGE_TYPE_NONE = "none"
        const val IMAGE_TYPE_PICTURE = "picture"
        const val IMAGE_TYPE_LARGE_ICON = "large_icon"
        const val IMAGE_TYPE_URI = "uri"
    }

    val previewLinksRaw: String
        get() = previewLinks.joinToString(separator = "\n")
}

/**
 * Safely extracts preview links (all unique public http/https URLs) and compact image
 * previews (BigPicture / MessagingStyle image URI / LargeIcon) suitable for Firestore sync.
 */
object NotificationPreviewExtractor {
    private const val TAG = "NotifPreviewExtractor"

    private const val MAX_PREVIEW_LINKS = 10
    private const val MAX_PICTURE_DIMENSION_PX = 320
    private const val MAX_ICON_DIMENSION_PX = 128
    private const val MAX_FALLBACK_DIMENSION_PX = 200
    private const val MAX_IMAGE_BYTES = 45 * 1024

    private val URL_REGEX = Regex("""https?://[^\s<>"'()\[\]{}]+""", RegexOption.IGNORE_CASE)

    fun extract(
        context: Context,
        notification: Notification,
        extras: Bundle,
        title: String,
        content: String,
        subText: String
    ): NotificationPreview {
        val links = extractAllHttpUrls(
            title,
            content,
            subText,
            extractExtraTextLines(extras),
            extractMessagingText(extras)
        )
        val primaryUrl = links.firstOrNull().orEmpty()
        val imageResult = extractImagePreview(context, notification, extras)

        return NotificationPreview(
            targetUrl = primaryUrl,
            previewLinks = links,
            previewImageDataUrl = imageResult.dataUrl,
            previewImageType = imageResult.type,
            previewImageUri = imageResult.uri
        )
    }

    /**
     * Pure-JVM helper to extract all unique, sanitized public http/https URLs from text fields.
     */
    fun extractAllHttpUrls(vararg candidates: String?): List<String> {
        val unique = LinkedHashSet<String>()
        for (candidate in candidates) {
            if (candidate.isNullOrBlank()) continue
            for (match in URL_REGEX.findAll(candidate)) {
                if (unique.size >= MAX_PREVIEW_LINKS) break
                val trimmed = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')')
                if (isValidHttpUrl(trimmed)) {
                    unique.add(trimmed)
                }
            }
            if (unique.size >= MAX_PREVIEW_LINKS) break
        }
        return unique.toList()
    }

    /**
     * Pure-JVM URL validator for http/https links with a non-empty host.
     */
    fun isValidHttpUrl(url: String): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        val withoutScheme = url.substringAfter("://")
        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = authority.substringAfterLast('@').substringBefore(':')
        return host.isNotBlank() && host.contains('.') && !host.contains(' ')
    }

    private fun extractExtraTextLines(extras: Bundle): String {
        return try {
            val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES) ?: return ""
            lines.mapNotNull { it?.toString()?.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        } catch (_: Exception) {
            ""
        }
    }

    private fun extractMessagingText(extras: Bundle): String {
        return try {
            @Suppress("DEPRECATION")
            val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return ""
            messages.filterIsInstance<Bundle>()
                .mapNotNull { bundle ->
                    val text = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
                    val uri = bundle.getParcelable<Uri>("uri")?.toString()?.trim().orEmpty()
                    when {
                        text.isNotEmpty() && uri.isNotEmpty() -> "$text $uri"
                        text.isNotEmpty() -> text
                        uri.isNotEmpty() -> uri
                        else -> null
                    }
                }
                .joinToString("\n")
        } catch (_: Exception) {
            ""
        }
    }

    private data class ImagePreviewResult(
        val dataUrl: String = "",
        val type: String = NotificationPreview.IMAGE_TYPE_NONE,
        val uri: String = ""
    )

    private fun extractImagePreview(
        context: Context,
        notification: Notification,
        extras: Bundle
    ): ImagePreviewResult {
        // 1. BigPictureStyle bitmap (richest image preview)
        try {
            val bigPicture = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelable(Notification.EXTRA_PICTURE) as? Bitmap
            }
            if (bigPicture != null && !bigPicture.isRecycled) {
                val encoded = encodeBitmapAsDataUrl(bigPicture, MAX_PICTURE_DIMENSION_PX)
                if (encoded.isNotEmpty()) {
                    return ImagePreviewResult(
                        dataUrl = encoded,
                        type = NotificationPreview.IMAGE_TYPE_PICTURE
                    )
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Skipping EXTRA_PICTURE extraction: ${e.message}")
        }

        // 2. Android 12+ EXTRA_PICTURE_ICON
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val pictureIcon = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    extras.getParcelable(Notification.EXTRA_PICTURE_ICON, Icon::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    extras.getParcelable(Notification.EXTRA_PICTURE_ICON) as? Icon
                }
                if (pictureIcon != null) {
                    val encoded = encodeIconAsDataUrl(context, pictureIcon, MAX_PICTURE_DIMENSION_PX)
                    if (encoded.isNotEmpty()) {
                        return ImagePreviewResult(
                            dataUrl = encoded,
                            type = NotificationPreview.IMAGE_TYPE_PICTURE
                        )
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Skipping EXTRA_PICTURE_ICON extraction: ${e.message}")
            }
        }

        // 3. MessagingStyle image attachment URI
        val messageImageUri = extractMessagingImageUri(extras)
        if (messageImageUri.isNotEmpty()) {
            return ImagePreviewResult(
                type = NotificationPreview.IMAGE_TYPE_URI,
                uri = messageImageUri
            )
        }

        // 4. Fallback: EXTRA_LARGE_ICON_BIG or EXTRA_LARGE_ICON (compact avatar/thumbnail)
        val iconBitmap = extractLargeIconBitmap(context, notification, extras)
        if (iconBitmap != null) {
            val encoded = encodeBitmapAsDataUrl(iconBitmap.bitmap, MAX_ICON_DIMENSION_PX)
            if (iconBitmap.shouldRecycle && !iconBitmap.bitmap.isRecycled) {
                iconBitmap.bitmap.recycle()
            }
            if (encoded.isNotEmpty()) {
                return ImagePreviewResult(
                    dataUrl = encoded,
                    type = NotificationPreview.IMAGE_TYPE_LARGE_ICON
                )
            }
        }

        return ImagePreviewResult()
    }

    private fun extractMessagingImageUri(extras: Bundle): String {
        return try {
            @Suppress("DEPRECATION")
            val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return ""
            messages.filterIsInstance<Bundle>()
                .asReversed()
                .firstNotNullOfOrNull { bundle ->
                    val mimeType = bundle.getCharSequence("type")?.toString()?.trim().orEmpty()
                    @Suppress("DEPRECATION")
                    val uri = bundle.getParcelable<Uri>("uri")?.toString()?.trim().orEmpty()
                    if (uri.isNotEmpty() && mimeType.startsWith("image/", ignoreCase = true)) {
                        uri
                    } else {
                        null
                    }
                }
                .orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    private data class OwnedBitmap(val bitmap: Bitmap, val shouldRecycle: Boolean)

    private fun extractLargeIconBitmap(
        context: Context,
        notification: Notification,
        extras: Bundle
    ): OwnedBitmap? {
        try {
            val largeBig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_LARGE_ICON_BIG, Bitmap::class.java)
            } else {
                @Suppress("DEPRECATION")
                extras.getParcelable(Notification.EXTRA_LARGE_ICON_BIG) as? Bitmap
            }
            if (largeBig != null && !largeBig.isRecycled) {
                return OwnedBitmap(largeBig, shouldRecycle = false)
            }
        } catch (_: Exception) {
        }

        try {
            val largeIcon = notification.getLargeIcon()
            if (largeIcon != null) {
                val drawable = largeIcon.loadDrawable(context)
                val rendered = drawableToBitmap(drawable, MAX_ICON_DIMENSION_PX)
                if (rendered != null) {
                    return OwnedBitmap(rendered.bitmap, shouldRecycle = rendered.shouldRecycle)
                }
            }
        } catch (_: Exception) {
        }

        try {
            @Suppress("DEPRECATION")
            val legacy = extras.getParcelable(Notification.EXTRA_LARGE_ICON) as? Bitmap
            if (legacy != null && !legacy.isRecycled) {
                return OwnedBitmap(legacy, shouldRecycle = false)
            }
        } catch (_: Exception) {
        }

        return null
    }

    private fun encodeIconAsDataUrl(context: Context, icon: Icon, maxDimensionPx: Int): String {
        val drawable = icon.loadDrawable(context) ?: return ""
        val owned = drawableToBitmap(drawable, maxDimensionPx) ?: return ""
        return try {
            encodeBitmapAsDataUrl(owned.bitmap, maxDimensionPx)
        } finally {
            if (owned.shouldRecycle && !owned.bitmap.isRecycled) {
                owned.bitmap.recycle()
            }
        }
    }

    private fun drawableToBitmap(drawable: Drawable?, maxDimensionPx: Int): OwnedBitmap? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            return OwnedBitmap(drawable.bitmap, shouldRecycle = false)
        }
        val rawW = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else maxDimensionPx
        val rawH = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else maxDimensionPx
        val scale = (maxDimensionPx.toFloat() / max(rawW, rawH).toFloat()).coerceAtMost(1f)
        val width = (rawW * scale).roundToInt().coerceAtLeast(1)
        val height = (rawH * scale).roundToInt().coerceAtLeast(1)

        return try {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, width, height)
            drawable.draw(canvas)
            OwnedBitmap(bmp, shouldRecycle = true)
        } catch (_: Exception) {
            null
        }
    }

    private fun encodeBitmapAsDataUrl(source: Bitmap, maxDimensionPx: Int): String {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return ""
        val bytes = compressToTargetSize(source, maxDimensionPx, 65)
            ?: compressToTargetSize(source, maxDimensionPx, 45)
            ?: compressToTargetSize(source, MAX_FALLBACK_DIMENSION_PX, 40)
            ?: return ""

        val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "data:image/jpeg;base64,$base64"
    }

    private fun compressToTargetSize(
        source: Bitmap,
        maxDimensionPx: Int,
        quality: Int
    ): ByteArray? {
        val largest = max(source.width, source.height)
        val needsScale = largest > maxDimensionPx
        val workingBitmap = if (needsScale) {
            val scale = maxDimensionPx.toFloat() / largest.toFloat()
            val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        } else {
            source
        }

        return try {
            val out = ByteArrayOutputStream()
            val ok = workingBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (!ok) return null
            val bytes = out.toByteArray()
            if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) null else bytes
        } catch (_: Exception) {
            null
        } finally {
            if (needsScale && workingBitmap !== source && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
        }
    }
}
