package ai.celiaag.data.skills

import ai.celiaag.data.memory.AgentMemory
import ai.celiaag.data.preferences.AuthPreferences
import ai.celiaag.data.remote.AgyBridgeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

enum class SmartMode(val wire: String, val label: String, val detail: String) {
    AUTO("auto", "Auto", "Minimal Turn 1 · expands L0→L1→L2 skills on demand"),
    SAVER("saver", "Saver", "Compact memory, zero skill injection for maximum quota savings"),
    PRO("pro", "Pro", "Up to 3 L0–L2 playbooks + local UX script guidance");

    companion object {
        fun fromWire(raw: String?): SmartMode =
            entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

@Serializable
data class SkillEngineConfigDto(
    val mode: String = "auto",
    @SerialName("local_scripts") val localScripts: Boolean = true,
    @SerialName("disabled_skills") val disabledSkills: List<String> = emptyList()
)

@Serializable
data class SkillEngineStatsDto(
    @SerialName("turns_routed") val turnsRouted: Int = 0,
    @SerialName("raw_tokens_avoided") val rawTokensAvoided: Int = 0,
    @SerialName("injected_tokens") val injectedTokens: Int = 0,
    @SerialName("last_mode") val lastMode: String = "",
    @SerialName("last_intent") val lastIntent: String = "",
    @SerialName("last_skills") val lastSkills: List<String> = emptyList(),
    @SerialName("last_saved_tokens") val lastSavedTokens: Int = 0,
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class SkillTierSummaryDto(
    val tier: Int = 0,
    val label: String = "",
    val installed: Int = 0,
    val total: Int = 0,
    val skills: List<String> = emptyList()
)

@Serializable
data class SkillEngineStatusResponse(
    val success: Boolean = false,
    val error: String? = null,
    val config: SkillEngineConfigDto = SkillEngineConfigDto(),
    val stats: SkillEngineStatsDto = SkillEngineStatsDto(),
    @SerialName("installed_count") val installedCount: Int = 0,
    @SerialName("total_catalog") val totalCatalog: Int = 0,
    val tiers: List<SkillTierSummaryDto> = emptyList()
)

@Serializable
data class TokenOptConfigDto(
    @SerialName("caveman_output") val cavemanOutput: Boolean = true,
    @SerialName("proxy_enabled") val proxyEnabled: Boolean = true,
    @SerialName("compress_tool_outputs") val compressToolOutputs: Boolean = true,
    @SerialName("loop_guard") val loopGuard: Boolean = true,
    @SerialName("learn_errors") val learnErrors: Boolean = true
)

@Serializable
data class TokenOptStatsDto(
    @SerialName("proxy_requests") val proxyRequests: Int = 0,
    @SerialName("tool_outputs_compressed") val toolOutputsCompressed: Int = 0,
    @SerialName("tokens_saved_proxy") val tokensSavedProxy: Int = 0,
    @SerialName("loops_redirected") val loopsRedirected: Int = 0,
    @SerialName("project_tips_learned") val projectTipsLearned: Int = 0,
    @SerialName("ccr_stored") val ccrStored: Int = 0
)

@Serializable
data class TokenOptStatusResponse(
    val success: Boolean = false,
    val error: String? = null,
    val config: TokenOptConfigDto = TokenOptConfigDto(),
    val stats: TokenOptStatsDto = TokenOptStatsDto(),
    @SerialName("proxy_listening") val proxyListening: Boolean = false,
    @SerialName("proxy_addr") val proxyAddr: String = "",
    @SerialName("project_tips_count") val projectTipsCount: Int = 0,
    @SerialName("unused_tools") val unusedTools: List<String> = emptyList()
)

/** Bridge client for `/api/skill-engine/` and `/api/token-opt/` endpoints. */
object SkillEngineClient {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
    private val jsonType = "application/json".toMediaType()

    private val _status = MutableStateFlow<SkillEngineStatusResponse?>(null)
    val status: StateFlow<SkillEngineStatusResponse?> = _status.asStateFlow()

    private val _tokenOptStatus = MutableStateFlow<TokenOptStatusResponse?>(null)
    val tokenOptStatus: StateFlow<TokenOptStatusResponse?> = _tokenOptStatus.asStateFlow()

    private val _mode = MutableStateFlow(SmartMode.AUTO)
    val mode: StateFlow<SmartMode> = _mode.asStateFlow()

    private fun url(path: String) = AuthPreferences.currentBridgeHttpUrl.trimEnd('/') + "/api/skill-engine" + path
    private fun tokenOptUrl(path: String) = AuthPreferences.currentBridgeHttpUrl.trimEnd('/') + "/api/token-opt" + path

    private suspend fun send(request: Request): String = withContext(Dispatchers.IO) {
        AgyBridgeService.instance.client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!text.trimStart().startsWith("{")) error("HTTP ${resp.code}")
            text
        }
    }

    fun syncLocalMode(raw: String) {
        _mode.value = SmartMode.fromWire(raw)
    }

    fun formatSavedTokens(tokens: Int): String = when {
        tokens >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", tokens / 1_000_000.0)
        tokens >= 1_000 -> String.format(java.util.Locale.US, "%.1fK", tokens / 1_000.0)
        else -> tokens.toString()
    }

    suspend fun refresh(): Result<SkillEngineStatusResponse> = runCatching {
        val res: SkillEngineStatusResponse = json.decodeFromString(
            send(Request.Builder().url(url("/status")).get().build())
        )
        if (res.success) {
            _status.value = res
            val next = SmartMode.fromWire(res.config.mode)
            _mode.value = next
            AgentMemory.setSmartMode(next.wire)
        }
        res
    }

    suspend fun setMode(next: SmartMode): Result<SkillEngineStatusResponse> = runCatching {
        _mode.value = next
        AgentMemory.setSmartMode(next.wire)
        val body = buildJsonObject { put("mode", next.wire) }
        val res: SkillEngineStatusResponse = json.decodeFromString(
            send(Request.Builder().url(url("/config")).post(body.toString().toRequestBody(jsonType)).build())
        )
        if (!res.success) error(res.error ?: "Could not update smart mode")
        _status.value = res
        res
    }

    suspend fun setLocalScripts(enabled: Boolean): Result<SkillEngineStatusResponse> = runCatching {
        val body = buildJsonObject { put("local_scripts", enabled) }
        val res: SkillEngineStatusResponse = json.decodeFromString(
            send(Request.Builder().url(url("/config")).post(body.toString().toRequestBody(jsonType)).build())
        )
        if (!res.success) error(res.error ?: "Could not update local scripts")
        _status.value = res
        res
    }

    suspend fun resetStats(): Result<SkillEngineStatusResponse> = runCatching {
        val res: SkillEngineStatusResponse = json.decodeFromString(
            send(Request.Builder().url(url("/reset-stats")).post("{}".toRequestBody(jsonType)).build())
        )
        if (!res.success) error(res.error ?: "Could not reset stats")
        _status.value = res
        res
    }

    suspend fun refreshTokenOpt(): Result<TokenOptStatusResponse> = runCatching {
        val res: TokenOptStatusResponse = json.decodeFromString(
            send(Request.Builder().url(tokenOptUrl("/status")).get().build())
        )
        if (res.success) _tokenOptStatus.value = res
        res
    }

    suspend fun updateTokenOptConfig(
        cavemanOutput: Boolean? = null,
        proxyEnabled: Boolean? = null,
        compressToolOutputs: Boolean? = null,
        loopGuard: Boolean? = null,
        learnErrors: Boolean? = null
    ): Result<TokenOptStatusResponse> = runCatching {
        val body = buildJsonObject {
            cavemanOutput?.let { put("caveman_output", it) }
            proxyEnabled?.let { put("proxy_enabled", it) }
            compressToolOutputs?.let { put("compress_tool_outputs", it) }
            loopGuard?.let { put("loop_guard", it) }
            learnErrors?.let { put("learn_errors", it) }
        }
        val res: TokenOptStatusResponse = json.decodeFromString(
            send(Request.Builder().url(tokenOptUrl("/config")).post(body.toString().toRequestBody(jsonType)).build())
        )
        if (!res.success) error(res.error ?: "Could not update token optimizer config")
        _tokenOptStatus.value = res
        res
    }

    suspend fun resetTokenOptStats(): Result<TokenOptStatusResponse> = runCatching {
        val res: TokenOptStatusResponse = json.decodeFromString(
            send(Request.Builder().url(tokenOptUrl("/reset-stats")).post("{}".toRequestBody(jsonType)).build())
        )
        if (!res.success) error(res.error ?: "Could not reset token optimizer stats")
        _tokenOptStatus.value = res
        res
    }
}
