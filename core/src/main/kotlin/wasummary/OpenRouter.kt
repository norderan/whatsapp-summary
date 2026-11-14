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

    fun generate(system: String, user: String, temperature: Double = 0.3): String {
        val body = buildJsonObject {
            put("model", model)
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            }
            put("temperature", temperature)
            putJsonObject("provider") { put("data_collection", "deny") }
        }
        val res = request("POST", "chat/completions", body.toString())
        res["error"]?.jsonObject?.let { err ->
            throw ApiException(0, "OpenRouter error: " + (err["message"]?.jsonPrimitive?.contentOrNull ?: err.toString()))
        }
        val choice = res["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: throw ApiException(0, "OpenRouter returned no answer")
        return choice["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    }

    /** Model ids like "google/gemini-3.5-flash". */
    fun listModels(): List<String> =
        request("GET", "models", null)["data"]?.jsonArray.orEmpty().map { it.jsonObject["id"]!!.jsonPrimitive.content }

    private fun request(method: String, path: String, body: String?): JsonObject {
        val conn = URI("https://openrouter.ai/api/v1/$path").toURL().openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 30_000
        conn.readTimeout = 180_000
        conn.setRequestProperty("Authorization", "Bearer $apiKey")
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
        const val DEFAULT_MODEL = "google/gemini-3.5-flash"
    }
}
