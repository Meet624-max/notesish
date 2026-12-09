package dev.notes.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

class HttpResult(val code: Int, val body: String, val headers: Map<String, String>)

interface HttpTransport {
    @Throws(IOException::class)
    fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): HttpResult
}

class UrlConnectionTransport : HttpTransport {
    override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): HttpResult {
        val conn = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = timeoutMs
            conn.doOutput = true
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val hdrs = HashMap<String, String>()
            for ((k, v) in conn.headerFields) if (k != null && v.isNotEmpty()) hdrs[k.lowercase()] = v.first()
            return HttpResult(code, text, hdrs)
        } finally {
            conn.disconnect()
        }
    }
}

data class ClaudeConfig(
    /** Override to point at a self-hosted proxy that holds the key server-side. */
    val baseUrl: String = "https://api.anthropic.com",
    /** User-selectable. Defaults to the model this project was built against; change it in Settings. */
    val model: String = "claude-sonnet-5-5",
    val anthropicVersion: String = "2023-06-01",
    val timeoutMs: Int = 90_000,
)

/**
 * Anthropic Messages API client using the user's own key (bring-your-own-key) or a self-hosted proxy.
 * The key is read from [ApiKeyStore] at call time, is sent only over HTTPS (loopback excepted for
 * local development) and is never logged or included in error messages.
 */
class ClaudeProvider(
    private val config: ClaudeConfig,
    private val keys: ApiKeyStore,
    private val transport: HttpTransport = UrlConnectionTransport(),
) : AiProvider {
    override val id = ID
    override val displayName = "Anthropic Claude"

    override fun complete(prompt: BuiltPrompt, maxOutputTokens: Int): ProviderResult {
        val endpoint = config.baseUrl.trimEnd('/') + "/v1/messages"
        if (!isSecure(endpoint)) {
            return ProviderResult.Failure(FailureKind.INSECURE_ENDPOINT, "The AI endpoint must use https.")
        }
        val key = keys.get(ID)?.trim().orEmpty()
        if (key.isEmpty()) return ProviderResult.Failure(FailureKind.NO_KEY, "Add your Claude API key in Settings first.")

        val body = buildJsonObject {
            put("model", config.model)
            put("max_tokens", maxOutputTokens)
            put("system", prompt.system)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", prompt.user)
                }
            }
        }.toString()

        val res = try {
            transport.post(
                endpoint,
                mapOf(
                    "content-type" to "application/json",
                    "x-api-key" to key,
                    "anthropic-version" to config.anthropicVersion,
                ),
                body,
                config.timeoutMs,
            )
        } catch (e: IOException) {
            return ProviderResult.Failure(FailureKind.NETWORK, "Could not reach the AI service. Check your connection.")
        }
        return parse(res)
    }

    internal fun parse(res: HttpResult): ProviderResult {
        val root = try {
            Json.parseToJsonElement(res.body).jsonObject
        } catch (e: Exception) {
            null
        }
        if (res.code in 200..299) {
            if (root == null) return ProviderResult.Failure(FailureKind.BAD_RESPONSE, "The AI service returned an unreadable response.")
            val text = try {
                root["content"]!!.jsonArray
                    .map { it.jsonObject }
                    .filter { it["type"]?.jsonPrimitive?.content == "text" }
                    .joinToString("") { it["text"]!!.jsonPrimitive.content }
            } catch (e: Exception) {
                return ProviderResult.Failure(FailureKind.BAD_RESPONSE, "The AI service returned an unexpected response.")
            }
            val usage = root["usage"] as? JsonObject
            return ProviderResult.Success(
                text,
                usage?.get("input_tokens")?.jsonPrimitive?.intOrNull,
                usage?.get("output_tokens")?.jsonPrimitive?.intOrNull,
            )
        }
        val apiMessage = (root?.get("error") as? JsonObject)?.get("message")?.let { (it as? JsonPrimitive)?.content }
        val retry = res.headers["retry-after"]?.trim()?.toIntOrNull()
        return when (res.code) {
            401, 403 -> ProviderResult.Failure(FailureKind.AUTH, "The API key was rejected. Check it in Settings.")
            429 -> ProviderResult.Failure(FailureKind.RATE_LIMIT, "Rate limit reached. Try again shortly.", retry)
            529 -> ProviderResult.Failure(FailureKind.OVERLOADED, "The AI service is overloaded. Try again shortly.", retry)
            400, 404, 413, 422 -> ProviderResult.Failure(FailureKind.BAD_REQUEST, apiMessage ?: "The request was not accepted.")
            else -> ProviderResult.Failure(FailureKind.SERVER, "The AI service had a problem (HTTP ${res.code}).", retry)
        }
    }

    companion object {
        const val ID = "anthropic"

        internal fun isSecure(url: String): Boolean {
            val uri = try { URI(url) } catch (e: Exception) { return false }
            if (uri.scheme.equals("https", ignoreCase = true)) return true
            val host = uri.host ?: return false
            return uri.scheme.equals("http", ignoreCase = true) && (host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2")
        }
    }
}

/** Ties prompt building, provider call and citation checking together. */
class AiService(private val registry: ProviderRegistry) {
    sealed interface Outcome {
        class Answer(val verified: VerifiedAnswer, val inputTokens: Int?, val outputTokens: Int?) : Outcome
        class Error(val failure: ProviderResult.Failure) : Outcome
    }

    fun prepare(req: AiRequest): BuiltPrompt = PromptBuilder.build(req)

    fun run(providerId: String, req: AiRequest, prepared: BuiltPrompt = prepare(req)): Outcome {
        val provider = registry.get(providerId)
            ?: return Outcome.Error(ProviderResult.Failure(FailureKind.BAD_REQUEST, "Unknown AI provider."))
        return when (val r = provider.complete(prepared, req.maxOutputTokens)) {
            is ProviderResult.Failure -> Outcome.Error(r)
            is ProviderResult.Success -> Outcome.Answer(CitationValidator.validate(r.text, prepared.sources), r.inputTokens, r.outputTokens)
        }
    }
}
