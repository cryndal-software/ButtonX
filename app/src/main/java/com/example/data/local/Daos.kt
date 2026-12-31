/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface KeyMappingDao {
    @Query("SELECT * FROM key_mappings ORDER BY isEnabled DESC, createdAt DESC")
    fun observeAll(): Flow<List<KeyMappingEntity>>

    @Query("SELECT * FROM key_mappings WHERE isEnabled = 1")
    suspend fun getEnabledOnce(): List<KeyMappingEntity>

    @Query("SELECT * FROM key_mappings WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): KeyMappingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(mapping: KeyMappingEntity): Long

    @Update
    suspend fun update(mapping: KeyMappingEntity)

    @Query("UPDATE key_mappings SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE key_mappings SET hitCount = hitCount + 1, lastTriggeredAt = :timestamp WHERE id = :id")
    suspend fun incrementHit(id: Long, timestamp: Long = System.currentTimeMillis())

    @Query("DELETE FROM key_mappings WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface EventLogDao {
    @Query("SELECT * FROM event_logs ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecent(limit: Int = 150): Flow<List<EventLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: EventLogEntity)

    @Query("DELETE FROM event_logs WHERE id NOT IN (SELECT id FROM event_logs ORDER BY timestamp DESC LIMIT :keep)")
    suspend fun trimOld(keep: Int = 200)

    @Query("DELETE FROM event_logs")
    suspend fun clearAll()
}
