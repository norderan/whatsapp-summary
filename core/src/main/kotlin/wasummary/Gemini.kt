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

/** Tiny client for the Gemini API (generativelanguage.googleapis.com), no SDK needed. */
class Gemini(private val apiKey: String, val model: String = DEFAULT_MODEL) {

    class ApiException(val status: Int, msg: String) : IOException(msg)

    fun generate(system: String, user: String, temperature: Double = 0.3): String {
        val body = buildJsonObject {
            putJsonObject("systemInstruction") { putJsonArray("parts") { add(buildJsonObject { put("text", system) }) } }
            putJsonArray("contents") {
                add(buildJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { add(buildJsonObject { put("text", user) }) }
                })
            }
            putJsonObject("generationConfig") { put("temperature", temperature) }
        }
        val res = request("POST", "models/$model:generateContent", body.toString())
        val candidates = res["candidates"]?.jsonArray
        if (candidates.isNullOrEmpty()) {
            val reason = res["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.contentOrNull
            throw ApiException(200, "Gemini returned no answer" + (reason?.let { " (blocked: $it)" } ?: ""))
        }
        val parts = candidates[0].jsonObject["content"]?.jsonObject?.get("parts")?.jsonArray ?: return ""
        return parts.mapNotNull { p ->
            val o = p.jsonObject
            if (o["thought"]?.jsonPrimitive?.contentOrNull == "true") null else o["text"]?.jsonPrimitive?.contentOrNull
        }.joinToString("").trim()
    }

    /** Names of models that support generateContent, e.g. "gemini-2.5-flash". */
    fun listModels(): List<String> {
        val res = request("GET", "models?pageSize=1000", null)
        return res["models"]?.jsonArray.orEmpty().map { it.jsonObject }
            .filter { m -> m["supportedGenerationMethods"]?.jsonArray?.any { it.jsonPrimitive.content == "generateContent" } == true }
            .map { it["name"]!!.jsonPrimitive.content.removePrefix("models/") }
    }

    private fun request(method: String, path: String, body: String?): JsonObject {
        val conn = URI("https://generativelanguage.googleapis.com/v1beta/$path").toURL().openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 30_000
        conn.readTimeout = 300_000
        conn.setRequestProperty("x-goog-api-key", apiKey)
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
            throw ApiException(status, "Gemini error $status: $msg")
        }
        return Json.parseToJsonElement(text).jsonObject
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-2.5-flash"
    }
}
