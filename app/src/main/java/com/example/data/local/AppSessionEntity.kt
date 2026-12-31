package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Represents an app usage session with duration and foreground window tracking.
 */
@Entity(tableName = "app_sessions")
data class AppSessionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val packageName: String,
    val appName: String,
    val startTimestamp: Long,
    val endTimestamp: Long,
    val durationMillis: Long,
    val isSynced: Boolean = false
)
