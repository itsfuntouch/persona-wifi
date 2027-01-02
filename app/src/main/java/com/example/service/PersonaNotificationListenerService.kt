package com.example.service

import android.app.Notification
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.example.R
import com.example.data.local.AppNotificationEntity
import com.example.data.repository.PersonaRepository
import com.example.util.FirebaseBootstrap
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Captures posted and removed notifications from all installed apps, preserving full
 * headings/titles, expanded body text, preview links and images, live receive time,
 * and clicked/dismissed lifecycle timestamps. Deduplicates locally in Room and syncs
 * grouped by app to Cloud Firestore.
 */
class PersonaNotificationListenerService : NotificationListenerService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)
    private lateinit var repository: PersonaRepository

    companion object {
        private const val TAG = "NotificationListener"

        private val _isListenerConnected = MutableStateFlow(false)
        val isListenerConnected: StateFlow<Boolean> = _isListenerConnected.asStateFlow()

        private val _lastCapturedApp = MutableStateFlow<String?>(null)
        val lastCapturedApp: StateFlow<String?> = _lastCapturedApp.asStateFlow()

        private val _lastCapturedTimestamp = MutableStateFlow(0L)
        val lastCapturedTimestamp: StateFlow<Long> = _lastCapturedTimestamp.asStateFlow()

        // High-churn noisy system packages whose ongoing status notifications carry no user content
        private val NOISY_ONGOING_PACKAGES = setOf(
            "com.android.systemui"
        )

        fun isOwnDirectAlert(
            packageName: String?,
            ownPackageName: String,
            channelId: String?
        ): Boolean {
            return packageName == ownPackageName &&
                channelId == WebNotificationDispatcher.CHANNEL_ID
        }

        fun extractWebNotificationDocId(extras: Bundle?, tag: String?): String? {
            val fromExtra = extras
                ?.getString(WebNotificationDispatcher.EXTRA_WEB_NOTIFICATION_ID)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (fromExtra != null) return fromExtra

            val prefix = WebNotificationDispatcher.NOTIFICATION_TAG_PREFIX
            if (tag != null && tag.startsWith(prefix)) {
                return tag.removePrefix(prefix).trim().takeIf { it.isNotEmpty() }
            }
            return null
        }

        fun buildWebNotificationInteractionPatch(
            mappedStatus: String,
            nowMs: Long
        ): HashMap<String, Any> {
            val nowTs = Timestamp(Date(nowMs))
            val patch = hashMapOf<String, Any>(
                "interactionStatus" to mappedStatus,
                "lastUpdatedTimestamp" to nowMs,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (mappedStatus == NotificationAnalytics.STATUS_CLICKED) {
                patch["clickedTimestamp"] = nowMs
                patch["clickedDate"] = nowTs
            } else {
                patch["dismissedTimestamp"] = nowMs
                patch["dismissedDate"] = nowTs
            }
            return patch
        }
    }

    override fun onCreate() {
        super.onCreate()
        repository = PersonaRepository.getInstance(applicationContext)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isListenerConnected.value = true
        Log.i(TAG, "NotificationListenerService connected")

        // Backfill currently visible notifications from the shade immediately upon connecting
        serviceScope.launch {
            try {
                val active = activeNotifications ?: return@launch
                var captured = 0
                for (sbn in active) {
                    if (captureStatusBarNotification(sbn)) {
                        captured++
                    }
                }
                if (captured > 0) {
                    Log.i(TAG, "Captured $captured active notifications on connect")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to scan active notifications on connect: ${e.message}")
            }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _isListenerConnected.value = false
        Log.i(TAG, "NotificationListenerService disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val channelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            sbn.notification?.channelId
        } else {
            null
        }
        if (isOwnDirectAlert(sbn.packageName, applicationContext.packageName, channelId)) {
            val docId = extractWebNotificationDocId(sbn.notification?.extras, sbn.tag)
            if (docId != null) {
                Log.d(TAG, "Observed own web_direct_alerts post for docId=$docId (skipping Room/app_notifications)")
            }
            return
        }
        serviceScope.launch {
            try {
                captureStatusBarNotification(sbn)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to process notification from ${sbn.packageName}", e)
            }
        }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return

        val channelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            sbn.notification?.channelId
        } else {
            null
        }
        val isOwnDirectAlert = isOwnDirectAlert(pkg, applicationContext.packageName, channelId)

        val mappedReason = when (reason) {
            REASON_CLICK -> NotificationAnalytics.REASON_CLICK
            REASON_CANCEL -> NotificationAnalytics.REASON_CANCEL
            REASON_CANCEL_ALL -> NotificationAnalytics.REASON_CANCEL_ALL
            REASON_APP_CANCEL -> NotificationAnalytics.REASON_APP_CANCEL
            REASON_APP_CANCEL_ALL -> NotificationAnalytics.REASON_APP_CANCEL_ALL
            REASON_GROUP_SUMMARY_CANCELED -> NotificationAnalytics.REASON_GROUP_SUMMARY_CANCELED
            REASON_GROUP_OPTIMIZATION -> NotificationAnalytics.REASON_GROUP_OPTIMIZATION
            REASON_UNAUTOBUNDLED -> NotificationAnalytics.REASON_UNAUTOBUNDLED
            REASON_SNOOZED -> NotificationAnalytics.REASON_SNOOZED
            REASON_TIMEOUT -> NotificationAnalytics.REASON_TIMEOUT
            else -> reason
        }

        if (isOwnDirectAlert) {
            val docId = extractWebNotificationDocId(sbn.notification?.extras, sbn.tag) ?: return
            val outcome = NotificationAnalytics.mapRemovalReason(mappedReason) ?: return
            val nowMs = System.currentTimeMillis()
            serviceScope.launch {
                recordOwnWebNotificationInteraction(docId, outcome.status, nowMs)
            }
            return
        }

        if (pkg == applicationContext.packageName) return

        val outcome = NotificationAnalytics.mapRemovalReason(mappedReason) ?: return
        val notificationKey = sbn.key ?: "${pkg}_${sbn.id}"
        val removedAt = System.currentTimeMillis()

        serviceScope.launch {
            try {
                val updated = repository.recordNotificationInteraction(
                    notificationKey = notificationKey,
                    status = outcome.status,
                    isClicked = outcome.isClicked,
                    isDismissed = outcome.isDismissed,
                    eventTimestamp = removedAt
                )
                if (updated > 0) {
                    Log.d(
                        TAG,
                        "Marked $updated notification(s) from $pkg as ${outcome.status} at $removedAt"
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to record removal ($mappedReason) for $pkg", e)
            }
        }
    }

    private suspend fun recordOwnWebNotificationInteraction(
        docId: String,
        mappedStatus: String,
        nowMs: Long
    ) {
        try {
            FirebaseBootstrap.ensureInitialized(applicationContext)
            val user = Firebase.auth.currentUser ?: return
            val dbId = try {
                applicationContext.getString(R.string.firestore_database_id)
            } catch (_: Exception) {
                ""
            }
            if (dbId.isBlank() || dbId == "(default)") return

            val firestore = FirebaseFirestore.getInstance(dbId)
            val patch = buildWebNotificationInteractionPatch(mappedStatus, nowMs)

            firestore.collection("users")
                .document(user.uid)
                .collection("web_notifications")
                .document(docId)
                .set(patch, SetOptions.merge())
                .await()

            Log.d(TAG, "Updated web_notifications/$docId interactionStatus=$mappedStatus")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update web_notifications/$docId interactionStatus=$mappedStatus: ${e.message}")
        }
    }

    private suspend fun captureStatusBarNotification(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName ?: return false
        if (pkg == applicationContext.packageName) return false

        val notification = sbn.notification ?: return false
        val extras = notification.extras ?: Bundle.EMPTY

        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isOngoing = sbn.isOngoing || (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0

        if (isOngoing && pkg in NOISY_ONGOING_PACKAGES) return false

        val title = extractTitle(extras)
        val content = extractBestContent(extras, notification)
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        // Skip empty notifications that hold neither heading nor content
        if (title.isBlank() && content.isBlank()) return false

        // Skip blank/placeholder group summary wrappers when they add no readable message
        if (isGroupSummary && content.isBlank() && subText.isBlank()) return false

        val appName = NotificationAccessHelper.resolveAppName(applicationContext, pkg)
        val channelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notification.channelId.orEmpty()
        } else {
            ""
        }
        val category = notification.category.orEmpty()
        val postedTime = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()
        val capturedAt = System.currentTimeMillis()
        val notificationKey = sbn.key ?: "${pkg}_${sbn.id}"

        val dedupeKey = NotificationAnalytics.buildDedupeKey(
            packageName = pkg,
            notificationKey = notificationKey,
            title = title.ifBlank { appName },
            content = content
        )

        val preview = NotificationPreviewExtractor.extract(
            context = applicationContext,
            notification = notification,
            extras = extras,
            title = title,
            content = content,
            subText = subText
        )

        val entity = AppNotificationEntity(
            notificationKey = notificationKey,
            packageName = pkg,
            appName = appName,
            title = title.ifBlank { appName },
            content = content,
            subText = subText,
            channelId = channelId,
            category = category,
            postedTimestamp = postedTime,
            capturedTimestamp = capturedAt,
            lastUpdatedTimestamp = capturedAt,
            interactionStatus = NotificationAnalytics.STATUS_ACTIVE,
            clickedTimestamp = null,
            dismissedTimestamp = null,
            targetUrl = preview.targetUrl,
            previewLinksRaw = preview.previewLinksRaw,
            previewImageDataUrl = preview.previewImageDataUrl,
            previewImageType = preview.previewImageType,
            previewImageUri = preview.previewImageUri,
            isGroupSummary = isGroupSummary,
            isOngoing = isOngoing,
            dedupeKey = dedupeKey,
            isSynced = false
        )

        val insertedId = repository.recordAppNotification(entity)
        if (insertedId > 0L) {
            _lastCapturedApp.value = appName
            _lastCapturedTimestamp.value = postedTime
            Log.d(
                TAG,
                "Captured notification #$insertedId from $appName ($pkg): ${entity.title} " +
                    "[links=${preview.previewLinks.size}, img=${preview.previewImageType}]"
            )
            return true
        }
        return false
    }

    private fun extractTitle(extras: Bundle): String {
        val candidates = listOf(
            extras.getCharSequence(Notification.EXTRA_TITLE_BIG),
            extras.getCharSequence(Notification.EXTRA_TITLE),
            extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
        )
        return candidates
            .mapNotNull { it?.toString()?.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
    }

    private fun extractBestContent(extras: Bundle, notification: Notification): String {
        // 1. Expanded big text preserves full multi-line message bodies
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        if (bigText.isNotEmpty()) return bigText

        // 2. Inbox-style multi-line notifications (e.g., emails, chat summaries)
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (textLines != null && textLines.isNotEmpty()) {
            val joined = textLines
                .mapNotNull { it?.toString()?.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(separator = "\n")
            if (joined.isNotEmpty()) return joined
        }

        // 3. MessagingStyle bundles preserve sender + message text history
        val messagingContent = extractMessagingLines(extras)
        if (messagingContent.isNotEmpty()) return messagingContent

        // 4. Standard single-line text content
        val standardText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (standardText.isNotEmpty()) return standardText

        // 5. Summary or info text
        val summaryText = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()?.trim().orEmpty()
        if (summaryText.isNotEmpty()) return summaryText

        val infoText = extras.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()?.trim().orEmpty()
        if (infoText.isNotEmpty()) return infoText

        // 6. Legacy ticker text fallback
        return notification.tickerText?.toString()?.trim().orEmpty()
    }

    private fun extractMessagingLines(extras: Bundle): String {
        return try {
            @Suppress("DEPRECATION")
            val rawMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return ""
            rawMessages
                .filterIsInstance<Bundle>()
                .mapNotNull { bundle ->
                    val text = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
                    if (text.isEmpty()) return@mapNotNull null
                    val sender = bundle.getCharSequence("sender")?.toString()?.trim().orEmpty()
                    if (sender.isNotEmpty()) "$sender: $text" else text
                }
                .joinToString(separator = "\n")
        } catch (_: Exception) {
            ""
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        _isListenerConnected.value = false
        serviceScope.cancel()
    }
}
