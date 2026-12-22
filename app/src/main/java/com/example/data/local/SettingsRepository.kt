package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.ConversionConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "j2b_settings")

data class AppSettings(
    val aiEnabled: Boolean = true,
    val scriptApiEnabled: Boolean = true,
    val targetBedrockVersion: String = "1.21.40",
    val exportSeparatePacksDefault: Boolean = false,
    val includeTechnicalComments: Boolean = true,
    val autoCleanImports: Boolean = false,
) {
    fun toConversionConfig(): ConversionConfig = ConversionConfig(
        useAiReconstruction = aiEnabled,
        enableScriptApi = scriptApiEnabled,
        targetBedrockVersion = targetBedrockVersion,
        exportSeparatePacks = exportSeparatePacksDefault,
        includeTechnicalComments = includeTechnicalComments,
    )
}

class SettingsRepository(private val context: Context) {
    private object Keys {
        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val SCRIPT_API_ENABLED = booleanPreferencesKey("script_api_enabled")
        val TARGET_BEDROCK_VERSION = stringPreferencesKey("target_bedrock_version")
        val EXPORT_SEPARATE = booleanPreferencesKey("export_separate")
        val TECH_COMMENTS = booleanPreferencesKey("tech_comments")
        val AUTO_CLEAN_IMPORTS = booleanPreferencesKey("auto_clean_imports")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
        AppSettings(
            aiEnabled = prefs[Keys.AI_ENABLED] ?: true,
            scriptApiEnabled = prefs[Keys.SCRIPT_API_ENABLED] ?: true,
            targetBedrockVersion = prefs[Keys.TARGET_BEDROCK_VERSION] ?: "1.21.40",
            exportSeparatePacksDefault = prefs[Keys.EXPORT_SEPARATE] ?: false,
            includeTechnicalComments = prefs[Keys.TECH_COMMENTS] ?: true,
            autoCleanImports = prefs[Keys.AUTO_CLEAN_IMPORTS] ?: false,
        )
    }

    suspend fun setAiEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AI_ENABLED] = enabled }
    }

    suspend fun setScriptApiEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SCRIPT_API_ENABLED] = enabled }
    }

    suspend fun setTargetBedrockVersion(version: String) {
        context.settingsDataStore.edit { it[Keys.TARGET_BEDROCK_VERSION] = version }
    }

    suspend fun setExportSeparatePacksDefault(separate: Boolean) {
        context.settingsDataStore.edit { it[Keys.EXPORT_SEPARATE] = separate }
    }

    suspend fun setIncludeTechnicalComments(include: Boolean) {
        context.settingsDataStore.edit { it[Keys.TECH_COMMENTS] = include }
    }

    suspend fun setAutoCleanImports(autoClean: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_CLEAN_IMPORTS] = autoClean }
    }
}
