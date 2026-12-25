package com.skydive.android.core

import android.content.Context
import com.skydive.android.service.SkydiveAccessibilityService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

class AgentOrchestrator(
    private val context: Context,
    private val service: SkydiveAccessibilityService,
    private val beforeCapture: suspend () -> Unit,
    private val afterCapture: () -> Unit,
    private val showHighlight: (Int, Int, String) -> Unit,
    private val showRipple: (Int, Int) -> Unit,
    private val visualGuide: Boolean
) {
    private val router = HybridAiRouter(context)
    private val executor = ActionExecutor(service, showHighlight, showRipple)

    suspend fun run(goal: String) {
        require(goal.isNotBlank()) { "Enter a task before starting." }
        val maxSteps = AppConfig.maxSteps(context)
        val memory = ArrayDeque<String>()
        AgentState.log("Started: $goal")
        try {
            for (step in 1..maxSteps) {
                beforeCapture()
                delay(180)
                val base = service.currentSnapshot()
                val screenshot = try {
                    service.captureScreenshot(withGrid = AppConfig.coordinateGrid(context))
                } finally {
                    afterCapture()
                }
                val snapshot = base.copy(screenshotBase64 = screenshot)
                val recent = memory.joinToString("\n").ifBlank { "(no actions yet)" }
                val plan = router.nextAction(goal, snapshot, recent)
                val action = plan.actions.first()
                val detail = action.label.ifBlank { action.app.ifBlank { action.text.ifBlank { action.type } } }
                AgentState.updateStatus("${router.lastRoute} · Step $step/$maxSteps: ${action.type} $detail".trim())
                AgentState.log("Step $step/$maxSteps — ${plan.summary}: $detail")
                if (action.type.equals("done", true)) {
                    AgentState.updateStatus("Done · ${plan.summary}")
                    AgentState.log("Completed: ${plan.summary}")
                    return
                }
                if (visualGuide) {
                    val matchedNode = if (action.label.isNotBlank()) snapshot.nodes.firstOrNull {
                        it.text.contains(action.label, true) || it.description.contains(action.label, true)
                    } else null
                    val x = action.x ?: action.x1 ?: matchedNode?.centerX
                    val y = action.y ?: action.y1 ?: matchedNode?.centerY
                    val xNormalized = action.x != null || action.x1 != null
                    val yNormalized = action.y != null || action.y1 != null
                    if (x != null && y != null) {
                        val px = if (xNormalized && action.normalized) x.coerceIn(0, 1000) * snapshot.width / 1000 else x
                        val py = if (yNormalized && action.normalized) y.coerceIn(0, 1000) * snapshot.height / 1000 else y
                        showHighlight(px, py, action.label.ifBlank { action.app.ifBlank { action.type } })
                    }
                    AgentState.updateStatus("Guide · ${plan.summary}: $detail")
                    AgentState.log("Guide suggestion only; no action was executed.")
                    return
                }
                executor.execute(action, snapshot)
                delay(250)
                val after = service.currentSnapshot()
                val beforeLabels = snapshot.nodes.map(::nodeLabel).filter(String::isNotBlank).toSet()
                val afterLabels = after.nodes.map(::nodeLabel).filter(String::isNotBlank).toSet()
                val added = (afterLabels - beforeLabels).take(4).joinToString(",")
                val removed = (beforeLabels - afterLabels).take(4).joinToString(",")
                val change = listOfNotNull(
                    added.takeIf(String::isNotBlank)?.let { "added=[$it]" },
                    removed.takeIf(String::isNotBlank)?.let { "removed=[$it]" }
                ).joinToString(" ").ifBlank { "no visible label changes" }
                memory.addLast("step=$step plan=${plan.summary} action=${action.type} target=$detail; screenChange=$change")
                while (memory.size > 8) memory.removeFirst()
                if (plan.summary == "Using built-in offline UI fallback") {
                    AgentState.updateStatus("Offline command executed · $detail")
                    AgentState.log("Built-in offline command finished. Configure a local model for multi-step tasks.")
                    return
                }
                delay(350)
            }
            AgentState.updateStatus("Stopped at configured limit ($maxSteps steps).")
            AgentState.log("Task reached its $maxSteps-step safety limit.")
        } catch (cancelled: CancellationException) {
            AgentState.updateStatus("Stopped")
            AgentState.log("Task stopped by user.")
            throw cancelled
        } catch (error: Exception) {
            AgentState.updateStatus("Error · ${error.message ?: error.javaClass.simpleName}")
            AgentState.log("Task failed: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun nodeLabel(node: UiNode): String =
        listOf(node.text, node.description).filter(String::isNotBlank).distinct().joinToString(" / ")
}
