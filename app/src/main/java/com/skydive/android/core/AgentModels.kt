package com.skydive.android.core

import org.json.JSONObject

enum class RoutingMode { AUTO, ONLINE_ONLY, OFFLINE_ONLY }
enum class Provider { GEMINI, OPENAI, OPENROUTER }
enum class LocalEngine { GGUF_SERVER, MEDIAPIPE }
enum class UiMode { AUTO, GUIDE }

data class UiNode(
    val text: String,
    val description: String,
    val className: String,
    val centerX: Int,
    val centerY: Int,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean
) {
    fun toJson(): JSONObject = JSONObject()
        .put("text", text)
        .put("contentDescription", description)
        .put("className", className)
        .put("center", JSONObject().put("x", centerX).put("y", centerY))
        .put("clickable", clickable)
        .put("editable", editable)
        .put("scrollable", scrollable)
}

data class ScreenSnapshot(
    val width: Int,
    val height: Int,
    val screenshotBase64: String?,
    val nodes: List<UiNode>
) {
    fun compactTree(): String = nodes.take(180).joinToString("\n") {
        val label = listOf(it.text, it.description).filter(String::isNotBlank).distinct().joinToString(" | ")
        "${it.className} [$label] at (${it.centerX},${it.centerY}) click=${it.clickable} edit=${it.editable} scroll=${it.scrollable}"
    }

    fun normalizedTree(): String = nodes.take(180).joinToString("\n") {
        val x = (it.centerX * 1000 / width.coerceAtLeast(1)).coerceIn(0, 1000)
        val y = (it.centerY * 1000 / height.coerceAtLeast(1)).coerceIn(0, 1000)
        "${it.className} text='${it.text}' desc='${it.description}' center=($x,$y) click=${it.clickable} edit=${it.editable} scroll=${it.scrollable}"
    }
}

data class AgentAction(
    val type: String,
    val label: String = "",
    val x: Int? = null,
    val y: Int? = null,
    val x1: Int? = null,
    val y1: Int? = null,
    val x2: Int? = null,
    val y2: Int? = null,
    val durationMs: Long = 600,
    val ms: Long = 500,
    val text: String = "",
    val app: String = "",
    val normalized: Boolean = true,
    val submit: Boolean = false,
    val direction: String = "out",
    val vision: Boolean = true
)

data class AgentPlan(
    val summary: String,
    val actions: List<AgentAction>
)
