package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppDatabase
import com.example.data.local.AppSettings
import com.example.data.local.ConversionHistoryEntity
import com.example.data.local.GeneratedAddonEntity
import com.example.data.local.SettingsRepository
import com.example.data.local.StorageManager
import com.example.data.local.StorageStats
import com.example.domain.model.AnalysisProgress
import com.example.domain.model.AnalysisReport
import com.example.domain.model.ConversionConfig
import com.example.domain.model.ConversionProgress
import com.example.domain.model.ConversionResult
import com.example.domain.model.ImportedFileInfo
import com.example.domain.model.ValidationReport
import com.example.engine.analyzer.ModAnalyzerEngine
import com.example.engine.converter.AddonValidator
import com.example.engine.converter.ConversionPipelineEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

sealed interface AnalysisUiState {
    data object Idle : AnalysisUiState
    data class Running(val progress: AnalysisProgress) : AnalysisUiState
    data class Success(val report: AnalysisReport) : AnalysisUiState
    data class Error(val message: String) : AnalysisUiState
}

sealed interface ConversionUiState {
    data object Idle : ConversionUiState
    data class Running(val progress: ConversionProgress) : ConversionUiState
    data class Success(val result: ConversionResult) : ConversionUiState
    data object Cancelled : ConversionUiState
    data class Error(val message: String) : ConversionUiState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getInstance(application)
    private val historyDao = db.conversionHistoryDao()
    private val addonDao = db.generatedAddonDao()
    private val settingsRepo = SettingsRepository(application)
    val storageManager = StorageManager(application)

    private val analyzerEngine = ModAnalyzerEngine()
    private val conversionEngine = ConversionPipelineEngine()

    val settings: StateFlow<AppSettings> = settingsRepo.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings(),
    )

    val historyList: StateFlow<List<ConversionHistoryEntity>> = historyDao.observeAll().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    val addonsList: StateFlow<List<GeneratedAddonEntity>> = addonDao.observeAll().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    private val _storageStats = MutableStateFlow(StorageStats(0L, 0L, 0L, 0L))
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    private val _importedFile = MutableStateFlow<ImportedFileInfo?>(null)
    val importedFile: StateFlow<ImportedFileInfo?> = _importedFile.asStateFlow()

    private val _analysisState = MutableStateFlow<AnalysisUiState>(AnalysisUiState.Idle)
    val analysisState: StateFlow<AnalysisUiState> = _analysisState.asStateFlow()

    private val _conversionState = MutableStateFlow<ConversionUiState>(ConversionUiState.Idle)
    val conversionState: StateFlow<ConversionUiState> = _conversionState.asStateFlow()

    private val _selectedAddonValidation = MutableStateFlow<Pair<String, ValidationReport>?>(null)
    val selectedAddonValidation: StateFlow<Pair<String, ValidationReport>?> = _selectedAddonValidation.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private var analysisJob: Job? = null
    private var conversionJob: Job? = null

    init {
        refreshStorageStats()
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            _storageStats.value = storageManager.calculateStorageStats()
        }
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun postMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun importModUri(uri: Uri) {
        viewModelScope.launch {
            val result = storageManager.importFromUri(uri)
            result.onSuccess { info ->
                _importedFile.value = info
                _analysisState.value = AnalysisUiState.Idle
                _conversionState.value = ConversionUiState.Idle
                refreshStorageStats()
            }.onFailure { err ->
                _snackbarMessage.value = err.localizedMessage ?: "Falha ao importar arquivo."
            }
        }
    }

    fun addAuxiliaryUri(uri: Uri) {
        val current = _importedFile.value ?: return
        viewModelScope.launch {
            storageManager.importAuxiliaryUri(uri, current.id)
                .onSuccess { auxPath ->
                    _importedFile.value = current.copy(
                        auxiliaryPaths = (current.auxiliaryPaths + auxPath).distinct()
                    )
                    refreshStorageStats()
                    _snackbarMessage.value = "Arquivo auxiliar anexado."
                }
                .onFailure { err ->
                    _snackbarMessage.value = err.localizedMessage ?: "Falha ao anexar arquivo auxiliar."
                }
        }
    }

    fun clearImportedFile() {
        _importedFile.value = null
        _analysisState.value = AnalysisUiState.Idle
    }

    fun startAnalysis() {
        val file = _importedFile.value ?: return
        analysisJob?.cancel()
        analysisJob = viewModelScope.launch {
            try {
                val report = analyzerEngine.analyze(
                    importedFile = file,
                    workspaceDir = storageManager.workspacesDir,
                ) { progress ->
                    _analysisState.value = AnalysisUiState.Running(progress)
                }
                _analysisState.value = AnalysisUiState.Success(report)
                refreshStorageStats()
            } catch (e: CancellationException) {
                _analysisState.value = AnalysisUiState.Idle
                throw e
            } catch (e: Exception) {
                _analysisState.value = AnalysisUiState.Error(
                    e.localizedMessage ?: "Erro inesperado ao analisar o arquivo."
                )
            }
        }
    }

    fun cancelAnalysis() {
        analysisJob?.cancel()
        analysisJob = null
        _analysisState.value = AnalysisUiState.Idle
    }

    fun startConversion(configOverride: ConversionConfig? = null) {
        val report = (_analysisState.value as? AnalysisUiState.Success)?.report ?: return
        val config = configOverride ?: settings.value.toConversionConfig()
        conversionJob?.cancel()
        conversionJob = viewModelScope.launch {
            try {
                val result = conversionEngine.convert(
                    report = report,
                    config = config,
                    workspacesRootDir = storageManager.workspacesDir,
                    addonsOutputDir = storageManager.addonsDir,
                ) { progress ->
                    _conversionState.value = ConversionUiState.Running(progress)
                }
                _conversionState.value = ConversionUiState.Success(result)

                // Persist to Room database
                val addonEntity = GeneratedAddonEntity(
                    id = result.conversionId,
                    addonName = result.addonName,
                    modId = result.modId,
                    loaderName = report.loader.displayName,
                    compatibilityRating = result.compatibilityRating.label,
                    compatibilityPercent = result.compatibilityScorePercent,
                    mcaddonPath = result.mcaddonPath,
                    mcpackBpPath = result.mcpackBpPath,
                    mcpackRpPath = result.mcpackRpPath,
                    workspaceDirPath = result.workspaceDirPath,
                    iconPath = result.iconPath,
                    totalSizeBytes = result.totalSizeBytes,
                    convertedCount = result.convertedComponents.size,
                    unconvertedCount = result.unconvertedComponents.size,
                    isValid = result.validationReport.isValid,
                    validationSummary = "${result.validationReport.errorCount} erros, ${result.validationReport.warningCount} avisos",
                    createdAtEpochMs = result.createdAtEpochMs,
                )
                addonDao.upsert(addonEntity)

                val summaryJson = JSONObject().apply {
                    put("modName", report.modName)
                    put("loader", report.loader.displayName)
                    put("converted", result.convertedComponents.size)
                    put("unconverted", result.unconvertedComponents.size)
                }.toString()

                historyDao.upsert(
                    ConversionHistoryEntity(
                        id = result.conversionId,
                        modName = report.modName,
                        modId = report.modId,
                        loaderName = report.loader.displayName,
                        javaVersion = report.javaMinecraftVersion,
                        sourceFileName = _importedFile.value?.displayName ?: "${report.modId}.jar",
                        sourceSizeBytes = report.fileSizeBytes,
                        compatibilityRating = result.compatibilityRating.label,
                        compatibilityPercent = result.compatibilityScorePercent,
                        convertedCount = result.convertedComponents.size,
                        unconvertedCount = result.unconvertedComponents.size,
                        validationErrors = result.validationReport.errorCount,
                        validationWarnings = result.validationReport.warningCount,
                        mcaddonPath = result.mcaddonPath,
                        summaryReportJson = summaryJson,
                        createdAtEpochMs = result.createdAtEpochMs,
                    )
                )

                if (settings.value.autoCleanImports) {
                    _importedFile.value?.let { File(it.localPath).delete() }
                }
                refreshStorageStats()
            } catch (e: CancellationException) {
                _conversionState.value = ConversionUiState.Cancelled
                throw e
            } catch (e: Exception) {
                _conversionState.value = ConversionUiState.Error(
                    e.localizedMessage ?: "Falha durante a conversão do mod."
                )
            }
        }
    }

    fun cancelConversion() {
        conversionJob?.cancel()
        conversionJob = null
        _conversionState.value = ConversionUiState.Cancelled
    }

    fun exportFileToUri(sourcePath: String, destinationUri: Uri, label: String) {
        viewModelScope.launch {
            storageManager.copyFileToUri(File(sourcePath), destinationUri)
                .onSuccess { _snackbarMessage.value = "$label exportado com sucesso!" }
                .onFailure { _snackbarMessage.value = it.localizedMessage ?: "Erro ao exportar arquivo." }
        }
    }

    fun revalidateAddon(addon: GeneratedAddonEntity) {
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                val bp = File(addon.workspaceDirPath, "BP")
                val rp = File(addon.workspaceDirPath, "RP")
                AddonValidator.validate(bp, rp)
            }
            _selectedAddonValidation.value = addon.addonName to report
        }
    }

    fun dismissValidationDialog() {
        _selectedAddonValidation.value = null
    }

    fun deleteAddon(addon: GeneratedAddonEntity) {
        viewModelScope.launch {
            storageManager.deleteAddonFiles(addon)
            addonDao.deleteById(addon.id)
            refreshStorageStats()
            _snackbarMessage.value = "Add-on '${addon.addonName}' removido."
        }
    }

    fun deleteHistoryEntry(id: String) {
        viewModelScope.launch {
            historyDao.deleteById(id)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyDao.clearAll()
            _snackbarMessage.value = "Histórico limpo."
        }
    }

    fun clearTempStorage() {
        viewModelScope.launch {
            storageManager.clearImportsAndTempWorkspaces()
            refreshStorageStats()
            _snackbarMessage.value = "Arquivos temporários de importação removidos."
        }
    }

    fun setAiEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAiEnabled(enabled) }
    }

    fun setScriptApiEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setScriptApiEnabled(enabled) }
    }

    fun setTargetBedrockVersion(version: String) {
        viewModelScope.launch { settingsRepo.setTargetBedrockVersion(version) }
    }

    fun setExportSeparatePacks(separate: Boolean) {
        viewModelScope.launch { settingsRepo.setExportSeparatePacksDefault(separate) }
    }

    fun setIncludeTechnicalComments(include: Boolean) {
        viewModelScope.launch { settingsRepo.setIncludeTechnicalComments(include) }
    }

    fun setAutoCleanImports(autoClean: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoCleanImports(autoClean) }
    }
}
