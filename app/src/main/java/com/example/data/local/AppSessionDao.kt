package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AppSessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: AppSessionEntity): Long

    @Query("SELECT * FROM app_sessions ORDER BY startTimestamp DESC")
    fun getAllAppSessions(): Flow<List<AppSessionEntity>>

    @Query("SELECT * FROM app_sessions WHERE startTimestamp >= :sinceTimestamp ORDER BY startTimestamp DESC")
    fun getAppSessionsSince(sinceTimestamp: Long): Flow<List<AppSessionEntity>>

    @Query("SELECT * FROM app_sessions WHERE isSynced = 0 ORDER BY startTimestamp ASC")
    suspend fun getUnsyncedAppSessions(): List<AppSessionEntity>

    @Query("UPDATE app_sessions SET isSynced = 1 WHERE id = :id")
    suspend fun markAsSynced(id: Long)

    @Query("UPDATE app_sessions SET isSynced = 1 WHERE id IN (:ids)")
    suspend fun markAsSynced(ids: List<Long>)

    @Update
    suspend fun update(session: AppSessionEntity)

    @Query("DELETE FROM app_sessions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM app_sessions")
    suspend fun clearAllAppSessions()

    @Query("SELECT COUNT(*) FROM app_sessions WHERE packageName = :packageName AND startTimestamp = :startTimestamp")
    suspend fun countSession(packageName: String, startTimestamp: Long): Int
}


