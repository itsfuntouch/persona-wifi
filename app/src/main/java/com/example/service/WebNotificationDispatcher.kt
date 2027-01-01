package com.example.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import java.util.Locale

/**
 * Listens for notifications queued from the web dashboard under
 * `users/{uid}/web_notifications` (status == "pending") and displays them on the device.
 *
 * When a notification carries an external http/https URL, its PendingIntent targets
 * `Intent.ACTION_VIEW` directly so tapping the notification opens the external link
 * immediately without opening this app first.
 */
class WebNotificationDispatcher private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "WebNotifDispatcher"
        const val CHANNEL_ID = "web_direct_alerts"
        private const val CHANNEL_NAME = "Web Alerts"
        private const val CHANNEL_DESCRIPTION = "Notifications sent from your web dashboard with direct links."

        private val HTTP_URL_REGEX = Regex(
            """https?://[^\s<>"')\]}]+""",
            RegexOption.IGNORE_CASE
        )

        @Volatile
        private var instance: WebNotificationDispatcher? = null

        fun getInstance(context: Context): WebNotificationDispatcher {
            return instance ?: synchronized(this) {
                instance ?: WebNotificationDispatcher(context.applicationContext).also {
                    instance = it
                }
            }
        }

        /**
         * Validates that a raw URL string is a well-formed public http or https URL.
         * Rejects unsafe schemes (javascript:, file:, content:, intent:, etc.).
         */
        fun validateExternalHttpUrl(rawUrl: String?): Uri? {
            val cleaned = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val uri = try {
                Uri.parse(cleaned)
            } catch (_: Exception) {
                return null
            }
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.trim().orEmpty()
            if (host.isEmpty()) return null
            return uri
        }

        /**
         * Extracts the first valid http/https URL from one or more notification text fields.
         */
        fun extractFirstHttpUrl(vararg texts: String?): String? {
            for (raw in texts) {
                if (raw.isNullOrBlank()) continue
                val match = HTTP_URL_REGEX.find(raw)?.value ?: continue
                val trimmed = match.trimEnd('.', ',', ';', ':', '!', '?')
                if (validateExternalHttpUrl(trimmed) != null) {
                    return trimmed
                }
            }
            return null
        }

        /**
         * Builds an Intent that launches an external http/https URL directly in the user's
         * browser or matching app without passing through MainActivity.
         */
        fun buildDirectExternalUrlIntent(uri: Uri): Intent {
            return Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    private var listenerRegistration: ListenerRegistration? = null
    private var activeUserId: String? = null

    init {
        ensureNotificationChannel()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = CHANNEL_DESCRIPTION
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun startListening(userId: String) {
        if (userId.isBlank()) return
        if (activeUserId == userId && listenerRegistration != null) return
        stopListening()

        val dbId = try {
            appContext.getString(R.string.firestore_database_id)
        } catch (_: Exception) {
            return
        }
        if (dbId.isBlank() || dbId == "(default)") return

        val firestore = try {
            FirebaseFirestore.getInstance(dbId)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get Firestore instance for web notifications", e)
            return
        }

        activeUserId = userId
        listenerRegistration = firestore.collection("users")
            .document(userId)
            .collection("web_notifications")
            .whereEqualTo("status", "pending")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "Web notification listener error: ${error.message}")
                    return@addSnapshotListener
                }
                val docs = snapshot?.documents ?: return@addSnapshotListener
                for (doc in docs) {
                    val title = doc.getString("title")?.trim().orEmpty().ifEmpty {
                        appContext.getString(R.string.app_name)
                    }
                    val body = (doc.getString("body") ?: doc.getString("content"))?.trim().orEmpty()
                    val rawUrl = (doc.getString("url") ?: doc.getString("targetUrl"))
                        ?: extractFirstHttpUrl(body, title)

                    val displayed = showDirectUrlNotification(
                        notificationKey = doc.id,
                        title = title,
                        body = body,
                        rawUrl = rawUrl
                    )

                    val update = hashMapOf<String, Any>(
                        "status" to if (displayed) "delivered" else "skipped_no_permission",
                        "deliveredAt" to FieldValue.serverTimestamp()
                    )
                    doc.reference.set(update, SetOptions.merge())
                        .addOnFailureListener { e ->
                            Log.w(TAG, "Failed to mark web notification ${doc.id} delivered: ${e.message}")
                        }
                }
            }
        Log.i(TAG, "Started listening for web notifications for uid=$userId")
    }

    fun stopListening() {
        listenerRegistration?.remove()
        listenerRegistration = null
        activeUserId = null
    }

    /**
     * Posts a notification whose tap target opens the external URL directly via
     * PendingIntent.getActivity(..., Intent(Intent.ACTION_VIEW, uri)) — never launching our app.
     */
    fun showDirectUrlNotification(
        notificationKey: String,
        title: String,
        body: String,
        rawUrl: String?
    ): Boolean {
        if (!canPostNotifications()) {
            Log.w(TAG, "POST_NOTIFICATIONS permission not granted; cannot display web notification.")
            return false
        }
        ensureNotificationChannel()

        val externalUri = validateExternalHttpUrl(rawUrl)
            ?: extractFirstHttpUrl(body, title)?.let { validateExternalHttpUrl(it) }

        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body.ifBlank { externalUri?.toString().orEmpty() })
            .setStyle(NotificationCompat.BigTextStyle().bigText(body.ifBlank { externalUri?.toString().orEmpty() }))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)

        if (externalUri != null) {
            val directIntent = buildDirectExternalUrlIntent(externalUri)
            val pendingIntent = PendingIntent.getActivity(
                appContext,
                notificationKey.hashCode(),
                directIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setContentIntent(pendingIntent)
        }

        return try {
            NotificationManagerCompat.from(appContext).notify(
                notificationKey.hashCode(),
                builder.build()
            )
            Log.i(TAG, "Displayed direct-URL notification id=${notificationKey.hashCode()} hasUrl=${externalUri != null}")
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Notification permission denied while posting: ${e.message}")
            false
        }
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                android.Manifest.permission.POST_NOTIFICATIONS
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(appContext).areNotificationsEnabled()
    }
}
