package com.example.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.R
import com.example.service.WebNotificationAction
import com.example.service.WebNotificationDispatcher
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/**
 * WorkManager worker that delivers scheduled (or overdue) web notifications.
 *
 * Always re-checks the live Firestore document right before posting so edits,
 * reschedules, cancellations, or sign-out account switches are strictly honored
 * and duplicate deliveries are prevented.
 */
class ScheduledNotificationWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        const val KEY_USER_ID = "user_id"
        const val KEY_DOC_ID = "doc_id"
        const val WORK_TAG = "web_scheduled_notification"
        private const val TAG = "ScheduledNotifWorker"
        private const val MAX_RETRY_ATTEMPTS = 3

        fun uniqueWorkName(userId: String, docId: String): String =
            "web_notif_${userId}_$docId"
    }

    override suspend fun doWork(): Result {
        val userId = inputData.getString(KEY_USER_ID)?.trim().orEmpty()
        val docId = inputData.getString(KEY_DOC_ID)?.trim().orEmpty()
        if (userId.isEmpty() || docId.isEmpty()) {
            Log.w(TAG, "Missing userId or docId in ScheduledNotificationWorker input")
            return Result.success()
        }

        // Strict per-user isolation: never deliver a notification if signed out or switched user
        val currentUser = Firebase.auth.currentUser
        if (currentUser == null || currentUser.uid != userId) {
            Log.i(TAG, "Skipping scheduled notification $docId: user not signed in or mismatched uid")
            return Result.success()
        }

        val dbId = try {
            applicationContext.getString(R.string.firestore_database_id)
        } catch (_: Exception) {
            return Result.success()
        }
        if (dbId.isBlank() || dbId == "(default)") return Result.success()

        return try {
            val firestore = FirebaseFirestore.getInstance(dbId)
            val docRef = firestore.collection("users")
                .document(userId)
                .collection("web_notifications")
                .document(docId)

            val doc = docRef.get().await()
            if (!doc.exists()) {
                Log.i(TAG, "Scheduled notification $docId was deleted; skipping delivery")
                return Result.success()
            }

            val dispatcher = WebNotificationDispatcher.getInstance(applicationContext)
            val status = doc.getString("status")
            val scheduledAt = WebNotificationDispatcher.extractScheduledMillis(doc)
            val action = WebNotificationDispatcher.classifyNotification(
                status = status,
                scheduledForMillis = scheduledAt,
                nowMillis = System.currentTimeMillis()
            )

            when (action) {
                WebNotificationAction.CANCEL,
                WebNotificationAction.IGNORE -> {
                    Log.i(TAG, "Scheduled notification $docId status=$status; nothing to deliver")
                    Result.success()
                }

                WebNotificationAction.SCHEDULE -> {
                    if (scheduledAt != null) {
                        dispatcher.scheduleWork(userId, docId, scheduledAt)
                    }
                    Result.success()
                }

                WebNotificationAction.DELIVER_NOW -> {
                    dispatcher.deliverDocumentSafely(userId, doc)
                    Result.success()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error executing scheduled notification $docId: ${e.message}")
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }
}
