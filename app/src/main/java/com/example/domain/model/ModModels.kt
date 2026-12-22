package com.example.domain.model

enum class ModLoader(val displayName: String) {
    FORGE("Minecraft Forge"),
    NEOFORGE("NeoForge"),
    FABRIC("Fabric"),
    QUILT("Quilt / Fabric"),
    DATAPACK_ZIP("Mod / Pacote ZIP"),
    UNKNOWN("Desconhecido"),
}

enum class FeatureCategory(val displayName: String) {
    ITEM("Itens"),
    TOOL_WEAPON("Ferramentas e Armas"),
    ARMOR("Armaduras"),
    BLOCK("Blocos"),
    CROP_FARMING("Agricultura e Cultivos"),
    ENTITY_MOB("Entidades e Mobs"),
    RECIPE("Receitas"),
    LOOT_TABLE("Tabelas de Loot"),
    TEXTURE("Texturas"),
    MODEL_3D("Modelos 3D"),
    SOUND("Sons"),
    LANGUAGE("Idiomas"),
    EFFECT_ABILITY("Efeitos e Habilidades"),
    MINING_SYSTEM("Sistema de Mineração"),
    MACHINE_MECHANISM("Máquinas e Mecanismos"),
    STRUCTURE("Estruturas"),
    GUI_RENDERING("Interface / Renderização"),
    NETWORKING_MIXIN("Rede / Mixins / Coremod"),
}

enum class ConvertibilityStatus(val label: String) {
    CONVERTIBLE("Convertível"),
    PARTIALLY_CONVERTIBLE("Parcialmente convertível"),
    INCOMPATIBLE("Incompatível"),
}

enum class CompatibilityRating(val label: String) {
    HIGH("Alta compatibilidade"),
    PARTIAL("Compatibilidade parcial"),
    LOW("Baixa compatibilidade"),
}

enum class AnalysisStage(val stepIndex: Int, val label: String) {
    EXTRACTING(1, "Extraindo arquivos"),
    IDENTIFYING_DEPS(2, "Identificando dependências"),
    ANALYZING_FEATURES(3, "Analisando funcionalidades"),
    IDENTIFYING_CONVERTIBLE(4, "Identificando recursos convertíveis"),
    PREPARING_BEDROCK(5, "Preparando estruturas Bedrock"),
    CHECKING_COMPATIBILITY(6, "Verificando compatibilidade"),
}

enum class ExportPackageType(val label: String, val extension: String) {
    MCADDON("Pacote completo (.mcaddon)", "mcaddon"),
    MCPACK_COMBINED("Pacote único (.mcpack)", "mcpack"),
    MCPACK_BP("Behavior Pack (.mcpack)", "mcpack"),
    MCPACK_RP("Resource Pack (.mcpack)", "mcpack"),
    SEPARATE_ZIPS("BP + RP separados (.zip)", "zip"),
}

data class ImportedFileInfo(
    val id: String,
    val displayName: String,
    val localPath: String,
    val sizeBytes: Long,
    val sha256Short: String,
    val isZipArchive: Boolean,
    val auxiliaryPaths: List<String> = emptyList(),
)

data class ModDependency(
    val modId: String,
    val versionRange: String,
    val mandatory: Boolean,
    val note: String = "",
)

data class JavaClassSummary(
    val className: String,
    val superClassName: String,
    val interfaces: List<String>,
    val referencedStrings: List<String>,
    val referencedTypes: List<String>,
    val methods: List<String>,
    val fields: List<String>,
    val inferredRole: String,
    val numericHints: List<String> = emptyList(),
)

data class ModAssetCatalog(
    val modId: String,
    val namespaces: List<String> = emptyList(),
    val textures: List<String> = emptyList(),
    val animatedTextureMetas: List<String> = emptyList(),
    val models: List<String> = emptyList(),
    val geoModels: List<String> = emptyList(),
    val animationFiles: List<String> = emptyList(),
    val blockstates: List<String> = emptyList(),
    val sounds: List<String> = emptyList(),
    val soundDefinitionsJson: String? = null,
    val langFiles: List<String> = emptyList(),
    val recipes: List<String> = emptyList(),
    val lootTables: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val structures: List<String> = emptyList(),
    val functions: List<String> = emptyList(),
    val particles: List<String> = emptyList(),
    val worldgenFiles: List<String> = emptyList(),
    val advancments: List<String> = emptyList(),
    /** OptiFine/EMF Custom Entity Models (.jem/.jpm) under optifine/cem/. */
    val cemModels: List<String> = emptyList(),
    val iconPath: String? = null,
)

data class AnalyzedFeature(
    val id: String,
    val name: String,
    val category: FeatureCategory,
    val status: ConvertibilityStatus,
    val sourcePath: String,
    val bedrockTarget: String,
    val explanation: String,
    val alternativeSuggestion: String? = null,
    val requiresScriptApi: Boolean = false,
    val requiresAiReconstruction: Boolean = false,
)

data class AnalysisReport(
    val reportId: String,
    val modId: String,
    val modName: String,
    val modVersion: String,
    val modDescription: String,
    val authors: List<String>,
    val loader: ModLoader,
    val javaMinecraftVersion: String,
    val fileSizeBytes: Long,
    val extractedDirPath: String,
    val totalArchiveEntries: Int,
    val classCount: Int,
    val dependencies: List<ModDependency>,
    val assetCatalog: ModAssetCatalog,
    val classSummaries: List<JavaClassSummary>,
    val features: List<AnalyzedFeature>,
    val estimatedCompatibilityPercent: Int,
    val estimatedRating: CompatibilityRating,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
) {
    val convertibleFeatures: List<AnalyzedFeature>
        get() = features.filter { it.status == ConvertibilityStatus.CONVERTIBLE }

    val partialFeatures: List<AnalyzedFeature>
        get() = features.filter { it.status == ConvertibilityStatus.PARTIALLY_CONVERTIBLE }

    val incompatibleFeatures: List<AnalyzedFeature>
        get() = features.filter { it.status == ConvertibilityStatus.INCOMPATIBLE }
}

data class AnalysisProgress(
    val stage: AnalysisStage,
    val progressFraction: Float,
    val currentDetail: String,
    val logs: List<String> = emptyList(),
)

data class ConversionConfig(
    val useAiReconstruction: Boolean = true,
    val enableScriptApi: Boolean = true,
    val targetBedrockVersion: String = "1.21.40",
    val exportSeparatePacks: Boolean = false,
    val includeTechnicalComments: Boolean = true,
)

data class ConversionProgress(
    val progressFraction: Float,
    val currentFile: String,
    val currentPhase: String,
    val convertedCount: Int,
    val errorCount: Int,
    val convertedComponents: List<String>,
    val errors: List<String>,
    val logs: List<String>,
)

enum class ValidationSeverity {
    ERROR,
    WARNING,
}

data class ValidationIssue(
    val severity: ValidationSeverity,
    val filePath: String,
    val category: String,
    val message: String,
)

data class ValidationReport(
    val isValid: Boolean,
    val checkedFileCount: Int,
    val issues: List<ValidationIssue>,
) {
    val errorCount: Int get() = issues.count { it.severity == ValidationSeverity.ERROR }
    val warningCount: Int get() = issues.count { it.severity == ValidationSeverity.WARNING }
}

data class ConversionResult(
    val conversionId: String,
    val addonName: String,
    val modId: String,
    val iconPath: String?,
    val workspaceDirPath: String,
    val behaviorPackDirPath: String,
    val resourcePackDirPath: String,
    val mcaddonPath: String,
    /** Empty when the package is Resource-Pack-only (no behavior content). */
    val mcpackBpPath: String,
    val hasBehaviorPack: Boolean = true,
    val mcpackRpPath: String,
    val convertedComponents: List<AnalyzedFeature>,
    val unconvertedComponents: List<AnalyzedFeature>,
    val aiInsights: List<String>,
    val validationReport: ValidationReport,
    val compatibilityScorePercent: Int,
    val compatibilityRating: CompatibilityRating,
    val totalSizeBytes: Long,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
)
