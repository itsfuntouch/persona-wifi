package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Stores a captured notification from any installed app, preserving heading/title,
 * full content text, and metadata for frequency analysis and Cloud Firestore sync.
 */
@Entity(
    tableName = "app_notifications",
    indices = [
        Index(value = ["packageName"]),
        Index(value = ["postedTimestamp"]),
        Index(value = ["dedupeKey"], unique = true)
    ]
)
data class AppNotificationEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val notificationKey: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val content: String,
    val subText: String = "",
    val channelId: String = "",
    val category: String = "",
    val postedTimestamp: Long,
    val capturedTimestamp: Long = System.currentTimeMillis(),
    val isGroupSummary: Boolean = false,
    val isOngoing: Boolean = false,
    val dedupeKey: String,
    val isSynced: Boolean = false
)
