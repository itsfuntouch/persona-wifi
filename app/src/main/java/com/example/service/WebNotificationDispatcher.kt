package com.example.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.R
import com.example.sync.ScheduledNotificationWorker
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

enum class WebNotificationAction {
    DELIVER_NOW,
    SCHEDULE,
    CANCEL,
    IGNORE
}

/**
 * Listens for immediate and scheduled notifications queued from the web dashboard under
 * `users/{uid}/web_notifications` and delivers them on the device.
 *
 * - Supports optional JPEG/PNG/WebP images (max 10 MB) rendered via BigPictureStyle with
 *   graceful fallback to BigTextStyle if image download fails.
 * - Schedules future notifications via WorkManager (`NetworkType.CONNECTED`) so overdue
 *   notifications deliver automatically upon reconnect unless canceled.
 * - Preserves direct `Intent.ACTION_VIEW` tap behavior for external http/https URLs
 *   without opening this app first.
 * - Prevents duplicate delivery via in-flight guards and atomic Firestore transactions.
 */
class WebNotificationDispatcher private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "WebNotifDispatcher"
        const val CHANNEL_ID = "web_direct_alerts"
        const val EXTRA_WEB_NOTIFICATION_ID = "web_notification_id"
        const val NOTIFICATION_TAG_PREFIX = "web_notif_"
        private const val CHANNEL_NAME = "Web Alerts"
        private const val CHANNEL_DESCRIPTION = "Notifications sent from your web dashboard with direct links and images."

        const val STATUS_PENDING = "pending"
        const val STATUS_SCHEDULED = "scheduled"
        const val STATUS_DELIVERED = "delivered"
        const val STATUS_SKIPPED_NO_PERMISSION = "skipped_no_permission"
        const val STATUS_CANCELED = "canceled"
        const val STATUS_FAILED = "failed"

        private val ACTIVE_STATUSES = listOf(STATUS_PENDING, STATUS_SCHEDULED)
        private val TERMINAL_STATUSES = setOf(
            STATUS_DELIVERED,
            STATUS_SKIPPED_NO_PERMISSION,
            STATUS_CANCELED,
            STATUS_FAILED
        )

        private val TERMINAL_INTERACTION_STATUSES = setOf(
            NotificationAnalytics.STATUS_CLICKED,
            NotificationAnalytics.STATUS_DISMISSED,
            NotificationAnalytics.STATUS_CLEARED_ALL,
            NotificationAnalytics.STATUS_APP_CANCELED,
            NotificationAnalytics.STATUS_TIMEOUT,
            NotificationAnalytics.STATUS_SNOOZED,
            NotificationAnalytics.STATUS_REMOVED
        )

        fun buildNotificationTag(docId: String): String = "$NOTIFICATION_TAG_PREFIX$docId"

        fun isTerminalInteractionStatus(status: String?): Boolean {
            val normalized = status?.trim()?.lowercase(Locale.US).orEmpty()
            return normalized in TERMINAL_INTERACTION_STATUSES
        }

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

        /**
         * Pure-JVM decision logic determining whether a web notification should be delivered
         * immediately, scheduled for future WorkManager execution, canceled, or ignored.
         */
        fun classifyNotification(
            status: String?,
            scheduledForMillis: Long?,
            nowMillis: Long = System.currentTimeMillis()
        ): WebNotificationAction {
            val normalized = status?.trim()?.lowercase(Locale.US).orEmpty()
            if (normalized in TERMINAL_STATUSES) {
                return WebNotificationAction.CANCEL
            }
            return when (normalized) {
                STATUS_PENDING -> {
                    if (scheduledForMillis != null && scheduledForMillis > nowMillis) {
                        WebNotificationAction.SCHEDULE
                    } else {
                        WebNotificationAction.DELIVER_NOW
                    }
                }
                STATUS_SCHEDULED -> {
                    if (scheduledForMillis == null || scheduledForMillis <= nowMillis) {
                        WebNotificationAction.DELIVER_NOW
                    } else {
                        WebNotificationAction.SCHEDULE
                    }
                }
                else -> WebNotificationAction.IGNORE
            }
        }

        /**
         * Pure-JVM helper computing non-negative initial delay for WorkManager.
         */
        fun computeInitialDelayMillis(scheduledForMillis: Long, nowMillis: Long): Long {
            return (scheduledForMillis - nowMillis).coerceAtLeast(0L)
        }

        /**
         * Reads the target delivery timestamp (UTC epoch ms) from either numeric
         * `scheduledForTimestamp` or Firestore Timestamp `scheduledFor`.
         */
        fun extractScheduledMillis(doc: DocumentSnapshot): Long? {
            val numeric = doc.getLong("scheduledForTimestamp")
            if (numeric != null && numeric > 0L) return numeric
            val timestamp = doc.getTimestamp("scheduledFor")
            return timestamp?.toDate()?.time?.takeIf { it > 0L }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightDeliveries = ConcurrentHashMap.newKeySet<String>()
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

    private fun resolveFirestore(): FirebaseFirestore? {
        val dbId = try {
            appContext.getString(R.string.firestore_database_id)
        } catch (_: Exception) {
            return null
        }
        if (dbId.isBlank() || dbId == "(default)") return null
        return try {
            FirebaseFirestore.getInstance(dbId)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get Firestore instance for web notifications", e)
            null
        }
    }

    fun startListening(userId: String) {
        if (userId.isBlank()) return
        if (activeUserId == userId && listenerRegistration != null) return
        stopListening()

        val firestore = resolveFirestore() ?: return
        activeUserId = userId

        listenerRegistration = firestore.collection("users")
            .document(userId)
            .collection("web_notifications")
            .whereIn("status", ACTIVE_STATUSES)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "Web notification listener error: ${error.message}")
                    return@addSnapshotListener
                }
                val changes = snapshot?.documentChanges ?: return@addSnapshotListener
                for (change in changes) {
                    val doc = change.document
                    when (change.type) {
                        DocumentChange.Type.REMOVED -> {
                            // Fired when a notification is deleted OR transitions to canceled/delivered
                            cancelScheduledWork(userId, doc.id)
                        }
                        DocumentChange.Type.ADDED,
                        DocumentChange.Type.MODIFIED -> {
                            handleActiveDocument(userId, doc)
                        }
                    }
                }
            }

        Log.i(TAG, "Started listening for immediate & scheduled web notifications for uid=$userId")
        scope.launch {
            reconcilePendingAndScheduled(userId)
        }
    }

    fun stopListening() {
        listenerRegistration?.remove()
        listenerRegistration = null
        activeUserId = null
        inFlightDeliveries.clear()
        cancelAllScheduledWork()
    }

    /**
     * One-shot reconciliation catching any pending or overdue scheduled notifications
     * created or due while the app was offline or killed.
     */
    suspend fun reconcilePendingAndScheduled(userId: String) {
        if (userId.isBlank()) return
        val firestore = resolveFirestore() ?: return
        try {
            val snapshot = firestore.collection("users")
                .document(userId)
                .collection("web_notifications")
                .whereIn("status", ACTIVE_STATUSES)
                .get()
                .await()

            for (doc in snapshot.documents) {
                handleActiveDocument(userId, doc)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to reconcile pending/scheduled web notifications: ${e.message}")
        }
    }

    private fun handleActiveDocument(userId: String, doc: DocumentSnapshot) {
        val status = doc.getString("status")
        val scheduledAt = extractScheduledMillis(doc)
        when (classifyNotification(status, scheduledAt, System.currentTimeMillis())) {
            WebNotificationAction.DELIVER_NOW -> {
                cancelScheduledWork(userId, doc.id)
                scope.launch {
                    deliverDocumentSafely(userId, doc)
                }
            }
            WebNotificationAction.SCHEDULE -> {
                if (scheduledAt != null) {
                    scheduleWork(userId, doc.id, scheduledAt)
                }
            }
            WebNotificationAction.CANCEL -> {
                cancelScheduledWork(userId, doc.id)
            }
            WebNotificationAction.IGNORE -> Unit
        }
    }

    /**
     * Enqueues or replaces a unique WorkManager one-time job for a future notification.
     * Uses `NetworkType.CONNECTED` so offline overdue notifications automatically deliver
     * once the device reconnects (after re-verifying cancellation status).
     */
    fun scheduleWork(userId: String, docId: String, scheduledForMillis: Long) {
        if (userId.isBlank() || docId.isBlank()) return
        val delayMillis = computeInitialDelayMillis(scheduledForMillis, System.currentTimeMillis())
        val inputData = Data.Builder()
            .putString(ScheduledNotificationWorker.KEY_USER_ID, userId)
            .putString(ScheduledNotificationWorker.KEY_DOC_ID, docId)
            .build()

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<ScheduledNotificationWorker>()
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .setConstraints(constraints)
            .setInputData(inputData)
            .addTag(ScheduledNotificationWorker.WORK_TAG)
            .build()

        try {
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                ScheduledNotificationWorker.uniqueWorkName(userId, docId),
                ExistingWorkPolicy.REPLACE,
                request
            )
            Log.i(TAG, "Scheduled web notification $docId with delay=${delayMillis}ms")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to schedule WorkManager job for $docId: ${e.message}")
        }
    }

    fun cancelScheduledWork(userId: String, docId: String) {
        if (userId.isBlank() || docId.isBlank()) return
        try {
            WorkManager.getInstance(appContext)
                .cancelUniqueWork(ScheduledNotificationWorker.uniqueWorkName(userId, docId))
        } catch (_: Exception) {
        }
    }

    private fun cancelAllScheduledWork() {
        try {
            WorkManager.getInstance(appContext)
                .cancelAllWorkByTag(ScheduledNotificationWorker.WORK_TAG)
        } catch (_: Exception) {
        }
    }

    private data class ClaimedNotification(
        val title: String,
        val body: String,
        val rawUrl: String?,
        val imageUrl: String?,
        val imageMimeType: String?,
        val canPost: Boolean
    )

    /**
     * Delivers a single Firestore notification document atomically so concurrent triggers
     * (listener + WorkManager + reconciliation) never produce duplicates and edits/cancellations
     * made right before delivery are strictly respected.
     */
    suspend fun deliverDocumentSafely(userId: String, initialDoc: DocumentSnapshot): Boolean {
        val docId = initialDoc.id
        val inFlightKey = "$userId:$docId"
        if (!inFlightDeliveries.add(inFlightKey)) {
            return false
        }

        val firestore = resolveFirestore() ?: run {
            inFlightDeliveries.remove(inFlightKey)
            return false
        }
        val docRef = firestore.collection("users")
            .document(userId)
            .collection("web_notifications")
            .document(docId)

        return try {
            val initialImageUrl = initialDoc.getString("imageUrl")?.trim()?.takeIf { it.isNotEmpty() }
            val initialMime = initialDoc.getString("imageMimeType")?.trim()?.takeIf { it.isNotEmpty() }
            val canPostNow = canPostNotifications()

            // Preload optional image off the main thread before claiming the transaction
            var preloadedBitmap: Bitmap? = if (canPostNow && initialImageUrl != null) {
                NotificationImageLoader.loadBitmap(initialImageUrl, initialMime)
            } else {
                null
            }

            var rescheduleAt: Long? = null
            val claimed = firestore.runTransaction { transaction ->
                val latest = transaction.get(docRef)
                if (!latest.exists()) return@runTransaction null

                val status = latest.getString("status")
                val scheduledAt = extractScheduledMillis(latest)
                val action = classifyNotification(status, scheduledAt, System.currentTimeMillis())

                when (action) {
                    WebNotificationAction.SCHEDULE -> {
                        rescheduleAt = scheduledAt
                        return@runTransaction null
                    }
                    WebNotificationAction.CANCEL,
                    WebNotificationAction.IGNORE -> {
                        return@runTransaction null
                    }
                    WebNotificationAction.DELIVER_NOW -> Unit
                }

                val title = latest.getString("title")?.trim().orEmpty().ifEmpty {
                    appContext.getString(R.string.app_name)
                }
                val body = (latest.getString("body") ?: latest.getString("content"))?.trim().orEmpty()
                val rawUrl = (latest.getString("url") ?: latest.getString("targetUrl"))
                    ?: extractFirstHttpUrl(body, title)
                val imageUrl = latest.getString("imageUrl")?.trim()?.takeIf { it.isNotEmpty() }
                val imageMime = latest.getString("imageMimeType")?.trim()?.takeIf { it.isNotEmpty() }
                val finalCanPost = canPostNotifications()

                val updates = hashMapOf<String, Any>(
                    "status" to if (finalCanPost) STATUS_DELIVERED else STATUS_SKIPPED_NO_PERMISSION,
                    "deliveredAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (finalCanPost && !isTerminalInteractionStatus(latest.getString("interactionStatus"))) {
                    updates["interactionStatus"] = NotificationAnalytics.STATUS_ACTIVE
                    updates["lastUpdatedTimestamp"] = System.currentTimeMillis()
                }
                transaction.set(docRef, updates, SetOptions.merge())

                ClaimedNotification(
                    title = title,
                    body = body,
                    rawUrl = rawUrl,
                    imageUrl = imageUrl,
                    imageMimeType = imageMime,
                    canPost = finalCanPost
                )
            }.await()

            val targetReschedule = rescheduleAt
            if (targetReschedule != null) {
                scheduleWork(userId, docId, targetReschedule)
                return false
            }

            if (claimed == null) {
                return false
            }

            if (!claimed.canPost) {
                Log.w(TAG, "Skipped notification $docId: POST_NOTIFICATIONS not granted")
                return false
            }

            // If the user swapped the image URL right as the transaction claimed it, fetch the new one
            if (claimed.imageUrl != initialImageUrl) {
                preloadedBitmap = claimed.imageUrl?.let {
                    NotificationImageLoader.loadBitmap(it, claimed.imageMimeType)
                }
            }

            showDirectUrlNotification(
                notificationKey = docId,
                title = claimed.title,
                body = claimed.body,
                rawUrl = claimed.rawUrl,
                imageBitmap = preloadedBitmap
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed atomic delivery for web notification $docId: ${e.message}")
            false
        } finally {
            inFlightDeliveries.remove(inFlightKey)
        }
    }

    /**
     * Posts a notification whose tap target opens the external URL directly via
     * PendingIntent.getActivity(..., Intent(Intent.ACTION_VIEW, uri)) — never launching our app.
     * Displays [imageBitmap] using BigPictureStyle when available and falls back to BigTextStyle.
     */
    fun showDirectUrlNotification(
        notificationKey: String,
        title: String,
        body: String,
        rawUrl: String?,
        imageBitmap: Bitmap? = null
    ): Boolean {
        if (!canPostNotifications()) {
            Log.w(TAG, "POST_NOTIFICATIONS permission not granted; cannot display web notification.")
            return false
        }
        ensureNotificationChannel()

        val externalUri = validateExternalHttpUrl(rawUrl)
            ?: extractFirstHttpUrl(body, title)?.let { validateExternalHttpUrl(it) }
        val displayBody = body.ifBlank { externalUri?.toString().orEmpty() }

        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(displayBody)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addExtras(
                Bundle().apply {
                    putString(EXTRA_WEB_NOTIFICATION_ID, notificationKey)
                }
            )

        if (imageBitmap != null && !imageBitmap.isRecycled) {
            builder.setLargeIcon(imageBitmap)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(imageBitmap)
                    .bigLargeIcon(null as Bitmap?)
                    .setBigContentTitle(title)
                    .setSummaryText(displayBody)
            )
        } else {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(displayBody))
        }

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

        val notificationTag = buildNotificationTag(notificationKey)
        return try {
            NotificationManagerCompat.from(appContext).notify(
                notificationTag,
                notificationKey.hashCode(),
                builder.build()
            )
            Log.i(
                TAG,
                "Displayed web notification id=${notificationKey.hashCode()} " +
                    "hasUrl=${externalUri != null} hasImage=${imageBitmap != null && !imageBitmap.isRecycled}"
            )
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
