/*
 * This file is part of MonadBox - A customized edition of YumeBox.
 *
 * MonadBox is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (c) YumeLira 2025 - 2026
 * Copyright (c) MonadBox Contributors 2026 - Present
 *
 */

package com.github.nomadboxlab.monadbox.service.runtime.session

import android.content.Context
import com.github.nomadboxlab.monadbox.core.Clash
import com.github.nomadboxlab.monadbox.core.model.CompileRequest
import com.github.nomadboxlab.monadbox.core.model.CompileResult
import com.github.nomadboxlab.monadbox.core.model.ConfigurationOverride
import com.github.nomadboxlab.monadbox.core.model.ConfigurationOverrideRuleSanitizer
import com.github.nomadboxlab.monadbox.core.model.ProxyGroup
import com.github.nomadboxlab.monadbox.core.model.TunnelState
import com.github.nomadboxlab.monadbox.remote.RuntimeGatewayErrorCode
import com.github.nomadboxlab.monadbox.remote.RuntimeGatewayException
import com.github.nomadboxlab.monadbox.service.runtime.entity.Selection
import com.github.nomadboxlab.monadbox.service.runtime.records.SelectionDao
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

// Bump when native static runtime patching or app-provided config defaults change,
// so cached runtime.yaml files are rebuilt after an app update.
private const val RUNTIME_COMPILE_REVISION = 2

class CompiledConfigPipeline(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = true
    }

    fun resolveOverridePaths(profileUuid: String): List<String> {
        return resolveOverrideBundle(profileUuid, logger = null).paths
    }

    fun resolveOverridePaths(profileUuid: String, logger: ((String) -> Unit)?): List<String> {
        return resolveOverrideBundle(profileUuid, logger).paths
    }

    fun resolveOverrideBundle(profileUuid: String): ResolvedOverrideBundle {
        return resolveOverrideBundle(profileUuid, logger = null)
    }

    fun resolveOverrideBundle(
        profileUuid: String,
        logger: ((String) -> Unit)?,
    ): ResolvedOverrideBundle {
        val overridesDir = context.filesDir.resolve("overrides")
        val metadataFile = overridesDir.resolve("metadata.json")
        val metadata = loadMetadataIndex(overridesDir, metadataFile, logger)
        val metadataRaw = metadataFile.takeIf(File::exists)?.readText().orEmpty()

        val binding = metadata.profileChains[profileUuid]
        val systemPresetEnabled = binding?.enabled ?: false
        logger?.invoke(
            "override resolve: profile=$profileUuid metadataFile=${metadataFile.absolutePath} " +
                "exists=${metadataFile.exists()} size=${metadataRaw.length} sha=${metadataRaw.sha256Short()}"
        )
        logger?.invoke(
            "override resolve: profile=$profileUuid profileChain=" +
                (binding?.let { json.encodeToString(ProfileChainPayload.serializer(), it) }
                    ?: "<none>")
        )

        val userOverridePaths = mutableListOf<String>()
        binding?.overrideIds.orEmpty().filterNot(::isReservedOverrideId).forEach { overrideId ->
            val file = resolveUserOverrideFile(overridesDir, overrideId, logger)
            if (file == null) {
                error("Override config not found for profile=$profileUuid id=$overrideId")
            }
            logger?.invoke(describeOverrideFile(file, overrideId))
            userOverridePaths += file.absolutePath
        }

        val systemPresetOverridePath =
            if (systemPresetEnabled) {
                resolveSystemPresetOverrideFile(overridesDir)
                    ?.also { file ->
                        sanitizeOverrideFile(file, SYSTEM_OVERRIDE_FILE_ID, logger)
                        logger?.invoke(describeOverrideFile(file, SYSTEM_OVERRIDE_FILE_ID))
                    }
                    ?.absolutePath
            } else {
                null
            }

        val runtimeInternalOverridePath =
            resolveRuntimeInternalOverrideFile(overridesDir, profileUuid)
                ?.also { file ->
                    sanitizeOverrideFile(file, "__runtime__", logger)
                    logger?.invoke(describeOverrideFile(file, "__runtime__"))
                }
                ?.absolutePath

        val paths = mutableListOf<String>()
        systemPresetOverridePath?.let(paths::add)
        paths += userOverridePaths
        runtimeInternalOverridePath?.let(paths::add)

        logger?.invoke(
            "override resolve: profile=$profileUuid resolved=${paths.size} " +
                paths.joinToString(prefix = "[", postfix = "]")
        )

        return ResolvedOverrideBundle(
            profileUuid = profileUuid,
            userOverridePaths = userOverridePaths,
            systemPresetOverridePath = systemPresetOverridePath,
            runtimeInternalOverridePath = runtimeInternalOverridePath,
            paths = paths,
        )
    }

    /**
     * Ensures that persisted proxy group selections are injected into the runtime internal override
     * file before config compilation. This eliminates the visual flash where the home page briefly
     * shows the config default node before SelectionRestoreExecutor's async patch takes effect.
     *
     * For each proxy group with a persisted selection, the proxies list in the override is
     * reordered so the selected node appears first, making it the default when mihomo starts.
     *
     * This method is idempotent: if no selections exist or no changes are needed, the override file
     * is left untouched.
     */
    @OptIn(ExperimentalSerializationApi::class)
    fun ensureSelectionOverrideFile(profileUuid: String, profileDir: String) {
        val uuid = runCatching { UUID.fromString(profileUuid) }.getOrNull() ?: return
        val selections = SelectionDao.querySelections(uuid)
        val overridesDir = context.filesDir.resolve("overrides")
        val configsDir = overridesDir.resolve("configs")
        val file = configsDir.resolve("${INTERNAL_RUNTIME_PREFIX}-profile-$profileUuid.json")
        val fingerprintFile =
            configsDir.resolve("${INTERNAL_RUNTIME_PREFIX}-profile-$profileUuid.fingerprint")
        configsDir.mkdirs()

        // Load the existing internal runtime override so app-managed settings
        // (tunnel mode, ports, etc.) are preserved when the proxy-groups list
        // is injected or refreshed below.
        val existing = readInternalOverrideFile(file)

        if (selections.isEmpty()) {
            // No selections — only drop a stale proxy-groups injection. Other
            // fields written by the app must survive so the selected tunnel
            // mode is still applied at compile time.
            writeInternalOverrideOrDelete(file, existing.withoutProxyGroups())
            fingerprintFile.delete()
            return
        }

        val profileDirFile = File(profileDir)
        val configFile = profileDirFile.resolve("config.yaml")
        if (!configFile.exists()) return

        val configBytes = configFile.readBytes()
        val selectionFingerprint = selectionFingerprint(configBytes, selections)
        if (fingerprintFile.isFile && fingerprintFile.readText().trim() == selectionFingerprint) {
            // Selection injection is already in sync; leave the file untouched
            // so the tunnel mode and other settings are preserved.
            return
        }

        val configYaml = configBytes.toString(Charsets.UTF_8)
        val compiled = Clash.inspectCompiledConfig(configYaml) ?: return
        val proxyGroups = compiled.proxyGroups ?: return
        if (proxyGroups.isEmpty()) {
            writeInternalOverrideOrDelete(file, existing.withoutProxyGroups())
            fingerprintFile.writeText(selectionFingerprint)
            return
        }

        val selectionsByGroup = selections.associateBy { it.proxy }

        var hasChanges = false
        val updatedGroups =
            proxyGroups.map { groupDef ->
                val groupName = groupDef["name"]?.jsonPrimitive?.content ?: return@map groupDef
                val selection = selectionsByGroup[groupName] ?: return@map groupDef

                val targetNode = selection.selected.trim()
                if (targetNode.isEmpty()) return@map groupDef

                val proxies = groupDef["proxies"]?.jsonArray ?: return@map groupDef
                if (proxies.size < 2) return@map groupDef

                // Already correct — selected node is first proxy (the default)
                val firstProxy = proxies.firstOrNull()?.jsonPrimitive?.content
                if (firstProxy == targetNode) return@map groupDef

                // Reorder: selected node first, rest maintain their relative order
                val selected = proxies.filter { e -> e.jsonPrimitive.content == targetNode }
                val rest = proxies.filter { e -> e.jsonPrimitive.content != targetNode }
                val reordered = buildJsonArray {
                    addAll(selected)
                    addAll(rest)
                }

                hasChanges = true
                groupDef.toMutableMap().apply { put("proxies", reordered) }
            }

        // Only the proxy-groups key is replaced; the tunnel mode and any other
        // app-managed settings in the internal override are preserved.
        val merged =
            if (hasChanges) {
                existing.withProxyGroups(JsonArray(updatedGroups.map { JsonObject(it) }))
            } else {
                existing.withoutProxyGroups()
            }
        writeInternalOverrideOrDelete(file, merged)
        fingerprintFile.writeText(selectionFingerprint)
    }

    private fun readInternalOverrideFile(file: File): JsonObject {
        if (!file.exists()) return JsonObject(emptyMap())
        val raw = file.readText().takeIf(String::isNotBlank) ?: return JsonObject(emptyMap())
        return (runCatching { json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)
            ?: JsonObject(emptyMap())
    }

    private fun JsonObject.withoutProxyGroups(): JsonObject {
        if (!containsKey("proxy-groups")) return this
        return JsonObject(toMutableMap().apply { remove("proxy-groups") })
    }

    private fun JsonObject.withProxyGroups(groups: JsonArray): JsonObject {
        return JsonObject(toMutableMap().apply { put("proxy-groups", groups) })
    }

    private fun writeInternalOverrideOrDelete(file: File, content: JsonObject) {
        if (content.isEmpty()) {
            file.delete()
        } else {
            file.writeText(json.encodeToString(JsonElement.serializer(), content))
        }
    }

    private fun selectionFingerprint(configBytes: ByteArray, selections: List<Selection>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val separator = byteArrayOf(0)
        digest.update(configBytes)
        selections
            .asSequence()
            .sortedBy { it.proxy }
            .forEach { selection ->
                digest.update(selection.proxy.toByteArray(Charsets.UTF_8))
                digest.update(separator)
                digest.update(selection.selected.toByteArray(Charsets.UTF_8))
                digest.update(separator)
            }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Fingerprint of every input that contributes to runtime.yaml.
     *
     * Keep this in the pipeline so preview precompilation and the real start path make exactly the
     * same cache decision. A preview must never be able to mark a stale runtime.yaml as current.
     */
    fun runtimeInputFingerprint(spec: RuntimeSpec): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("runtime-compile-rev-$RUNTIME_COMPILE_REVISION".toByteArray())
        digest.update(spec.profileUuid.toByteArray())
        digest.update(File(spec.profileDir).resolve("config.yaml").readBytes())
        spec.overridePaths.forEach { path ->
            digest.update(path.toByteArray())
            digest.update(File(path).readBytes())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun applyOverrideToRuntimeFile(spec: RuntimeSpec): String =
        withContext(Dispatchers.Default) {
            val request = buildRequest(spec)
            val result = Clash.compileToFile(request)
            if (!result.success) {
                throw RuntimeGatewayException(
                    code = RuntimeGatewayErrorCode.RUNTIME_CONFIG_COMPILE_FAILED,
                    message =
                        result.error?.takeIf { it.isNotBlank() }
                            ?: "apply override to runtime config failed",
                )
            }
            result.fingerprint
        }

    suspend fun previewGroups(spec: RuntimeSpec, excludeNotSelectable: Boolean): List<ProxyGroup> =
        withContext(Dispatchers.Default) {
            // The home/proxy preview is already on the user's normal entry
            // path. Reuse its compilation as the startup artifact so a later
            // VPN tap does not have to merge the same YAML again. This only
            // writes the derived runtime.yaml; it does not load the core or
            // start a listener/tunnel.
            ensureSelectionOverrideFile(spec.profileUuid, spec.profileDir)
            val preparedSpec = spec.copy(overridePaths = resolveOverridePaths(spec.profileUuid))
            val inputFingerprint = runtimeInputFingerprint(preparedSpec)
            val runtimeFile = File(preparedSpec.runtimeConfigPath)
            val fingerprintFile = File("${preparedSpec.runtimeConfigPath}.fingerprint")
            val cachedYaml =
                if (
                    runtimeFile.isFile &&
                        fingerprintFile.isFile &&
                        fingerprintFile.readText().trim() == inputFingerprint
                ) {
                    runCatching { runtimeFile.readText() }.getOrNull()
                } else {
                    null
                }
            val finalYaml =
                cachedYaml?.takeIf(String::isNotBlank)
                    ?: run {
                        val result = Clash.compileToFile(buildRequest(preparedSpec))
                        if (!result.success || result.finalYaml.isBlank()) {
                            return@withContext emptyList()
                        }
                        // The native compiler writes runtime.yaml atomically;
                        // publish the sidecar only after that succeeds.
                        fingerprintFile.writeText(inputFingerprint)
                        result.finalYaml
                    }
            Clash.inspectCompiledGroups(
                finalYaml,
                File(preparedSpec.profileDir),
                excludeNotSelectable,
            )
        }

    suspend fun previewConfig(
        profileUuid: String,
        profileDir: File,
        overridePaths: List<String> = resolveOverrideBundle(profileUuid).paths,
    ): ConfigurationOverride =
        withContext(Dispatchers.Default) {
            val request =
                CompileRequest(
                    profileUuid = profileUuid,
                    profileDir = profileDir.absolutePath,
                    profilePath = profileDir.resolve("config.yaml").absolutePath,
                    overridePaths = overridePaths,
                    outputPath = profileDir.resolve("runtime.yaml").absolutePath,
                )
            val result = Clash.compilePreview(request)
            if (!result.success) {
                throw RuntimeGatewayException(
                    code = RuntimeGatewayErrorCode.RUNTIME_CONFIG_PREVIEW_FAILED,
                    message = result.error?.takeIf { it.isNotBlank() } ?: "override preview failed",
                )
            }
            Clash.inspectCompiledConfig(result.finalYaml) ?: ConfigurationOverride()
        }

    /**
     * Fast stopped-runtime preview: renders the groups declared in the source config.yaml with a
     * generic YAML parse instead of a full mihomo compile + typed parse. Used while the VPN is off
     * so routing-mode switches reflect instantly. GLOBAL is prepended when the persisted routing
     * mode is Global.
     */
    suspend fun sourceGroups(spec: RuntimeSpec, excludeNotSelectable: Boolean): List<ProxyGroup> =
        withContext(Dispatchers.Default) {
            val profileDir = File(spec.profileDir)
            val configFile = profileDir.resolve("config.yaml")
            if (!configFile.isFile) {
                return@withContext emptyList()
            }
            val includeGlobal = configuredRoutingMode(spec.profileUuid) == TunnelState.Mode.Global
            Clash.inspectSourceGroups(
                configFile.readText(),
                profileDir,
                excludeNotSelectable,
                includeGlobal,
            )
        }

    private fun configuredRoutingMode(profileUuid: String): TunnelState.Mode {
        val overridesDir = context.filesDir.resolve("overrides")
        val file =
            overridesDir.resolve("configs/${INTERNAL_RUNTIME_PREFIX}-profile-$profileUuid.json")
        val raw =
            runCatching { readInternalOverrideFile(file)["mode"]?.jsonPrimitive?.content }
                .getOrNull()
        return when (raw) {
            "global" -> TunnelState.Mode.Global
            "rule" -> TunnelState.Mode.Rule
            else -> TunnelState.Mode.Rule
        }
    }

    suspend fun previewOverride(spec: RuntimeSpec): CompileResult =
        withContext(Dispatchers.Default) {
            val result = Clash.compilePreview(buildRequest(spec))
            if (!result.success) {
                throw RuntimeGatewayException(
                    code = RuntimeGatewayErrorCode.RUNTIME_CONFIG_PREVIEW_FAILED,
                    message = result.error?.takeIf { it.isNotBlank() } ?: "override preview failed",
                )
            }
            result
        }

    private fun buildRequest(spec: RuntimeSpec): CompileRequest {
        val profileDir = File(spec.profileDir)
        return CompileRequest(
            profileUuid = spec.profileUuid,
            profileDir = profileDir.absolutePath,
            profilePath = profileDir.resolve("config.yaml").absolutePath,
            overridePaths = spec.overridePaths,
            outputPath =
                spec.runtimeConfigPath.ifBlank { profileDir.resolve("runtime.yaml").absolutePath },
        )
    }

    private fun loadMetadataIndex(
        overridesDir: File,
        metadataFile: File,
        logger: ((String) -> Unit)?,
    ): MetadataIndexPayload {
        val metadataRaw = metadataFile.takeIf(File::exists)?.readText().orEmpty()
        val metadata =
            if (metadataFile.exists()) {
                runCatching {
                        json.decodeFromString(MetadataIndexPayload.serializer(), metadataRaw)
                    }
                    .getOrElse {
                        logger?.invoke(
                            "override resolve: metadata decode failed path=${metadataFile.absolutePath} " +
                                "size=${metadataRaw.length} sha=${metadataRaw.sha256Short()}"
                        )
                        MetadataIndexPayload()
                    }
            } else {
                MetadataIndexPayload()
            }
        val sanitized = sanitizeMetadataIndex(metadata, overridesDir)
        if (sanitized != metadata || metadataRaw.contains("\"enableSystemPreset\"")) {
            overridesDir.mkdirs()
            metadataFile.writeText(
                json.encodeToString(MetadataIndexPayload.serializer(), sanitized)
            )
            logger?.invoke(
                "override resolve: metadata normalized path=${metadataFile.absolutePath}"
            )
        }
        return sanitized
    }

    private fun sanitizeMetadataIndex(
        metadata: MetadataIndexPayload,
        overridesDir: File,
    ): MetadataIndexPayload {
        val validConfigIds =
            metadata.configs.keys.filterTo(linkedSetOf()) { overrideId ->
                isInternalRuntimeId(overrideId) ||
                    overridesDir.resolve("configs/$overrideId.json").exists()
            }
        val sanitizedConfigs = JsonObject(metadata.configs.filterKeys(validConfigIds::contains))
        val validUserOverrideIds = validConfigIds.filterNot(::isReservedOverrideId).toSet()
        return metadata.copy(
            configs = sanitizedConfigs,
            profileChains =
                metadata.profileChains.mapValues { (_, binding) ->
                    binding.copy(
                        overrideIds = binding.overrideIds.filter(validUserOverrideIds::contains)
                    )
                },
        )
    }

    private fun resolveUserOverrideFile(
        overridesDir: File,
        overrideId: String,
        logger: ((String) -> Unit)?,
    ): File? {
        val configFile = overridesDir.resolve("configs/$overrideId.json")
        return configFile.takeIf(File::exists)?.also {
            sanitizeOverrideFile(it, overrideId, logger)
        }
    }

    private fun resolveRuntimeInternalOverrideFile(overridesDir: File, profileUuid: String): File? {
        val file =
            overridesDir.resolve("configs/${INTERNAL_RUNTIME_PREFIX}-profile-$profileUuid.json")
        if (!file.exists()) return null
        if (file.readText().isBlank()) return null
        return file
    }

    private fun resolveSystemPresetOverrideFile(overridesDir: File): File? {
        val content =
            runCatching {
                    context.assets.open(SYSTEM_OVERRIDE_ASSET_NAME).bufferedReader().use {
                        it.readText()
                    }
                }
                .getOrNull() ?: return null
        if (content.isBlank()) return null

        val file = overridesDir.resolve("internal/$SYSTEM_OVERRIDE_FILE_NAME")
        file.parentFile?.mkdirs()
        if (!file.exists() || file.readText() != content) {
            file.writeText(content)
        }
        return file
    }

    private fun sanitizeOverrideFile(file: File, overrideId: String, logger: ((String) -> Unit)?) {
        val raw = file.takeIf(File::exists)?.readText().orEmpty()
        if (raw.isBlank()) return

        val decoded =
            runCatching { json.decodeFromString(ConfigurationOverride.serializer(), raw) }
                .getOrNull() ?: return

        val sanitized = ConfigurationOverrideRuleSanitizer.sanitize(decoded)
        if (sanitized == decoded) return

        file.writeText(encodeOverrideContent(sanitized))
        logger?.invoke("override resolve: sanitized id=$overrideId path=${file.absolutePath}")
    }

    private fun encodeOverrideContent(config: ConfigurationOverride): String {
        val element = json.encodeToJsonElement(ConfigurationOverride.serializer(), config)
        val cleaned = pruneJson(element) ?: JsonObject(emptyMap())
        return json.encodeToString(JsonElement.serializer(), cleaned)
    }

    private fun pruneJson(element: JsonElement): JsonElement? {
        return when (element) {
            JsonNull -> null
            is JsonObject -> {
                val cleaned =
                    element.entries
                        .mapNotNull { (key, value) -> pruneJson(value)?.let { key to it } }
                        .toMap()
                if (cleaned.isEmpty()) null else JsonObject(cleaned)
            }
            is JsonArray -> JsonArray(element.mapNotNull(::pruneJson))
            else -> element
        }
    }

    private fun isInternalRuntimeId(overrideId: String): Boolean {
        return overrideId.startsWith(INTERNAL_RUNTIME_PREFIX)
    }

    private fun isBuiltinPresetId(overrideId: String): Boolean {
        return overrideId.startsWith(SYSTEM_OVERRIDE_PREFIX)
    }

    private fun isReservedOverrideId(overrideId: String): Boolean {
        return isInternalRuntimeId(overrideId) || isBuiltinPresetId(overrideId)
    }

    private fun describeOverrideFile(file: File, overrideId: String): String {
        val content = file.takeIf(File::exists)?.readText().orEmpty()
        return buildString {
            append("override resolve: file id=")
            append(overrideId)
            append(" path=")
            append(file.absolutePath)
            append(" exists=")
            append(file.exists())
            append(" size=")
            append(content.length)
            append(" sha=")
            append(content.sha256Short())
            content
                .lineSequence()
                .map(String::trim)
                .firstOrNull { it.isNotEmpty() }
                ?.let {
                    append(" firstLine=")
                    append(it.take(160))
                }
        }
    }

    private fun String.sha256Short(): String {
        if (isBlank()) return "empty"
        val digest = MessageDigest.getInstance("SHA-256").digest(toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    data class ResolvedOverrideBundle(
        val profileUuid: String,
        val userOverridePaths: List<String>,
        val systemPresetOverridePath: String?,
        val runtimeInternalOverridePath: String?,
        val paths: List<String>,
    )

    @Serializable
    private data class MetadataIndexPayload(
        val configs: JsonObject = buildJsonObject {},
        val profileChains: Map<String, ProfileChainPayload> = emptyMap(),
    )

    @Serializable
    private data class ProfileChainPayload(
        val enabled: Boolean = true,
        val overrideIds: List<String> = emptyList(),
    )

    private companion object {
        const val INTERNAL_RUNTIME_PREFIX = "__runtime__"
        const val SYSTEM_OVERRIDE_PREFIX = "preset-"
        const val SYSTEM_OVERRIDE_FILE_ID = "__builtin__"
        const val SYSTEM_OVERRIDE_FILE_NAME = "builtin-override.json"
        const val SYSTEM_OVERRIDE_ASSET_NAME = "override.json"
    }
}
