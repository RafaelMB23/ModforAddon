package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "generated_addons")
data class GeneratedAddonEntity(
    @PrimaryKey val id: String,
    val addonName: String,
    val modId: String,
    val loaderName: String,
    val compatibilityRating: String,
    val compatibilityPercent: Int,
    val mcaddonPath: String,
    val mcpackBpPath: String,
    val mcpackRpPath: String,
    val workspaceDirPath: String,
    val iconPath: String?,
    val totalSizeBytes: Long,
    val convertedCount: Int,
    val unconvertedCount: Int,
    val isValid: Boolean,
    val validationSummary: String,
    val createdAtEpochMs: Long,
)
