package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "conversion_history")
data class ConversionHistoryEntity(
    @PrimaryKey val id: String,
    val modName: String,
    val modId: String,
    val loaderName: String,
    val javaVersion: String,
    val sourceFileName: String,
    val sourceSizeBytes: Long,
    val compatibilityRating: String,
    val compatibilityPercent: Int,
    val convertedCount: Int,
    val unconvertedCount: Int,
    val validationErrors: Int,
    val validationWarnings: Int,
    val mcaddonPath: String?,
    val summaryReportJson: String,
    val createdAtEpochMs: Long,
)
