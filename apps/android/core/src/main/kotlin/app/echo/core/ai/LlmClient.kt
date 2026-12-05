package app.echo.core.ai

import app.echo.core.SourceError
import app.echo.core.http.fetch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The providers Ask Nekohub can use. Both speak the OpenAI chat-completions protocol, so one client serves both:
 * Groq natively, Gemini through its OpenAI-compatible endpoint.
 */
public enum class LlmProvider(public val baseUrl: String) {
    GROQ("https://api.groq.com/openai/v1/"),
    GEMINI("https://generativelanguage.googleapis.com/v1beta/openai/"),
}

/** Why a call failed, in terms the app can explain. Messages never contain the key. */
public sealed class LlmError(message: String) : Exception(message) {
    /** 401, or Gemini's "API key not valid". */
    public class InvalidKey : LlmError("The API key was refused.")
    /** 429: the free tier's per-minute or per-day limit. [retryAfterSec] from the Retry-After header. */
    public class RateLimited(public val retryAfterSec: Int?) : LlmError("Rate limited.")
    /** The model was removed or never existed. */
    public class ModelGone(public val model: String) : LlmError("Model $model is not available.")
    public class Offline(cause: Throwable?) : LlmError("No connection.") { init { cause?.let(::initCause) } }
    public class Failed(public val status: Int, detail: String) : LlmError("Provider answered $status: $detail")
}

public data class LlmMessage(val role: String, val content: String) {
    public companion object {
        public fun system(text: String): LlmMessage = LlmMessage("system", text)
        public fun user(text: String): LlmMessage = LlmMessage("user", text)
        public fun assistant(text: String): LlmMessage = LlmMessage("assistant", text)
    }
}

/** The model's text and what it cost, in tokens. */
public data class LlmAnswer(val content: String, val promptTokens: Int, val completionTokens: Int) {
    val totalTokens: Int get() = promptTokens + completionTokens
}

/**
 * A minimal OpenAI-compatible client: one JSON-mode completion per question, and the model list. The key goes only
 * in the Authorization header of requests to [baseUrl].
 */
public class LlmClient(
    private val http: OkHttpClient,
    public val provider: LlmProvider,
    private val baseUrl: HttpUrl = provider.baseUrl.toHttpUrl(),
) {
    /**
     * One completion that must be a JSON object. Low temperature and a small [maxTokens] keep it cheap; reasoning
     * models are asked to think as little as they can.
     */
    public suspend fun chatJson(key: String, model: String, messages: List<LlmMessage>, maxTokens: Int = 400): LlmAnswer {
        val body = buildJsonObject {
            put("model", model)
            put("temperature", 0)
            put("max_tokens", maxTokens)
            put("response_format", buildJsonObject { put("type", "json_object") })
            put("messages", buildJsonArray {
                messages.forEach { m -> add(buildJsonObject { put("role", m.role); put("content", m.content) }) }
            })
            reasoningOptions(model).forEach { (k, v) -> put(k, v) }
        }
        val response = call(key, "chat/completions", body.toString())
        val root = parse(response)
        val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
            ?.get("content")?.jsonPrimitive?.contentOrNull
            ?: throw LlmError.Failed(BAD_ANSWER, "no message in the answer")
        val usage = root["usage"] as? JsonObject
        return LlmAnswer(
            content = content,
            promptTokens = usage?.get("prompt_tokens")?.jsonPrimitive?.intOrNull ?: 0,
            completionTokens = usage?.get("completion_tokens")?.jsonPrimitive?.intOrNull ?: 0,
        )
    }

    /** The provider's chat models (speech, guard and embedding models left out), ids sorted. */
    public suspend fun models(key: String): List<String> {
        val root = parse(callGet(key, "models"))
        val ids = (root["data"] as? JsonArray).orEmpty().mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
        return ids.map { it.removePrefix("models/") }.filter(::isChatModel).distinct().sorted()
    }

    /** True when the key works; false when it is refused. Other failures (offline, limits) throw [LlmError]. */
    public suspend fun verify(key: String): Boolean = try {
        models(key)
        true
    } catch (e: LlmError.InvalidKey) {
        false
    }

    private fun reasoningOptions(model: String): Map<String, String> = when {
        provider == LlmProvider.GROQ && model.startsWith("openai/gpt-oss") -> mapOf("reasoning_effort" to "low")
        provider == LlmProvider.GROQ && model.startsWith("qwen/") -> mapOf("reasoning_effort" to "none", "reasoning_format" to "hidden")
        provider == LlmProvider.GEMINI && model.contains("flash") -> mapOf("reasoning_effort" to "none")
        else -> emptyMap()
    }

    private fun isChatModel(id: String): Boolean {
        val lower = id.lowercase()
        val excluded = listOf("whisper", "orpheus", "guard", "tts", "embedding", "embed", "image", "imagen", "veo", "aqa", "live", "audio", "vision-preview")
        if (excluded.any { it in lower }) return false
        return when (provider) {
            LlmProvider.GEMINI -> lower.startsWith("gemini")
            LlmProvider.GROQ -> true
        }
    }

    private suspend fun call(key: String, path: String, json: String) = send(
        key, Request.Builder().url(baseUrl.resolve(path)!!).post(json.toRequestBody(JSON)),
    )

    private suspend fun callGet(key: String, path: String) = send(key, Request.Builder().url(baseUrl.resolve(path)!!).get())

    private suspend fun send(key: String, builder: Request.Builder): String {
        val request = builder.header("Authorization", "Bearer ${key.trim()}").header("Accept", "application/json").build()
        val response = try {
            http.fetch(request)
        } catch (e: SourceError.Offline) {
            throw LlmError.Offline(e)
        }
        val status = response.status
        if (status in 200..299) return response.body
        val detail = errorMessage(response.body)
        throw when {
            status == 401 || status == 403 && detail.contains("key", ignoreCase = true) -> LlmError.InvalidKey()
            status == 400 && detail.contains("API key", ignoreCase = true) -> LlmError.InvalidKey()
            status == 429 -> LlmError.RateLimited(response.header("retry-after")?.toDoubleOrNull()?.toInt())
            status == 404 || detail.contains("decommissioned", true) || detail.contains("model_not_found", true) ->
                LlmError.ModelGone(modelIn(request) ?: "")
            else -> LlmError.Failed(status, detail.take(200))
        }
    }

    private fun modelIn(request: Request): String? = runCatching {
        val buffer = okio.Buffer()
        request.body?.writeTo(buffer)
        json.parseToJsonElement(buffer.readUtf8()).jsonObject["model"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun parse(body: String): JsonObject = try {
        json.parseToJsonElement(body).jsonObject
    } catch (e: IllegalArgumentException) {
        throw LlmError.Failed(BAD_ANSWER, "the answer was not JSON")
    }

    private fun errorMessage(body: String): String = runCatching {
        val err = json.parseToJsonElement(body).jsonObject["error"]
        (err as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: err?.jsonPrimitive?.contentOrNull
    }.getOrNull() ?: body.take(200)

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        val json = Json { ignoreUnknownKeys = true }
        const val BAD_ANSWER = 502
    }
}
