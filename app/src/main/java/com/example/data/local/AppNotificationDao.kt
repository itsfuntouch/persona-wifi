package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Aggregated notification frequency projection per application.
 */
data class AppNotificationCountRow(
    val packageName: String,
    val appName: String,
    val notificationCount: Int,
    val lastTimestamp: Long,
    val latestTitle: String,
    val latestContent: String
)

@Dao
interface AppNotificationDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(notification: AppNotificationEntity): Long

    @Query("SELECT * FROM app_notifications WHERE dedupeKey = :dedupeKey LIMIT 1")
    suspend fun findByDedupeKey(dedupeKey: String): AppNotificationEntity?

    @Query("SELECT * FROM app_notifications WHERE notificationKey = :notificationKey AND interactionStatus = 'active' ORDER BY postedTimestamp DESC")
    suspend fun getActiveByNotificationKey(notificationKey: String): List<AppNotificationEntity>

    @Query("SELECT * FROM app_notifications WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AppNotificationEntity?

    @Query("SELECT * FROM app_notifications ORDER BY postedTimestamp DESC")
    fun getAllNotifications(): Flow<List<AppNotificationEntity>>

    @Query("SELECT * FROM app_notifications WHERE postedTimestamp >= :sinceTimestamp ORDER BY postedTimestamp DESC")
    fun getNotificationsSince(sinceTimestamp: Long): Flow<List<AppNotificationEntity>>

    @Query("SELECT * FROM app_notifications WHERE packageName = :packageName ORDER BY postedTimestamp DESC")
    fun getNotificationsForApp(packageName: String): Flow<List<AppNotificationEntity>>

    @Query("SELECT * FROM app_notifications ORDER BY postedTimestamp DESC")
    suspend fun getAllNotificationsSnapshot(): List<AppNotificationEntity>

    @Query("SELECT * FROM app_notifications WHERE isSynced = 0 ORDER BY postedTimestamp ASC")
    suspend fun getUnsyncedNotifications(): List<AppNotificationEntity>

    @Query("SELECT COUNT(*) FROM app_notifications")
    suspend fun getTotalCount(): Int

    @Query("SELECT COUNT(*) FROM app_notifications WHERE isSynced = 0")
    suspend fun getUnsyncedCount(): Int

    @Query(
        """
        UPDATE app_notifications
        SET interactionStatus = :status,
            clickedTimestamp = CASE WHEN :clickedTs IS NOT NULL THEN :clickedTs ELSE clickedTimestamp END,
            dismissedTimestamp = CASE WHEN :dismissedTs IS NOT NULL THEN :dismissedTs ELSE dismissedTimestamp END,
            lastUpdatedTimestamp = :updatedTs,
            isSynced = 0
        WHERE id IN (:ids)
        """
    )
    suspend fun updateInteraction(
        ids: List<Long>,
        status: String,
        clickedTs: Long?,
        dismissedTs: Long?,
        updatedTs: Long
    )

    @Query("UPDATE app_notifications SET isSynced = 1 WHERE id = :id")
    suspend fun markAsSynced(id: Long)

    @Query("UPDATE app_notifications SET isSynced = 1 WHERE id IN (:ids)")
    suspend fun markAsSynced(ids: List<Long>)

    @Query("DELETE FROM app_notifications WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM app_notifications WHERE packageName = :packageName")
    suspend fun deleteForPackage(packageName: String)

    @Query("DELETE FROM app_notifications")
    suspend fun clearAllNotifications()
}
