package com.fretpitch.domain.repository

import com.fretpitch.domain.model.AppMode
import kotlinx.coroutines.flow.Flow

interface UserPreferencesRepository {
    val speedLevel: Flow<Int>
    val appMode: Flow<AppMode>
    val includeSharps: Flow<Boolean>
    val sessionLimit: Flow<Int?>

    suspend fun updateSpeedLevel(level: Int)
    suspend fun updateAppMode(mode: AppMode)
    suspend fun updateIncludeSharps(include: Boolean)
    suspend fun updateSessionLimit(limit: Int?)
}
