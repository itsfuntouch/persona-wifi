package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Represents an individual website visit captured via browser accessibility events.
 */
@Entity(tableName = "web_visits")
data class WebVisitEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val url: String,
    val baseDomain: String,
    val browserPackage: String,
    val timestamp: Long,
    val isSynced: Boolean = false
)
