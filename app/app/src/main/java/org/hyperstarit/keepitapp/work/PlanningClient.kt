package org.hyperstarit.keepitapp.work

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.hyperstarit.keepitapp.BuildConfig
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable data class WorkUser(val id: String, val name: String, val email: String)
@Serializable data class Usage(val plan: String = "free", val limit: Int = 10, val used: Int = 0, val remaining: Int = 10, val resetsAt: Long = 0)
@Serializable data class CloudPlan(val id: String, val name: String, val limit: Int, val usdMonthly: Int, val productId: String = "")
@Serializable data class CloudConfig(val googleClientId: String = "", val planningEnabled: Boolean = false, val voiceEnabled: Boolean = false, val billingEnabled: Boolean = false, val plans: List<CloudPlan> = emptyList())
@Serializable data class WorkSession(val token: String, val expiresAt: Long, val user: WorkUser)
@Serializable data class AccountInfo(val user: WorkUser, val usage: Usage, val billingAccountId: String)
@Serializable data class Generation(val draft: PlanDraft, val usage: Usage)
@Serializable data class PendingGeneration(val requestId: String, val mode: String, val goal: String, val context: String, val projectId: String? = null, val parentId: String? = null)
@Serializable data class SavedDraft(val request: PendingGeneration, val draft: PlanDraft)
@Serializable data class ProviderSettings(
    val voiceEnabled: Boolean = false, val planningEnabled: Boolean = false,
    val deepgramKeySet: Boolean = false, val deepseekKeySet: Boolean = false,
    val deepgramKeyHint: String = "", val deepseekKeyHint: String = "",
    val deepgramModel: String = "nova-3", val deepgramLanguage: String = "en", val deepseekModel: String = "deepseek-flash",
)
@Serializable data class ProviderSettingsUpdate(
    val deepgramKey: String? = null, val deepseekKey: String? = null,
    val deepgramModel: String? = null, val deepgramLanguage: String? = null, val deepseekModel: String? = null,
)
class CloudProblem(val code: String, message: String) : Exception(message)

/** Separate identity/credit service. Sessions are private, excluded from Android backups. */
class PlanningClient(context: Context) {
    internal val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val prefs = context.getSharedPreferences("worklikeai_session", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(100, TimeUnit.SECONDS).callTimeout(105, TimeUnit.SECONDS).build()
    private val _session = MutableStateFlow(readSession())
    val session: StateFlow<WorkSession?> = _session
    private val _account = MutableStateFlow<AccountInfo?>(null)
    val account: StateFlow<AccountInfo?> = _account
    private val _config = MutableStateFlow(CloudConfig())
    val config: StateFlow<CloudConfig> = _config
    var baseUrl: String = prefs.getString("baseUrl", null) ?: BuildConfig.SERVICE_URL
        private set

    private fun readSession(): WorkSession? = prefs.getString("session", null)?.let {
        runCatching { json.decodeFromString<WorkSession>(it) }.getOrNull()?.takeIf { session -> session.expiresAt > System.currentTimeMillis() }
    }
    fun configure(url: String) {
        val normalized = url.trim().trimEnd('/')
        val parsed = runCatching { URI(normalized) }.getOrNull()
        require(parsed?.scheme == "https" && !parsed.host.isNullOrBlank() && parsed.userInfo == null && parsed.query == null && parsed.fragment == null && parsed.path.isNullOrEmpty()) {
            "Enter the secure workspace address, such as https://api.example.com."
        }
        if (baseUrl != normalized) {
            clearSession()
            _config.value = CloudConfig()
        }
        baseUrl = normalized; prefs.edit().putString("baseUrl", normalized).apply()
    }
    internal suspend fun call(path: String, method: String = "GET", body: String? = null, token: String? = session.value?.token): String = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank()) throw CloudProblem("cloud_unconfigured", "Your cloud workspace is not connected yet. Manual projects are ready to use.")
        val builder = Request.Builder().url(baseUrl + path).header("Accept", "application/json")
        if (token != null) builder.header("Authorization", "Bearer $token")
        if (method == "DELETE") builder.header("X-Confirm-Delete", "DELETE")
        builder.method(method, if (method in listOf("POST", "PUT")) (body ?: "{}").toRequestBody("application/json".toMediaType()) else null)
        http.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (text.length > 300_000) throw CloudProblem("invalid_response", "The cloud response was too large.")
            if (!response.isSuccessful) {
                val error = runCatching { json.parseToJsonElement(text).jsonObject["error"]?.jsonObject }.getOrNull()
                val code = error?.get("code")?.jsonPrimitive?.content ?: "connection_failed"
                if (response.code == 401 && token != null) clearSession()
                throw CloudProblem(code, error?.get("message")?.jsonPrimitive?.content ?: "Your cloud workspace could not be reached. Please try again.")
            }
            text
        }
    }
    suspend fun loadConfig(): CloudConfig = json.decodeFromString<CloudConfig>(call("/v1/config", token = null)).also { _config.value = it }
    suspend fun challenge(): String = json.parseToJsonElement(call("/v1/auth/challenge", "POST", token = null)).jsonObject.getValue("nonce").jsonPrimitive.content
    suspend fun signIn(idToken: String, nonce: String) {
        val payload = buildJsonObject { put("idToken", idToken); put("nonce", nonce) }.toString()
        val value = json.decodeFromString<WorkSession>(call("/v1/auth/google", "POST", payload, null))
        prefs.edit().putString("session", json.encodeToString(value)).apply(); _session.value = value
        refreshAccount()
    }
    suspend fun refreshAccount() {
        if (session.value != null) _account.value = json.decodeFromString<AccountInfo>(call("/v1/account"))
    }
    /** Server-wide provider keys and readiness. Never contains a key, only its last four characters. */
    suspend fun providerSettings(): ProviderSettings = json.decodeFromString(call("/v1/settings"))
    suspend fun saveProviderSettings(update: ProviderSettingsUpdate): ProviderSettings =
        json.decodeFromString(call("/v1/settings", "PUT", json.encodeToString(update)))
    suspend fun signOut() {
        try { if (session.value != null) call("/v1/auth/logout", "POST") } finally { clearSession() }
    }
    fun clearSession() {
        prefs.edit().remove("session").remove("pendingGeneration").remove("savedDraft").apply()
        _session.value = null; _account.value = null
    }
    suspend fun deleteAccount() { call("/v1/account", "DELETE"); clearSession() }
    fun savedDraft(): SavedDraft? = prefs.getString("savedDraft", null)?.let { runCatching { json.decodeFromString<SavedDraft>(it) }.getOrNull() }
    fun updateDraft(draft: SavedDraft) { prefs.edit().putString("savedDraft", json.encodeToString(draft)).apply() }
    fun clearDraft() { prefs.edit().remove("savedDraft").remove("pendingGeneration").apply() }
    /**
     * One planning call for a note, with no workspace draft left behind. A note's breakdown is
     * applied at once, so there is nothing to recover later — unlike [generate], whose draft the
     * workspace screen keeps across restarts.
     */
    suspend fun plan(goal: String, context: String): PlanDraft {
        val request = PendingGeneration(UUID.randomUUID().toString(), "project", goal, context)
        val generation = json.decodeFromString<Generation>(call("/v1/planning", "POST", json.encodeToString(request)))
        _account.value = _account.value?.copy(usage = generation.usage)
        return generation.draft
    }

    /**
     * Uploads a finished recording for speech-to-text. The Deepgram key lives on the service, not
     * in the APK: anyone can unpack an APK, so a key shipped here would not stay private.
     */
    suspend fun transcribe(file: File): String = withContext(Dispatchers.IO) {
        val token = session.value?.token
            ?: throw CloudProblem("signed_out", "Sign in with Google to turn speech into text.")
        if (baseUrl.isBlank()) throw CloudProblem("cloud_unconfigured", "Connect your workspace to use voice notes.")
        if (file.length() > 8_000_000L) throw CloudProblem("recording_too_large", "That recording is too long. Try a shorter one.")
        val request = Request.Builder()
            .url(baseUrl + "/v1/transcribe")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .post(file.readBytes().toRequestBody("audio/mp4".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val error = runCatching { json.parseToJsonElement(text).jsonObject["error"]?.jsonObject }.getOrNull()
                if (response.code == 401) clearSession()
                throw CloudProblem(
                    error?.get("code")?.jsonPrimitive?.content ?: "transcription_failed",
                    error?.get("message")?.jsonPrimitive?.content ?: "That recording could not be transcribed. Please try again.",
                )
            }
            json.parseToJsonElement(text).jsonObject["text"]?.jsonPrimitive?.content.orEmpty()
        }
    }

    suspend fun generate(mode: String, goal: String, context: String, projectId: String? = null, parentId: String? = null): PlanDraft {        val old = prefs.getString("pendingGeneration", null)?.let { runCatching { json.decodeFromString<PendingGeneration>(it) }.getOrNull() }
        val pending = old?.takeIf { it.mode == mode && it.goal == goal && it.context == context && it.projectId == projectId && it.parentId == parentId }
            ?: PendingGeneration(UUID.randomUUID().toString(), mode, goal, context, projectId, parentId)
        prefs.edit().putString("pendingGeneration", json.encodeToString(pending)).apply()
        val generation = json.decodeFromString<Generation>(call("/v1/planning", "POST", json.encodeToString(pending)))
        prefs.edit().putString("savedDraft", json.encodeToString(SavedDraft(pending, generation.draft))).apply()
        _account.value = _account.value?.copy(usage = generation.usage)
        return generation.draft
    }
    suspend fun verifyPurchase(token: String) {
        call("/v1/billing/verify", "POST", buildJsonObject { put("purchaseToken", token) }.toString())
        refreshAccount()
    }
}
