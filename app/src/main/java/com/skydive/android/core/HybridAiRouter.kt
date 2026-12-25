package com.skydive.android.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class HybridAiRouter(private val context: Context) {
    @Volatile var lastRoute: String = "[OFFLINE - Local]"
        private set

    suspend fun nextAction(goal: String, snapshot: ScreenSnapshot, memory: String): AgentPlan {
        val mode = AppConfig.routingMode(context)
        val online = isValidatedOnline()
        if (mode == RoutingMode.ONLINE_ONLY) {
            check(online) { "Online-only routing requires a validated internet connection." }
            return callCloud(goal, snapshot, memory).also { lastRoute = "[ONLINE - ${providerLabel()}]" }
        }
        if (mode == RoutingMode.OFFLINE_ONLY || !online) {
            return callOffline(goal, snapshot, memory)
        }
        return try {
            callCloud(goal, snapshot, memory).also { lastRoute = "[ONLINE - ${providerLabel()}]" }
        } catch (cloudError: Exception) {
            AgentState.log("Cloud request failed; trying offline: ${cloudError.message ?: "unknown error"}")
            callOffline(goal, snapshot, memory)
        }
    }

    suspend fun testLocalConnection(): String = withContext(Dispatchers.IO) {
        val engine = AppConfig.localEngine(context)
        if (engine == LocalEngine.MEDIAPIPE) {
            val model = modelFilePath() ?: error("Choose a local .task or .bin model first.")
            val inference = createInference(model)
            try {
                inference.generateResponse("Reply with the single word READY.")
            } finally {
                inference.close()
            }
        } else {
            val request = JSONObject()
                .put("model", AppConfig.localModel(context))
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "Reply READY.")))
                .put("max_tokens", 10)
            postJson(AppConfig.localUrl(context), request, null)
        }
        "Local engine responded successfully."
    }

    private suspend fun callCloud(goal: String, screen: ScreenSnapshot, memory: String) =
        withContext(Dispatchers.IO) {
            val provider = AppConfig.provider(context)
            val key = AppConfig.apiKey(context).trim()
            require(key.isNotEmpty()) { "Add an API key for the selected online provider." }
            val prompt = systemPrompt(goal, screen, memory)
            val endpoint: String
            val body: JSONObject
            when (provider) {
                Provider.GEMINI -> {
                    val model = AppConfig.model(context).ifBlank { "gemini-2.5-flash" }
                    endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                    val parts = JSONArray().put(JSONObject().put("text", prompt))
                    if (AppConfig.vision(context) && screen.screenshotBase64 != null) {
                        parts.put(JSONObject().put("inline_data", JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", screen.screenshotBase64)))
                    }
                    body = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                        .put("generationConfig", JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json"))
                }
                Provider.OPENAI, Provider.OPENROUTER -> {
                    endpoint = if (provider == Provider.OPENAI) {
                        "https://api.openai.com/v1/chat/completions"
                    } else {
                        "https://openrouter.ai/api/v1/chat/completions"
                    }
                    val model = AppConfig.model(context).ifBlank {
                        if (provider == Provider.OPENAI) "gpt-4o-mini" else "openai/gpt-4o-mini"
                    }
                    val content = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
                    if (AppConfig.vision(context) && screen.screenshotBase64 != null) {
                        content.put(JSONObject().put("type", "image_url").put("image_url",
                            JSONObject().put("url", "data:image/jpeg;base64,${screen.screenshotBase64}")))
                    }
                    body = JSONObject()
                        .put("model", model)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
                        .put("temperature", 0.2)
                        .put("response_format", JSONObject().put("type", "json_object"))
                }
            }
            val response = postJson(endpoint, body, key)
            val output = when (provider) {
                Provider.GEMINI -> response.getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
                Provider.OPENAI, Provider.OPENROUTER -> response.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content")
            }
            parsePlan(output)
        }

    private suspend fun callOffline(goal: String, screen: ScreenSnapshot, memory: String): AgentPlan {
        lastRoute = "[OFFLINE - ${if (AppConfig.localEngine(context) == LocalEngine.GGUF_SERVER) "GGUF server" else "MediaPipe"}]"
        return try {
            when (AppConfig.localEngine(context)) {
                LocalEngine.GGUF_SERVER -> withContext(Dispatchers.IO) {
                    val text = systemPrompt(goal, screen, memory)
                    val content = JSONArray().put(JSONObject().put("type", "text").put("text", text))
                    if (AppConfig.vision(context) && screen.screenshotBase64 != null) {
                        content.put(JSONObject().put("type", "image_url").put("image_url",
                            JSONObject().put("url", "data:image/jpeg;base64,${screen.screenshotBase64}")))
                    }
                    val request = JSONObject()
                        .put("model", AppConfig.localModel(context))
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
                        .put("temperature", 0.2)
                        .put("max_tokens", 800)
                    parsePlan(postJson(AppConfig.localUrl(context), request, null)
                        .getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content"))
                }
                LocalEngine.MEDIAPIPE -> withContext(Dispatchers.IO) {
                    val path = modelFilePath() ?: error("Choose a local .task or .bin model in AI Settings.")
                    val inference = createInference(path)
                    try {
                        parsePlan(inference.generateResponse(systemPrompt(goal, screen, memory)))
                    } finally {
                        inference.close()
                    }
                }
            }
        } catch (localError: Exception) {
            lastRoute = "[OFFLINE - Built-in UI]"
            AgentState.log("Local model unavailable; using built-in UI actions: ${localError.message ?: "unknown error"}")
            deterministicFallback(goal, screen)
        }
    }

    private fun systemPrompt(goal: String, screen: ScreenSnapshot, memory: String): String = """
        You are Skydive AI, a silent Android UI automation planner. Never ask for secrets or perform irreversible
        purchases or communications without user confirmation. Choose exactly ONE next action based on the current
        screen. Return only JSON: {"summary":"brief current sub-goal","actions":[{"type":"...","...":...}]}.
        Supported actions: open_app(app), tap(x,y,label), double_tap(x,y), long_press(x,y,durationMs),
        drag/swipe(x1,y1,x2,y2,durationMs), pinch(x,y,direction,durationMs), type(x,y,text,submit),
        back, home, recents, wait(ms), highlight(x,y,label), done.
        Coordinates must be normalized integers from 0 to 1000 relative to the full screen.
        Stop with done when the requested goal is complete. Never claim success before observing it.
        User goal: $goal
        Recent plan and action history: $memory
        Screen size: ${screen.width}x${screen.height}
        Visible UI tree (coordinates normalized 0..1000):
        ${screen.normalizedTree()}
    """.trimIndent()

    private fun parsePlan(raw: String): AgentPlan {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        require(start >= 0 && end > start) { "The model did not return a JSON action." }
        val json = JSONObject(cleaned.substring(start, end + 1))
        val actionsJson = json.optJSONArray("actions") ?: JSONArray()
        val actions = (0 until actionsJson.length()).map { index ->
            val item = actionsJson.getJSONObject(index)
            AgentAction(
                type = item.getString("type"),
                label = item.optString("label"),
                x = item.intOrNull("x"),
                y = item.intOrNull("y"),
                x1 = item.intOrNull("x1"),
                y1 = item.intOrNull("y1"),
                x2 = item.intOrNull("x2"),
                y2 = item.intOrNull("y2"),
                durationMs = item.optLong("durationMs", 600),
                ms = item.optLong("ms", 500),
                text = item.optString("text"),
                app = item.optString("app"),
                normalized = item.optBoolean("normalized", true),
                submit = item.optBoolean("submit", false),
                direction = item.optString("direction", "out")
            )
        }
        require(actions.isNotEmpty()) { "The model returned no actions." }
        return AgentPlan(json.optString("summary", "Executing next action"), actions)
    }

    private fun JSONObject.intOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null

    private fun deterministicFallback(goal: String, screen: ScreenSnapshot): AgentPlan {
        val command = goal.trim()
        val lower = command.lowercase()
        val simpleCommand = lower
        val action = when {
            simpleCommand in setOf("back", "go back") -> AgentAction("back")
            simpleCommand in setOf("home", "go home") -> AgentAction("home")
            simpleCommand in setOf("scroll down", "scroll down a bit") -> AgentAction("swipe", x1 = 500, y1 = 780, x2 = 500, y2 = 280, durationMs = 450)
            simpleCommand in setOf("scroll up", "scroll up a bit") -> AgentAction("swipe", x1 = 500, y1 = 280, x2 = 500, y2 = 780, durationMs = 450)
            lower.startsWith("open ") -> {
                val app = command.substringAfter(" ", "").trim()
                require(!app.contains(',') && !app.contains(" and ", true) && !app.contains(" then ", true)) {
                    "The built-in offline fallback only supports one basic command at a time. Configure a local model for multi-step tasks."
                }
                AgentAction("open_app", app = app)
            }
            lower.startsWith("tap ") -> {
                val label = command.substringAfter(" ", "").trim()
                val match = screen.nodes.firstOrNull {
                    it.text.contains(label, true) || it.description.contains(label, true)
                } ?: error("No visible control matched '$label'.")
                AgentAction("tap", x = match.centerX, y = match.centerY, label = label, normalized = false)
            }
            else -> error("No local model is configured. Offline fallback supports open <app>, back, home, scroll up/down, and tap <label>.")
        }
        return AgentPlan("Using built-in offline UI fallback", listOf(action))
    }

    private fun isValidatedOnline(): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun providerLabel(): String = when (AppConfig.provider(context)) {
        Provider.GEMINI -> "Gemini"
        Provider.OPENAI -> "OpenAI"
        Provider.OPENROUTER -> "OpenRouter"
    }

    private fun postJson(url: String, body: JSONObject, apiKey: String?): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (apiKey != null) {
                if (url.contains("generativelanguage.googleapis.com")) {
                    setRequestProperty("x-goog-api-key", apiKey)
                } else {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }
        }
        return try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val response = stream.bufferedReader().use { it.readText() }
            check(connection.responseCode in 200..299) { "AI server returned HTTP ${connection.responseCode}: ${response.take(400)}" }
            JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun modelFilePath(): String? {
        val uriValue = AppConfig.modelUri(context) ?: return null
        val uri = Uri.parse(uriValue)
        val destination = java.io.File(context.cacheDir, "skydive-model-${uri.lastPathSegment?.hashCode() ?: 0}")
        if (!destination.exists() || destination.length() == 0L) {
            context.contentResolver.openInputStream(uri)?.use { input ->
                destination.outputStream().use(input::copyTo)
            } ?: error("The selected model file is no longer accessible.")
        }
        return destination.absolutePath
    }

    private fun createInference(path: String): LlmInference =
        LlmInference.createFromOptions(
            context,
            LlmInference.LlmInferenceOptions.builder()
                .setModelPath(path)
                .setMaxTokens(512)
                .build()
        )
}
