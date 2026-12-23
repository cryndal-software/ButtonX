package com.example.data.repository

import com.example.data.local.EventLogDao
import com.example.data.local.EventLogEntity
import com.example.data.local.KeyMappingDao
import com.example.data.local.KeyMappingEntity
import kotlinx.coroutines.flow.Flow

class KeyMapperRepository(
    private val mappingDao: KeyMappingDao,
    private val eventLogDao: EventLogDao,
) {
    val mappings: Flow<List<KeyMappingEntity>> = mappingDao.observeAll()
    val recentLogs: Flow<List<EventLogEntity>> = eventLogDao.observeRecent(150)

    suspend fun getEnabledMappings(): List<KeyMappingEntity> = mappingDao.getEnabledOnce()

    suspend fun getMapping(id: Long): KeyMappingEntity? = mappingDao.getById(id)

    suspend fun saveMapping(mapping: KeyMappingEntity): Long = mappingDao.upsert(mapping)

    suspend fun setMappingEnabled(id: Long, enabled: Boolean) = mappingDao.setEnabled(id, enabled)

    suspend fun recordMappingHit(id: Long) = mappingDao.incrementHit(id)

    suspend fun deleteMapping(id: Long) = mappingDao.deleteById(id)

    suspend fun logEvent(event: EventLogEntity) {
        eventLogDao.insert(event)
        eventLogDao.trimOld(200)
    }

    suspend fun clearLogs() = eventLogDao.clearAll()
}
