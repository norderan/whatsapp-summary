package wasummary

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * Tiny OpenRouter client (OpenAI-compatible chat completions), no SDK needed.
 * Requests ask OpenRouter to route only to providers that don't store or train on the data.
 */
class OpenRouter(private val apiKey: String, val model: String = DEFAULT_MODEL) {

    class ApiException(val status: Int, msg: String) : IOException(msg)

    data class Completion(val text: String, val model: String, val inputTokens: Long, val outputTokens: Long, val costUsd: Double?)

    data class ModelInfo(
        val id: String, val name: String,
        val inputPrice: Double, val outputPrice: Double,   // USD per token
        val contextLength: Long,
    )

    fun generate(system: String, user: String, temperature: Double = 0.3): Completion {
        val body = buildJsonObject {
            put("model", model)
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            }
            put("temperature", temperature)
            putJsonObject("provider") { put("data_collection", "deny") }
            putJsonObject("usage") { put("include", true) }
        }
        val res = request("POST", "chat/completions", body.toString())
        res["error"]?.jsonObject?.let { err ->
            throw ApiException(0, "OpenRouter error: " + (err["message"]?.jsonPrimitive?.contentOrNull ?: err.toString()))
        }
        val choice = res["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: throw ApiException(0, "OpenRouter returned no answer")
        val text = choice["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val usage = res["usage"]?.jsonObject
        fun num(k: String) = usage?.get(k)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
        return Completion(
            text,
            res["model"]?.jsonPrimitive?.contentOrNull ?: model,
            num("prompt_tokens")?.toLong() ?: 0, num("completion_tokens")?.toLong() ?: 0, num("cost"),
        )
    }

    /** Text models with prices. The endpoint is public, so this works before a key is set. */
    fun listModels(): List<ModelInfo> =
        request("GET", "models", null, auth = false)["data"]?.jsonArray.orEmpty().mapNotNull { e ->
            val o = e.jsonObject
            val p = o["pricing"]?.jsonObject
            val modality = o["architecture"]?.jsonObject?.get("output_modalities")?.jsonArray?.map { it.jsonPrimitive.content }
            if (modality != null && "text" !in modality) return@mapNotNull null
            ModelInfo(
                o["id"]!!.jsonPrimitive.content,
                o["name"]?.jsonPrimitive?.contentOrNull ?: o["id"]!!.jsonPrimitive.content,
                p?.get("prompt")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0,
                p?.get("completion")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0,
                o["context_length"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0,
            )
        }.filter { it.inputPrice >= 0 }

    /** Remaining credit in USD (null if the key has no limit info). */
    fun credits(): Double? = runCatching {
        val d = request("GET", "credits", null)["data"]!!.jsonObject
        d["total_credits"]!!.jsonPrimitive.content.toDouble() - d["total_usage"]!!.jsonPrimitive.content.toDouble()
    }.getOrNull()

    private fun request(method: String, path: String, body: String?, auth: Boolean = true): JsonObject {
        val conn = URI("https://openrouter.ai/api/v1/$path").toURL().openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 30_000
        conn.readTimeout = 180_000
        if (auth) conn.setRequestProperty("Authorization", "Bearer $apiKey")
        conn.setRequestProperty("X-Title", "WhatsApp Summary")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = conn.responseCode
        val text = (if (status in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        if (status !in 200..299) {
            val msg = runCatching {
                Json.parseToJsonElement(text).jsonObject["error"]!!.jsonObject["message"]!!.jsonPrimitive.content
            }.getOrDefault(text.take(300))
            throw ApiException(status, "OpenRouter error $status: $msg")
        }
        return Json.parseToJsonElement(text).jsonObject
    }

    companion object {
        const val DEFAULT_MODEL = "google/gemini-3.8-flash"

        /** Models shown at the top of the picker. */
        val RECOMMENDED = listOf(
            "google/gemini-3.8-flash",
            "anthropic/claude-haiku-5.5",
            "anthropic/claude-sonnet-5.5",
            "openai/gpt-5.6-luna",
            "deepseek/deepseek-v4.1-flash",
        )

        /** Last step of "Sign in with OpenRouter" (OAuth PKCE): trade the code for a user API key. */
        fun exchangeOAuthCode(code: String, verifier: String): String {
            val body = buildJsonObject {
                put("code", code); put("code_verifier", verifier); put("code_challenge_method", "S256")
            }
            val res = OpenRouter("").request("POST", "auth/keys", body.toString(), auth = false)
            return res["key"]?.jsonPrimitive?.contentOrNull ?: throw ApiException(0, "OpenRouter sign-in returned no key")
        }
    }
}
