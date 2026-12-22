package com.example.engine.analyzer

import com.example.domain.model.ModDependency
import com.example.domain.model.ModLoader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ParsedModMetadata(
    val modId: String,
    val modName: String,
    val modVersion: String,
    val description: String,
    val authors: List<String>,
    val loader: ModLoader,
    val javaMinecraftVersion: String,
    val dependencies: List<ModDependency>,
    val iconRelativePath: String?,
)

object ModMetadataParser {

    fun parse(rootDir: File, fallbackFileName: String): ParsedModMetadata {
        val neoforgeToml = File(rootDir, "META-INF/neoforge.mods.toml")
        if (neoforgeToml.exists()) {
            return parseModsToml(neoforgeToml.readText(), ModLoader.NEOFORGE, rootDir, fallbackFileName)
        }

        val forgeToml = File(rootDir, "META-INF/mods.toml")
        if (forgeToml.exists()) {
            return parseModsToml(forgeToml.readText(), ModLoader.FORGE, rootDir, fallbackFileName)
        }

        val fabricJson = File(rootDir, "fabric.mod.json")
        if (fabricJson.exists()) {
            return parseFabricJson(fabricJson.readText(), ModLoader.FABRIC, rootDir, fallbackFileName)
        }

        val quiltJson = File(rootDir, "quilt.mod.json")
        if (quiltJson.exists()) {
            return parseQuiltJson(quiltJson.readText(), rootDir, fallbackFileName)
        }

        val mcmodInfo = File(rootDir, "mcmod.info")
        if (mcmodInfo.exists()) {
            return parseMcmodInfo(mcmodInfo.readText(), rootDir, fallbackFileName)
        }

        val packMcmeta = File(rootDir, "pack.mcmeta")
        if (packMcmeta.exists()) {
            val desc = runCatching {
                JSONObject(packMcmeta.readText()).optJSONObject("pack")?.optString("description").orEmpty()
            }.getOrDefault("")
            val inferredId = inferModIdFromFolders(rootDir, fallbackFileName)
            return ParsedModMetadata(
                modId = inferredId,
                modName = inferredId.replace('_', ' ').replaceFirstChar { it.uppercase() },
                modVersion = "1.0.0",
                description = desc.ifBlank { "Pacote / mod Java sem manifesto Forge ou Fabric explícito." },
                authors = emptyList(),
                loader = ModLoader.DATAPACK_ZIP,
                javaMinecraftVersion = "1.20+",
                dependencies = emptyList(),
                iconRelativePath = findFallbackIcon(rootDir, inferredId),
            )
        }

        val inferredId = inferModIdFromFolders(rootDir, fallbackFileName)
        return ParsedModMetadata(
            modId = inferredId,
            modName = fallbackFileName.substringBeforeLast('.').replace('_', ' ').replace('-', ' '),
            modVersion = "1.0.0",
            description = "Mod Java analisado por varredura de recursos e bytecode.",
            authors = emptyList(),
            loader = ModLoader.UNKNOWN,
            javaMinecraftVersion = "Desconhecida",
            dependencies = emptyList(),
            iconRelativePath = findFallbackIcon(rootDir, inferredId),
        )
    }

    private fun parseModsToml(
        content: String,
        defaultLoader: ModLoader,
        rootDir: File,
        fallbackFileName: String,
    ): ParsedModMetadata {
        val loaderRaw = extractTomlValue(content, "modLoader").orEmpty().lowercase()
        val loader = when {
            "neoforge" in content.lowercase() || defaultLoader == ModLoader.NEOFORGE -> ModLoader.NEOFORGE
            "javafml" in loaderRaw || defaultLoader == ModLoader.FORGE -> ModLoader.FORGE
            else -> defaultLoader
        }

        val modId = sanitizeModId(
            extractTomlValue(content, "modId") ?: inferModIdFromFolders(rootDir, fallbackFileName)
        )
        val displayName = extractTomlValue(content, "displayName") ?: modId.replaceFirstChar { it.uppercase() }
        val version = extractTomlValue(content, "version")
            ?.takeUnless { it.contains("\${") }
            ?: readManifestVersion(rootDir)
            ?: "1.0.0"
        val description = extractTomlMultilineOrSingle(content, "description").orEmpty()
        val authorsRaw = extractTomlValue(content, "authors").orEmpty()
        val authors = authorsRaw.split(',').map { it.trim() }.filter { it.isNotBlank() }
        val logoFile = extractTomlValue(content, "logoFile")?.takeIf { File(rootDir, it).exists() }
            ?: findFallbackIcon(rootDir, modId)

        val deps = parseTomlDependencies(content)
        val mcVersion = deps.firstOrNull { it.modId.equals("minecraft", ignoreCase = true) }?.versionRange
            ?: inferMcVersionFromManifest(rootDir)
            ?: "1.20.x"

        return ParsedModMetadata(
            modId = modId,
            modName = displayName,
            modVersion = version,
            description = description.ifBlank { "Mod ${loader.displayName} importado para análise." },
            authors = authors,
            loader = loader,
            javaMinecraftVersion = mcVersion,
            dependencies = deps,
            iconRelativePath = logoFile,
        )
    }

    private fun parseTomlDependencies(content: String): List<ModDependency> {
        val result = mutableListOf<ModDependency>()
        val blocks = content.split(Regex("\\[\\[dependencies\\.[^\\]]+\\]\\]"))
        if (blocks.size <= 1) return result
        for (i in 1 until blocks.size) {
            val block = blocks[i].substringBefore("\n[")
            val depId = extractTomlValue(block, "modId") ?: continue
            val versionRange = extractTomlValue(block, "versionRange") ?: "*"
            val mandatory = extractTomlValue(block, "mandatory")?.lowercase() != "false"
            val note = when (depId.lowercase()) {
                "minecraft" -> "Versão alvo do Minecraft Java"
                "forge", "neoforge" -> "API do Mod Loader (substituída por Bedrock JSON/Script API)"
                else -> if (mandatory) "Dependência externa do mod" else "Dependência opcional"
            }
            result.add(ModDependency(depId, versionRange, mandatory, note))
        }
        return result.distinctBy { it.modId.lowercase() }
    }

    private fun parseFabricJson(
        content: String,
        loader: ModLoader,
        rootDir: File,
        fallbackFileName: String,
    ): ParsedModMetadata {
        return runCatching {
            val json = JSONObject(content)
            val modId = sanitizeModId(json.optString("id").ifBlank { inferModIdFromFolders(rootDir, fallbackFileName) })
            val name = json.optString("name").ifBlank { modId }
            val version = json.optString("version").ifBlank { "1.0.0" }
            val description = json.optString("description").ifBlank { "Mod Fabric" }
            val authors = mutableListOf<String>()
            val authorsArr = json.optJSONArray("authors")
            if (authorsArr != null) {
                for (i in 0 until authorsArr.length()) {
                    val item = authorsArr.get(i)
                    when (item) {
                        is String -> authors.add(item)
                        is JSONObject -> item.optString("name").takeIf { it.isNotBlank() }?.let(authors::add)
                    }
                }
            }

            val deps = mutableListOf<ModDependency>()
            val dependsObj = json.optJSONObject("depends")
            dependsObj?.keys()?.forEach { key ->
                val ver = dependsObj.opt(key)?.toString() ?: "*"
                deps.add(
                    ModDependency(
                        modId = key,
                        versionRange = ver,
                        mandatory = true,
                        note = if (key == "fabric-api" || key == "fabricloader") {
                            "Framework Fabric (adaptado para Bedrock)"
                        } else {
                            "Dependência declarada em fabric.mod.json"
                        },
                    )
                )
            }
            val recommendsObj = json.optJSONObject("recommends")
            recommendsObj?.keys()?.forEach { key ->
                deps.add(
                    ModDependency(
                        modId = key,
                        versionRange = recommendsObj.opt(key)?.toString() ?: "*",
                        mandatory = false,
                        note = "Recomendado pelo mod",
                    )
                )
            }

            val mcVersion = dependsObj?.opt("minecraft")?.toString() ?: "1.20.x"
            val iconRel = json.optString("icon").takeIf { it.isNotBlank() && File(rootDir, it).exists() }
                ?: findFallbackIcon(rootDir, modId)

            ParsedModMetadata(
                modId = modId,
                modName = name,
                modVersion = version,
                description = description,
                authors = authors,
                loader = loader,
                javaMinecraftVersion = mcVersion,
                dependencies = deps,
                iconRelativePath = iconRel,
            )
        }.getOrElse {
            parseFallback(rootDir, fallbackFileName, loader)
        }
    }

    private fun parseQuiltJson(content: String, rootDir: File, fallbackFileName: String): ParsedModMetadata {
        return runCatching {
            val root = JSONObject(content)
            val qLoader = root.optJSONObject("quilt_loader") ?: return parseFabricJson(content, ModLoader.QUILT, rootDir, fallbackFileName)
            val meta = qLoader.optJSONObject("metadata") ?: JSONObject()
            val modId = sanitizeModId(qLoader.optString("id").ifBlank { inferModIdFromFolders(rootDir, fallbackFileName) })
            val name = meta.optString("name").ifBlank { modId }
            val version = qLoader.optString("version").ifBlank { "1.0.0" }
            val description = meta.optString("description").ifBlank { "Mod Quilt / Fabric" }
            val icon = meta.optString("icon").takeIf { it.isNotBlank() && File(rootDir, it).exists() }
                ?: findFallbackIcon(rootDir, modId)
            ParsedModMetadata(
                modId = modId,
                modName = name,
                modVersion = version,
                description = description,
                authors = emptyList(),
                loader = ModLoader.QUILT,
                javaMinecraftVersion = "1.20.x",
                dependencies = emptyList(),
                iconRelativePath = icon,
            )
        }.getOrElse {
            parseFallback(rootDir, fallbackFileName, ModLoader.QUILT)
        }
    }

    private fun parseMcmodInfo(content: String, rootDir: File, fallbackFileName: String): ParsedModMetadata {
        return runCatching {
            val arr = if (content.trim().startsWith("[")) {
                JSONArray(content)
            } else {
                JSONObject(content).optJSONArray("modList") ?: JSONArray()
            }
            val first = arr.optJSONObject(0) ?: return parseFallback(rootDir, fallbackFileName, ModLoader.FORGE)
            val modId = sanitizeModId(first.optString("modid").ifBlank { inferModIdFromFolders(rootDir, fallbackFileName) })
            val name = first.optString("name").ifBlank { modId }
            val version = first.optString("version").ifBlank { "1.0.0" }
            val mcVersion = first.optString("mcversion").ifBlank { "1.12.2" }
            val desc = first.optString("description").ifBlank { "Mod Forge legado (mcmod.info)" }
            val logo = first.optString("logoFile").takeIf { it.isNotBlank() && File(rootDir, it).exists() }
                ?: findFallbackIcon(rootDir, modId)
            ParsedModMetadata(
                modId = modId,
                modName = name,
                modVersion = version,
                description = desc,
                authors = emptyList(),
                loader = ModLoader.FORGE,
                javaMinecraftVersion = mcVersion,
                dependencies = emptyList(),
                iconRelativePath = logo,
            )
        }.getOrElse {
            parseFallback(rootDir, fallbackFileName, ModLoader.FORGE)
        }
    }

    private fun parseFallback(rootDir: File, fallbackFileName: String, loader: ModLoader): ParsedModMetadata {
        val modId = inferModIdFromFolders(rootDir, fallbackFileName)
        return ParsedModMetadata(
            modId = modId,
            modName = modId.replaceFirstChar { it.uppercase() },
            modVersion = "1.0.0",
            description = "Mod Java",
            authors = emptyList(),
            loader = loader,
            javaMinecraftVersion = "1.20.x",
            dependencies = emptyList(),
            iconRelativePath = findFallbackIcon(rootDir, modId),
        )
    }

    private fun extractTomlValue(toml: String, key: String): String? {
        val regex = Regex("""(?m)^\s*$key\s*=\s*["']([^"'\r\n]*)["']""")
        val quoted = regex.find(toml)?.groupValues?.getOrNull(1)
        if (quoted != null) return quoted
        val boolRegex = Regex("""(?m)^\s*$key\s*=\s*(true|false)\b""")
        return boolRegex.find(toml)?.groupValues?.getOrNull(1)
    }

    private fun extractTomlMultilineOrSingle(toml: String, key: String): String? {
        val multi = Regex("""(?s)^\s*$key\s*=\s*'''(.*?)'''|^\s*$key\s*=\s*\"\"\"(.*?)\"\"\"""").find(toml)
        if (multi != null) {
            return (multi.groupValues[1].ifBlank { multi.groupValues[2] }).trim()
        }
        return extractTomlValue(toml, key)
    }

    private fun readManifestVersion(rootDir: File): String? {
        val mf = File(rootDir, "META-INF/MANIFEST.MF")
        if (!mf.exists()) return null
        return mf.readLines().firstOrNull { it.startsWith("Implementation-Version:") }
            ?.substringAfter(":")?.trim()?.takeIf { it.isNotBlank() }
    }

    private fun inferMcVersionFromManifest(rootDir: File): String? {
        val packMcmeta = File(rootDir, "pack.mcmeta")
        if (!packMcmeta.exists()) return null
        return runCatching {
            val fmt = JSONObject(packMcmeta.readText()).optJSONObject("pack")?.optInt("pack_format", -1) ?: -1
            when {
                fmt >= 46 -> "1.21.4+"
                fmt >= 42 -> "1.21.2-1.21.3"
                fmt >= 32 -> "1.21.0-1.21.1"
                fmt >= 26 -> "1.20.5-1.20.6"
                fmt >= 22 -> "1.20.3-1.20.4"
                fmt == 18 -> "1.20.2"
                fmt >= 15 -> "1.20.0-1.20.1"
                fmt >= 12 -> "1.19.4"
                fmt >= 9 -> "1.19.x"
                fmt == 8 -> "1.18.x"
                fmt in 4..7 -> "1.13-1.17"
                else -> null
            }
        }.getOrNull()
    }

    private fun inferModIdFromFolders(rootDir: File, fallbackFileName: String): String {
        val assetNamespaces = File(rootDir, "assets").listFiles()
            ?.filter { it.isDirectory && it.name != "minecraft" }
            ?.map { it.name }
            .orEmpty()
        if (assetNamespaces.isNotEmpty()) return sanitizeModId(assetNamespaces.first())

        val dataNamespaces = File(rootDir, "data").listFiles()
            ?.filter { it.isDirectory && it.name != "minecraft" && it.name != "forge" && it.name != "c" && it.name != "neoforge" }
            ?.map { it.name }
            .orEmpty()
        if (dataNamespaces.isNotEmpty()) return sanitizeModId(dataNamespaces.first())

        return sanitizeModId(fallbackFileName.substringBeforeLast('.'))
    }

    private fun findFallbackIcon(rootDir: File, modId: String): String? {
        val candidates = listOf(
            "icon.png",
            "pack.png",
            "logo.png",
            "assets/$modId/icon.png",
            "assets/$modId/logo.png",
        )
        candidates.forEach { rel ->
            if (File(rootDir, rel).exists()) return rel
        }
        val itemTex = File(rootDir, "assets/$modId/textures/item").listFiles()
            ?.firstOrNull { it.isFile && it.extension.equals("png", ignoreCase = true) }
            ?: File(rootDir, "assets/$modId/textures/items").listFiles()
                ?.firstOrNull { it.isFile && it.extension.equals("png", ignoreCase = true) }
            ?: File(rootDir, "assets").listFiles()
                ?.firstOrNull { it.isDirectory && it.name != "minecraft" }
                ?.let { File(it, "textures/item").listFiles()?.firstOrNull { f -> f.extension.equals("png", true) } }
        return itemTex?.relativeTo(rootDir)?.path?.replace('\\', '/')
    }

    fun sanitizeModId(raw: String): String {
        val clean = raw.lowercase()
            .replace(Regex("[^a-z0-9_]"), "_")
            .trim('_')
        return clean.ifBlank { "converted_mod" }.take(32)
    }
}
