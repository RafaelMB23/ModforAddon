package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversionHistoryDao {
    @Query("SELECT * FROM conversion_history ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<ConversionHistoryEntity>>

    @Query("SELECT * FROM conversion_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ConversionHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: ConversionHistoryEntity)

    @Query("DELETE FROM conversion_history WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM conversion_history")
    suspend fun clearAll()
}

@Dao
interface GeneratedAddonDao {
    @Query("SELECT * FROM generated_addons ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<GeneratedAddonEntity>>

    @Query("SELECT * FROM generated_addons WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): GeneratedAddonEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: GeneratedAddonEntity)

    @Query("DELETE FROM generated_addons WHERE id = :id")
    suspend fun deleteById(id: String)
}
