package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WebVisitDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(visit: WebVisitEntity): Long

    @Query("SELECT * FROM web_visits ORDER BY timestamp DESC")
    fun getAllWebVisits(): Flow<List<WebVisitEntity>>

    @Query("SELECT * FROM web_visits WHERE timestamp >= :sinceTimestamp ORDER BY timestamp DESC")
    fun getWebVisitsSince(sinceTimestamp: Long): Flow<List<WebVisitEntity>>

    @Query("SELECT * FROM web_visits WHERE isSynced = 0 ORDER BY timestamp ASC")
    suspend fun getUnsyncedWebVisits(): List<WebVisitEntity>

    @Query("UPDATE web_visits SET isSynced = 1 WHERE id = :id")
    suspend fun markAsSynced(id: Long)

    @Query("UPDATE web_visits SET isSynced = 1 WHERE id IN (:ids)")
    suspend fun markAsSynced(ids: List<Long>)

    @Update
    suspend fun update(visit: WebVisitEntity)

    @Query("DELETE FROM web_visits WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM web_visits")
    suspend fun clearAllWebVisits()
}

