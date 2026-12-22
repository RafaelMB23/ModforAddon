package com.example.engine.analyzer

import com.example.engine.converter.CemEntityConverter
import com.example.domain.model.AnalysisProgress
import com.example.domain.model.AnalysisReport
import com.example.domain.model.AnalysisStage
import com.example.domain.model.AnalyzedFeature
import com.example.domain.model.CompatibilityRating
import com.example.domain.model.ConvertibilityStatus
import com.example.domain.model.FeatureCategory
import com.example.domain.model.ImportedFileInfo
import com.example.domain.model.JavaClassSummary
import com.example.domain.model.ModAssetCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

class ModAnalyzerEngine {

    suspend fun analyze(
        importedFile: ImportedFileInfo,
        workspaceDir: File,
        onProgress: suspend (AnalysisProgress) -> Unit,
    ): AnalysisReport = withContext(Dispatchers.IO) {
        val logs = mutableListOf<String>()

        suspend fun emitStage(stage: AnalysisStage, fraction: Float, detail: String) {
            currentCoroutineContext().ensureActive()
            logs.add("[${stage.stepIndex}/6] $detail")
            onProgress(
                AnalysisProgress(
                    stage = stage,
                    progressFraction = fraction.coerceIn(0f, 1f),
                    currentDetail = detail,
                    logs = logs.toList(),
                )
            )
        }

        // Stage 1: Extracting files
        emitStage(AnalysisStage.EXTRACTING, 0.05f, "Extraindo ${importedFile.displayName}...")
        val extractDir = File(workspaceDir, "extracted_${importedFile.id}")
        val extraction = SafeZipExtractor.extractArchive(
            archiveFile = File(importedFile.localPath),
            destinationDir = extractDir,
            auxiliaryArchives = importedFile.auxiliaryPaths.map { File(it) },
        )
        emitStage(
            AnalysisStage.EXTRACTING,
            0.18f,
            "Extraídas ${extraction.entryCount} entradas (${extraction.totalUncompressedBytes / 1024} KB)."
        )

        // Stage 2: Identifying dependencies & loader
        emitStage(AnalysisStage.IDENTIFYING_DEPS, 0.25f, "Lendo descritores Forge/Fabric/NeoForge...")
        val metadata = ModMetadataParser.parse(extractDir, importedFile.displayName)
        emitStage(
            AnalysisStage.IDENTIFYING_DEPS,
            0.34f,
            "Detectado: ${metadata.modName} (${metadata.loader.displayName}, MC ${metadata.javaMinecraftVersion})."
        )

        // Stage 3: Analyzing features (assets, data, bytecode)
        emitStage(AnalysisStage.ANALYZING_FEATURES, 0.42f, "Mapeando assets, data packs e classes .class...")
        val catalog = scanAssetCatalog(extractDir, metadata.modId)
        val classFiles = extractDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("class", ignoreCase = true) }
            .toList()

        val classSummaries = mutableListOf<JavaClassSummary>()
        classFiles.forEachIndexed { idx, file ->
            currentCoroutineContext().ensureActive()
            JavaClassBytecodeParser.parseClassFile(file)?.let(classSummaries::add)
            if (idx > 0 && idx % 60 == 0) {
                emitStage(
                    AnalysisStage.ANALYZING_FEATURES,
                    0.42f + 0.18f * (idx.toFloat() / classFiles.size.coerceAtLeast(1)),
                    "Bytecode inspecionado: $idx/${classFiles.size} classes..."
                )
            }
        }
        emitStage(
            AnalysisStage.ANALYZING_FEATURES,
            0.62f,
            "Catálogo: ${catalog.textures.size} texturas, ${catalog.models.size} modelos, ${catalog.recipes.size} receitas, ${classSummaries.size} classes."
        )

        // Stage 4: Identifying convertible resources
        emitStage(AnalysisStage.IDENTIFYING_CONVERTIBLE, 0.72f, "Classificando convertibilidade dos recursos...")
        val features = classifyFeatures(extractDir, metadata.modId, catalog, classSummaries)

        // Stage 5: Preparing Bedrock structures
        emitStage(AnalysisStage.PREPARING_BEDROCK, 0.85f, "Mapeando identificadores e hooks Script API...")
        val requiresScriptCount = features.count { it.requiresScriptApi }
        val aiCandidateCount = features.count { it.requiresAiReconstruction }
        emitStage(
            AnalysisStage.PREPARING_BEDROCK,
            0.90f,
            "Estruturas preparadas ($requiresScriptCount com Script API, $aiCandidateCount candidatos para IA)."
        )

        // Stage 6: Checking compatibility
        emitStage(AnalysisStage.CHECKING_COMPATIBILITY, 0.95f, "Calculando estimativa real de compatibilidade...")
        val (percent, rating) = computeCompatibility(features)
        emitStage(
            AnalysisStage.CHECKING_COMPATIBILITY,
            1.0f,
            "Análise concluída: $percent% (${rating.label})."
        )

        AnalysisReport(
            reportId = UUID.randomUUID().toString(),
            modId = metadata.modId,
            modName = metadata.modName,
            modVersion = metadata.modVersion,
            modDescription = metadata.description,
            authors = metadata.authors,
            loader = metadata.loader,
            javaMinecraftVersion = metadata.javaMinecraftVersion,
            fileSizeBytes = importedFile.sizeBytes,
            extractedDirPath = extractDir.absolutePath,
            totalArchiveEntries = extraction.entryCount,
            classCount = classSummaries.size,
            dependencies = metadata.dependencies,
            assetCatalog = catalog.copy(iconPath = metadata.iconRelativePath ?: catalog.iconPath),
            classSummaries = classSummaries,
            features = features,
            estimatedCompatibilityPercent = percent,
            estimatedRating = rating,
        )
    }

    private fun scanAssetCatalog(rootDir: File, primaryModId: String): ModAssetCatalog {
        val allFiles = rootDir.walkTopDown().filter { it.isFile }.toList()
        val namespaces = linkedSetOf<String>()
        val textures = mutableListOf<String>()
        val animatedMetas = mutableListOf<String>()
        val models = mutableListOf<String>()
        val geoModels = mutableListOf<String>()
        val animationFiles = mutableListOf<String>()
        val blockstates = mutableListOf<String>()
        val sounds = mutableListOf<String>()
        var soundDefJson: String? = null
        val langs = mutableListOf<String>()
        val recipes = mutableListOf<String>()
        val lootTables = mutableListOf<String>()
        val tags = mutableListOf<String>()
        val structures = mutableListOf<String>()
        val functions = mutableListOf<String>()
        val particles = mutableListOf<String>()
        val worldgenFiles = mutableListOf<String>()
        val advancements = mutableListOf<String>()
        val cemModels = mutableListOf<String>()

        for (file in allFiles) {
            val rel = file.relativeTo(rootDir).path.replace('\\', '/')
            val lower = rel.lowercase()
            if (lower.startsWith("assets/") || lower.startsWith("data/")) {
                val ns = rel.substringAfter('/').substringBefore('/', "")
                if (ns.isNotBlank() && ns != "minecraft" && ns != "forge" && ns != "neoforge" && ns != "c") {
                    namespaces.add(ns)
                }
            }
            when {
                "/textures/" in lower && lower.endsWith(".png") -> textures.add(rel)
                "/textures/" in lower && lower.endsWith(".png.mcmeta") -> animatedMetas.add(rel)
                (lower.endsWith(".jem") || lower.endsWith(".jpm")) &&
                    ("/optifine/cem/" in lower || "/cem/" in lower) -> cemModels.add(rel)
                lower.endsWith(".geo.json") -> geoModels.add(rel)
                lower.endsWith(".animation.json") || ("/animations/" in lower && lower.endsWith(".json")) -> animationFiles.add(rel)
                "/models/" in lower && lower.endsWith(".json") -> models.add(rel)
                "/blockstates/" in lower && lower.endsWith(".json") -> blockstates.add(rel)
                "/sounds/" in lower && (lower.endsWith(".ogg") || lower.endsWith(".wav")) -> sounds.add(rel)
                lower.endsWith("/sounds.json") -> soundDefJson = rel
                "/lang/" in lower && (lower.endsWith(".json") || lower.endsWith(".lang")) -> langs.add(rel)
                "/recipes/" in lower || "/recipe/" in lower -> if (lower.endsWith(".json")) recipes.add(rel)
                "/loot_tables/" in lower || "/loot_table/" in lower -> if (lower.endsWith(".json")) lootTables.add(rel)
                "/tags/" in lower && lower.endsWith(".json") -> tags.add(rel)
                "/structures/" in lower || "/structure/" in lower -> if (lower.endsWith(".nbt")) structures.add(rel)
                ("/functions/" in lower || "/function/" in lower) && lower.endsWith(".mcfunction") -> functions.add(rel)
                "/particles/" in lower && lower.endsWith(".json") -> particles.add(rel)
                ("/worldgen/" in lower || "/biome_modifier/" in lower || "/biome/" in lower) &&
                    lower.endsWith(".json") -> worldgenFiles.add(rel)
                "/advancements/" in lower || "/advancement/" in lower -> if (lower.endsWith(".json")) advancements.add(rel)
            }
        }

        return ModAssetCatalog(
            modId = primaryModId,
            namespaces = namespaces.toList(),
            textures = textures,
            animatedTextureMetas = animatedMetas,
            models = models,
            geoModels = geoModels,
            animationFiles = animationFiles,
            blockstates = blockstates,
            sounds = sounds,
            soundDefinitionsJson = soundDefJson,
            langFiles = langs,
            recipes = recipes,
            lootTables = lootTables,
            tags = tags,
            structures = structures,
            functions = functions,
            particles = particles,
            worldgenFiles = worldgenFiles,
            advancments = advancements,
            cemModels = cemModels,
        )
    }

    private fun classifyFeatures(
        rootDir: File,
        modId: String,
        catalog: ModAssetCatalog,
        classes: List<JavaClassSummary>,
    ): List<AnalyzedFeature> {
        val features = mutableListOf<AnalyzedFeature>()

        // 1. Textures & Animated Flipbooks
        if (catalog.textures.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "assets_textures",
                    name = "Texturas (${catalog.textures.size} arquivos PNG)",
                    category = FeatureCategory.TEXTURE,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = "assets/$modId/textures/",
                    bedrockTarget = "RP/textures/ + terrain_texture.json + item_texture.json",
                    explanation = "Texturas PNG podem ser mapeadas diretamente para blocos, itens, armaduras e entidades no Resource Pack.",
                )
            )
        }
        if (catalog.animatedTextureMetas.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "assets_flipbooks",
                    name = "Texturas animadas (${catalog.animatedTextureMetas.size} .mcmeta)",
                    category = FeatureCategory.TEXTURE,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = catalog.animatedTextureMetas.first(),
                    bedrockTarget = "RP/textures/flipbook_textures.json",
                    explanation = "Quadros e frametime de .png.mcmeta serão convertidos em flipbooks nativos do Bedrock.",
                )
            )
        }

        // 2. 3D Models (Block/Item JSON + GeckoLib/Blockbench .geo.json + .animation.json)
        if (catalog.models.isNotEmpty() || catalog.geoModels.isNotEmpty()) {
            val blockOrItemModels = catalog.models.filter { "/models/block/" in it || "/models/item/" in it }
            val hasComplexElements = catalog.geoModels.isNotEmpty() || blockOrItemModels.any { path ->
                runCatching {
                    val json = JSONObject(File(rootDir, path).readText())
                    json.has("elements")
                }.getOrDefault(false)
            }
            val totalModelCount = catalog.models.size + catalog.geoModels.size
            features.add(
                AnalyzedFeature(
                    id = "assets_models",
                    name = "Modelos 3D e Animações ($totalModelCount modelos, ${catalog.animationFiles.size} animações)",
                    category = FeatureCategory.MODEL_3D,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = catalog.geoModels.firstOrNull() ?: "assets/$modId/models/",
                    bedrockTarget = "RP/models/ (*.geo.json), animations/*.animation.json & blockstates",
                    explanation = if (catalog.geoModels.isNotEmpty()) {
                        "Geometrias GeckoLib/Blockbench (.geo.json), animações (.animation.json) e modelos Java com herança parent/UVs são normalizados para Bedrock."
                    } else if (hasComplexElements) {
                        "Elementos 3D (cubos, rotações, UVs por face e herança parent) serão convertidos em geometria Bedrock minecraft:geometry v1.12.0."
                    } else {
                        "Modelos parent/generated serão vinculados a ícones de item e variantes de bloco Bedrock."
                    },
                )
            )
        }

        // 3. Sounds & Languages
        if (catalog.sounds.isNotEmpty() || catalog.soundDefinitionsJson != null) {
            features.add(
                AnalyzedFeature(
                    id = "assets_sounds",
                    name = "Áudio e eventos sonoros (${catalog.sounds.size} arquivos)",
                    category = FeatureCategory.SOUND,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = catalog.soundDefinitionsJson ?: "assets/$modId/sounds/",
                    bedrockTarget = "RP/sounds/sound_definitions.json + RP/sounds/",
                    explanation = "Arquivos .ogg e eventos sonoros são convertidos para sound_definitions.json do Bedrock.",
                )
            )
        }
        if (catalog.langFiles.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "assets_lang",
                    name = "Arquivos de idioma (${catalog.langFiles.size})",
                    category = FeatureCategory.LANGUAGE,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = catalog.langFiles.first(),
                    bedrockTarget = "RP/texts/en_US.lang & pt_BR.lang",
                    explanation = "Chaves de tradução JSON Java serão traduzidas para o formato .lang do Bedrock.",
                )
            )
        }

        // 4. Recipes & Loot tables
        if (catalog.recipes.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "data_recipes",
                    name = "Receitas de fabricação (${catalog.recipes.size})",
                    category = FeatureCategory.RECIPE,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = "data/$modId/recipes/",
                    bedrockTarget = "BP/recipes/*.json",
                    explanation = "Receitas shaped, shapeless, furnace e smithing são convertidas com tradução de tags Forge/Fabric para Bedrock.",
                )
            )
        }
        if (catalog.lootTables.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "data_loot",
                    name = "Tabelas de Loot (${catalog.lootTables.size})",
                    category = FeatureCategory.LOOT_TABLE,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = "data/$modId/loot_tables/",
                    bedrockTarget = "BP/loot_tables/*.json",
                    explanation = "Drops de blocos e entidades são convertidos para o formato de pools/entries do Bedrock.",
                )
            )
        }

        // 4b. OptiFine/EMF Custom Entity Models (.jem/.jpm) — Fresh Animations etc.
        val cemJemFiles = catalog.cemModels.filter { it.lowercase().endsWith(".jem") }
        if (cemJemFiles.isNotEmpty()) {
            // Real coverage: of ~189 .jem in Fresh Animations only ~75
            // are adult entities; babies convert as alternative geometry
            // (query.is_baby), layers/non-entity models do not apply.
            val coverage = CemEntityConverter.coverageOf(
                cemJemFiles.map { CemEntityConverter.entityNameFromJemPath(it) }
            )
            val leftOut = buildList {
                if (coverage.variants.isNotEmpty()) {
                    add("camadas/variantes: " + coverage.variants.joinToString(", "))
                }
                if (coverage.notApplicable.isNotEmpty()) {
                    add("não aplicáveis ao Bedrock: " + coverage.notApplicable.joinToString(", "))
                }
                if (coverage.unknown.isNotEmpty()) {
                    add("sem mapeamento: " + coverage.unknown.joinToString(", "))
                }
            }
            features.add(
                AnalyzedFeature(
                    id = "assets_cem_animations",
                    name = "Animações de entidades CEM/EMF (${cemJemFiles.size} modelos .jem)",
                    category = FeatureCategory.ENTITY_MOB,
                    status = if (coverage.unknown.isEmpty())
                        ConvertibilityStatus.CONVERTIBLE
                    else ConvertibilityStatus.PARTIALLY_CONVERTIBLE,
                    sourcePath = cemJemFiles.first(),
                    bedrockTarget = "RP/models/entity/*.geo.json + RP/animations/*.animation.json + RP/entity/*.entity.json",
                    explanation = "Cobertura: " + coverage.summaryText() +
                        " Modelos .jem/.jpm e expressões EMF viram geometria, animações Molang e client_entity vanilla; filhotes entram como geometria alternativa (query.is_baby). Expressões sem equivalente são aproximadas e relatadas.",
                    alternativeSuggestion = if (leftOut.isEmpty()) null else
                        "Fora da conversão — " + leftOut.joinToString("; ") + ".",
                )
            )
        }

        // 5. Inspect Java Bytecode Classes & Infer Mod Items/Blocks/Systems
        val itemNamesFromModels = catalog.models
            .filter { "/models/item/" in it }
            .map { File(it).nameWithoutExtension }
            .distinct()
        val blockNamesFromModels = (catalog.blockstates.map { File(it).nameWithoutExtension } +
            catalog.models.filter { "/models/block/" in it }.map { File(it).nameWithoutExtension })
            .distinct()

        val toolClasses = classes.filter { it.inferredRole == "TOOL_WEAPON" }
        val armorClasses = classes.filter { it.inferredRole == "ARMOR" }
        val cropClasses = classes.filter { it.inferredRole == "CROP_BLOCK" }
        val entityClasses = classes.filter { it.inferredRole == "ENTITY_MOB" }
        val machineClasses = classes.filter { it.inferredRole == "MACHINE_BLOCK_ENTITY" }
        val effectClasses = classes.filter { it.inferredRole == "STATUS_EFFECT" || it.inferredRole == "ENCHANTMENT" }
        val blockClasses = classes.filter { it.inferredRole == "BLOCK" }
        val itemClasses = classes.filter { it.inferredRole == "ITEM" }
        val guiClasses = classes.filter { it.inferredRole == "GUI_MENU" }
        val rendererClasses = classes.filter { it.inferredRole == "RENDERER" }
        val mixinClasses = classes.filter { it.inferredRole == "MIXIN" }
        val networkClasses = classes.filter { it.inferredRole == "NETWORK_PACKET" }

        val detectedItemCount = maxOf(itemNamesFromModels.size, itemClasses.size)
        if (detectedItemCount > 0) {
            features.add(
                AnalyzedFeature(
                    id = "gameplay_items",
                    name = "Itens personalizados (~$detectedItemCount detectados)",
                    category = FeatureCategory.ITEM,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = itemClasses.firstOrNull()?.className ?: "assets/$modId/models/item/",
                    bedrockTarget = "BP/items/*.json + RP/textures/item_texture.json",
                    explanation = "Itens padrão, alimentos e consumíveis convertidos com componentes Bedrock (max_stack_size, food, icon).",
                )
            )
        }

        if (toolClasses.isNotEmpty() || itemNamesFromModels.any {
                it.endsWith("_sword") || it.endsWith("_pickaxe") || it.endsWith("_axe") || it.endsWith("_shovel") || it.endsWith("_hoe")
            }
        ) {
            features.add(
                AnalyzedFeature(
                    id = "gameplay_tools",
                    name = "Ferramentas, armas e sistema de mineração (${maxOf(1, toolClasses.size)} classes)",
                    category = FeatureCategory.TOOL_WEAPON,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = toolClasses.firstOrNull()?.className ?: "assets/$modId/models/item/",
                    bedrockTarget = "BP/items/*.json (minecraft:digger, damage, durability) + Script API",
                    explanation = "Durabilidade, dano, velocidade de mineração e habilidades especiais mapeadas para Bedrock JSON + Script API.",
                    requiresScriptApi = true,
                )
            )
        }

        if (armorClasses.isNotEmpty() || itemNamesFromModels.any {
                it.endsWith("_helmet") || it.endsWith("_chestplate") || it.endsWith("_leggings") || it.endsWith("_boots")
            }
        ) {
            features.add(
                AnalyzedFeature(
                    id = "gameplay_armor",
                    name = "Conjuntos de armadura (${maxOf(1, armorClasses.size)} classes)",
                    category = FeatureCategory.ARMOR,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = armorClasses.firstOrNull()?.className ?: "assets/$modId/textures/models/armor/",
                    bedrockTarget = "BP/items/*.json (wearable + armor) + RP/attachables/",
                    explanation = "Peças de armadura equipáveis e attachables visuais convertidos para slots Bedrock.",
                )
            )
        }

        val detectedBlockCount = maxOf(blockNamesFromModels.size, blockClasses.size)
        if (detectedBlockCount > 0) {
            features.add(
                AnalyzedFeature(
                    id = "gameplay_blocks",
                    name = "Blocos personalizados (~$detectedBlockCount detectados)",
                    category = FeatureCategory.BLOCK,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = blockClasses.firstOrNull()?.className ?: "assets/$modId/blockstates/",
                    bedrockTarget = "BP/blocks/*.json + RP/blocks.json",
                    explanation = "Blocos com dureza, resistência a explosões, emissão de luz e geometria Bedrock.",
                )
            )
        }

        if (cropClasses.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "gameplay_crops",
                    name = "Sistema de agricultura e cultivos (${cropClasses.size} classes)",
                    category = FeatureCategory.CROP_FARMING,
                    status = ConvertibilityStatus.PARTIALLY_CONVERTIBLE,
                    sourcePath = cropClasses.first().className,
                    bedrockTarget = "BP/blocks/*.json (permutations/states) + BP/scripts/main.js",
                    explanation = "Estágios de crescimento convertidos via block states e ticks aleatórios reconstruídos via Script API.",
                    alternativeSuggestion = "Crescimento em estágios e uso de farinha de osso via evento onPlayerInteract.",
                    requiresScriptApi = true,
                    requiresAiReconstruction = true,
                )
            )
        }

        if (entityClasses.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "gameplay_entities",
                    name = "Entidades e mobs personalizados (${entityClasses.size} classes)",
                    category = FeatureCategory.ENTITY_MOB,
                    status = ConvertibilityStatus.PARTIALLY_CONVERTIBLE,
                    sourcePath = entityClasses.first().className,
                    bedrockTarget = "BP/entities/*.json + RP/entity/*.entity.json + RP/models/entity/*.geo.json",
                    explanation = "Comportamentos de IA Java (Goals) serão reconstruídos com Entity Components e Behavior Priorities do Bedrock.",
                    alternativeSuggestion = "IA de combate, patrulha e drops adaptados via componentes nativos e IA.",
                    requiresScriptApi = true,
                    requiresAiReconstruction = true,
                )
            )
        }

        if (effectClasses.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "gameplay_effects",
                    name = "Efeitos e habilidades especiais (${effectClasses.size} classes)",
                    category = FeatureCategory.EFFECT_ABILITY,
                    status = ConvertibilityStatus.PARTIALLY_CONVERTIBLE,
                    sourcePath = effectClasses.first().className,
                    bedrockTarget = "BP/scripts/main.js (@minecraft/server addEffect / events)",
                    explanation = "Bedrock não suporta registro de novos IDs nativos de Potion/Enchantment via JSON; efeitos são simulados por Script API.",
                    alternativeSuggestion = "Aplicação dinâmica de efeitos combinados e eventos de dano/interação via Script API.",
                    requiresScriptApi = true,
                    requiresAiReconstruction = true,
                )
            )
        }

        if (machineClasses.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "gameplay_machines",
                    name = "Máquinas, energia e BlockEntities (${machineClasses.size} classes)",
                    category = FeatureCategory.MACHINE_MECHANISM,
                    status = ConvertibilityStatus.PARTIALLY_CONVERTIBLE,
                    sourcePath = machineClasses.first().className,
                    bedrockTarget = "BP/blocks/*.json + BP/scripts/main.js (system.runInterval & propriedades dinâmicas)",
                    explanation = "Sistemas Forge Energy / TileEntity exigem reconstrução com Script API e propriedades dinâmicas de bloco/mundo.",
                    alternativeSuggestion = "Processamento periódico com barra de status via ActionBar/Form UI e armazenamento em DynamicProperties.",
                    requiresScriptApi = true,
                    requiresAiReconstruction = true,
                )
            )
        }

        if (catalog.structures.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "data_structures",
                    name = "Estruturas NBT (${catalog.structures.size} arquivos)",
                    category = FeatureCategory.STRUCTURE,
                    status = ConvertibilityStatus.CONVERTIBLE,
                    sourcePath = catalog.structures.first(),
                    bedrockTarget = "BP/structures/$modId/*.mcstructure",
                    explanation = "Estruturas .nbt (Big-Endian Gzip) são convertidas diretamente para o formato binário .mcstructure (Little-Endian) do Bedrock com tradução de paleta de blocos.",
                )
            )
        }

        if (catalog.functions.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "data_functions",
                    name = "Funções Datapack (${catalog.functions.size} .mcfunction)",
                    category = FeatureCategory.EFFECT_ABILITY,
                    status = ConvertibilityStatus.PARTIALLY_CONVERTIBLE,
                    sourcePath = catalog.functions.first(),
                    bedrockTarget = "BP/functions/*.mcfunction",
                    explanation = "Comandos .mcfunction são migrados com tradução de IDs Java para Bedrock; comandos exclusivos Java com seletores NBT complexos são comentados para revisão.",
                )
            )
        }

        if (guiClasses.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "client_gui",
                    name = "Interfaces gráficas / Menus Java (${guiClasses.size} classes)",
                    category = FeatureCategory.GUI_RENDERING,
                    status = ConvertibilityStatus.PARTIALLY_CONVERTIBLE,
                    sourcePath = guiClasses.first().className,
                    bedrockTarget = "@minecraft/server-ui (ActionFormData / ModalFormData)",
                    explanation = "Menus customizados de inventário (AbstractContainerMenu/Screen) não possuem equivalente 1:1 no Bedrock.",
                    alternativeSuggestion = "Reconstruir painéis de configuração com ActionFormData / ModalFormData do @minecraft/server-ui.",
                    requiresScriptApi = true,
                    requiresAiReconstruction = true,
                )
            )
        }

        if (rendererClasses.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "client_renderers",
                    name = "Renderizadores OpenGL / Shaders customizados (${rendererClasses.size} classes)",
                    category = FeatureCategory.GUI_RENDERING,
                    status = ConvertibilityStatus.INCOMPATIBLE,
                    sourcePath = rendererClasses.first().className,
                    bedrockTarget = "Sem equivalente direto no Bedrock",
                    explanation = "Renderização Java LWJGL/OpenGL, BakedModels programáticos e shaders de cliente não podem ser executados na engine RenderDragon do Bedrock.",
                    alternativeSuggestion = "Substituir por geometria estática .geo.json e animation_controllers no Resource Pack.",
                )
            )
        }

        if (mixinClasses.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "core_mixins",
                    name = "SpongePowered Mixins / Bytecode hooks (${mixinClasses.size} classes)",
                    category = FeatureCategory.NETWORKING_MIXIN,
                    status = ConvertibilityStatus.INCOMPATIBLE,
                    sourcePath = mixinClasses.first().className,
                    bedrockTarget = "Incompatível com a arquitetura Bedrock",
                    explanation = "Mixins modificam classes internas da JVM do Minecraft Java em tempo de execução; o Bedrock não expõe o código-fonte do motor para injeção.",
                    alternativeSuggestion = "Reimplementar apenas comportamentos observáveis via eventos @minecraft/server.world.beforeEvents / afterEvents.",
                    requiresAiReconstruction = true,
                )
            )
        }

        if (networkClasses.isNotEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "core_networking",
                    name = "Pacotes de rede cliente-servidor (${networkClasses.size} classes)",
                    category = FeatureCategory.NETWORKING_MIXIN,
                    status = ConvertibilityStatus.INCOMPATIBLE,
                    sourcePath = networkClasses.first().className,
                    bedrockTarget = "Script API roda no servidor autoritativo",
                    explanation = "Canais de rede Java (FriendlyByteBuf/SimpleChannel) não existem no Bedrock; scripts executam diretamente no servidor do mundo.",
                    alternativeSuggestion = "Consolidar lógica no lado servidor usando @minecraft/server sem pacotes customizados.",
                )
            )
        }

        // Fallback if archive was very minimal
        if (features.isEmpty()) {
            features.add(
                AnalyzedFeature(
                    id = "empty_scan",
                    name = "Estrutura mínima de mod",
                    category = FeatureCategory.ITEM,
                    status = ConvertibilityStatus.INCOMPATIBLE,
                    sourcePath = "/",
                    bedrockTarget = "Nenhum componente padrão detectado",
                    explanation = "Não foram encontrados recursos padrão (assets/, data/ ou classes de bloco/item) convertíveis neste arquivo.",
                )
            )
        }

        return features
    }

    private fun computeCompatibility(features: List<AnalyzedFeature>): Pair<Int, CompatibilityRating> {
        if (features.isEmpty()) return 0 to CompatibilityRating.LOW
        val total = features.size.toDouble()
        val scoreSum = features.sumOf { feature ->
            when (feature.status) {
                ConvertibilityStatus.CONVERTIBLE -> 1.0
                ConvertibilityStatus.PARTIALLY_CONVERTIBLE -> 0.5
                ConvertibilityStatus.INCOMPATIBLE -> 0.0
            }
        }
        val percent = ((scoreSum / total) * 100.0).toInt().coerceIn(0, 100)
        val rating = when {
            percent >= 72 -> CompatibilityRating.HIGH
            percent >= 38 -> CompatibilityRating.PARTIAL
            else -> CompatibilityRating.LOW
        }
        return percent to rating
    }
}
