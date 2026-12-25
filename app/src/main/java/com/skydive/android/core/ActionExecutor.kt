package com.skydive.android.core

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.skydive.android.service.SkydiveAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class ActionExecutor(
    private val service: SkydiveAccessibilityService,
    private val onHighlight: (Int, Int, String) -> Unit,
    private val onRipple: (Int, Int) -> Unit
) {
    suspend fun execute(action: AgentAction, snapshot: ScreenSnapshot) {
        fun coordinate(value: Int?, dimension: Int): Int = if (value == null) 0 else {
            if (action.normalized) value.coerceIn(0, 1000) * dimension / 1000 else value.coerceIn(0, dimension)
        }
        val x = coordinate(action.x, snapshot.width)
        val y = coordinate(action.y, snapshot.height)
        when (action.type.lowercase()) {
            "open_app" -> openApp(action.app.ifBlank { action.label })
            "tap" -> {
                if (action.label.isNotBlank() && service.tapNodeByLabel(action.label)) return
                gesture(listOf(x to y, x to y), 80)
                onRipple(x, y)
            }
            "double_tap" -> {
                repeat(2) {
                    gesture(listOf(x to y, x to y), action.durationMs.coerceIn(40, 200))
                    if (it == 0) delay(80)
                }
                onRipple(x, y)
            }
            "long_press" -> gesture(listOf(x to y, x to y), action.durationMs.coerceIn(600, 1200))
            "drag", "swipe" -> {
                val startX = coordinate(action.x1, snapshot.width)
                val startY = coordinate(action.y1, snapshot.height)
                val endX = coordinate(action.x2, snapshot.width)
                val endY = coordinate(action.y2, snapshot.height)
                gesture(listOf(startX to startY, endX to endY), action.durationMs)
                onRipple(endX, endY)
            }
            "pinch" -> {
                val centerX = coordinate(action.x, snapshot.width)
                val centerY = coordinate(action.y, snapshot.height)
                val spread = (minOf(snapshot.width, snapshot.height) * 0.14f).toInt()
                val outward = action.direction.equals("out", true)
                val a = (if (outward) centerX - spread else centerX - spread * 2).coerceIn(0, snapshot.width)
                val b = (if (outward) centerX - spread * 2 else centerX - spread).coerceIn(0, snapshot.width)
                val c = (if (outward) centerX + spread else centerX + spread * 2).coerceIn(0, snapshot.width)
                val d = (if (outward) centerX + spread * 2 else centerX + spread).coerceIn(0, snapshot.width)
                check(service.dispatchPinch(a to centerY, b to centerY, c to centerY, d to centerY, action.durationMs)) {
                    "The pinch gesture could not be dispatched."
                }
            }
            "type" -> {
                if (action.x != null && action.y != null) {
                    gesture(listOf(x to y, x to y), 60)
                    delay(150)
                }
                check(service.setTextAt(action.x?.let { x }, action.y?.let { y }, action.text)) {
                    "No editable field was available at the requested location."
                }
                if (action.submit) {
                    delay(100)
                    service.rootInActiveWindow?.let { root ->
                        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        focused?.performAction(AccessibilityNodeInfo.ACTION_IME_ENTER)
                        focused?.recycle()
                        root.recycle()
                    }
                }
            }
            "back" -> check(service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)) { "Back action failed." }
            "home" -> check(service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)) { "Home action failed." }
            "recents" -> check(service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS)) { "Recents action failed." }
            "wait" -> delay(action.ms.coerceIn(0, 30_000))
            "highlight" -> onHighlight(x, y, action.label.ifBlank { action.text })
            "done" -> Unit
            else -> error("Unsupported action '${action.type}'.")
        }
    }

    private suspend fun gesture(points: List<Pair<Int, Int>>, duration: Long) =
        suspendCancellableCoroutine { continuation ->
            val accepted = service.dispatchPath(points, duration, object : android.accessibilityservice.AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    if (continuation.isActive) continuation.resume(Unit)
                }

                override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    if (continuation.isActive) continuation.cancel()
                }
            })
            if (!accepted && continuation.isActive) continuation.cancel(IllegalStateException("Gesture was rejected by Android."))
            continuation.invokeOnCancellation { service.cancelGesture() }
        }

    private fun openApp(query: String) {
        require(query.isNotBlank()) { "An app name is required." }
        val pm = service.packageManager
        val apps = if (Build.VERSION.SDK_INT >= 33) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }
        val match = apps.mapNotNull { info ->
            val label = pm.getApplicationLabel(info).toString()
            val score = when {
                label.equals(query, true) -> 3
                label.contains(query, true) -> 2
                query.contains(label, true) -> 1
                else -> 0
            }
            if (score > 0) Triple(score, label, info.packageName) else null
        }.maxByOrNull { it.first } ?: error("No installed app matched '$query'.")
        val launch = pm.getLaunchIntentForPackage(match.third) ?: error("${match.second} has no launchable activity.")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        service.startActivity(launch)
    }
}
