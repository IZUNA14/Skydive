package com.skydive.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.skydive.android.core.ScreenSnapshot
import com.skydive.android.core.UiNode
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

class SkydiveAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: SkydiveAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun currentSnapshot(): ScreenSnapshot {
        val metrics = resources.displayMetrics
        val nodes = mutableListOf<UiNode>()
        rootInActiveWindow?.let { root ->
            collectNodes(root, nodes)
            root.recycle()
        }
        return ScreenSnapshot(metrics.widthPixels, metrics.heightPixels, null, nodes)
    }

    private fun collectNodes(node: AccessibilityNodeInfo, output: MutableList<UiNode>) {
        if (node.isVisibleToUser) {
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            output += UiNode(
                text = node.text?.toString().orEmpty(),
                description = node.contentDescription?.toString().orEmpty(),
                className = node.className?.toString().orEmpty(),
                centerX = bounds.centerX(),
                centerY = bounds.centerY(),
                clickable = node.isClickable,
                editable = node.isEditable,
                scrollable = node.isScrollable
            )
        }
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { child ->
                collectNodes(child, output)
                child.recycle()
            }
        }
    }

    suspend fun captureScreenshot(withGrid: Boolean): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { continuation ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        try {
                            val hardwareBuffer: HardwareBuffer = result.hardwareBuffer
                            val wrapped = Bitmap.wrapHardwareBuffer(hardwareBuffer, result.colorSpace)
                            if (wrapped == null) {
                                result.close()
                                if (continuation.isActive) continuation.resume(null)
                                return
                            }
                            val scale = minOf(1f, 720f / wrapped.width)
                            val width = (wrapped.width * scale).toInt().coerceAtLeast(1)
                            val height = (wrapped.height * scale).toInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createScaledBitmap(wrapped, width, height, true)
                                .copy(Bitmap.Config.ARGB_8888, true)
                            wrapped.recycle()
                            result.close()
                            if (withGrid) drawGrid(bitmap)
                            val bytes = ByteArrayOutputStream().use { stream ->
                                bitmap.compress(Bitmap.CompressFormat.JPEG, 65, stream)
                                stream.toByteArray()
                            }
                            bitmap.recycle()
                            if (continuation.isActive) continuation.resume(Base64.getEncoder().encodeToString(bytes))
                        } catch (error: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(error)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            )
        }
    }

    private fun drawGrid(bitmap: Bitmap) {
        val canvas = Canvas(bitmap)
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(105, 50, 217, 245)
            strokeWidth = 1f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (bitmap.width / 35f).coerceAtLeast(12f)
            setShadowLayer(3f, 1f, 1f, Color.BLACK)
        }
        for (step in 0..10) {
            val x = bitmap.width * step / 10f
            val y = bitmap.height * step / 10f
            canvas.drawLine(x, 0f, x, bitmap.height.toFloat(), linePaint)
            canvas.drawLine(0f, y, bitmap.width.toFloat(), y, linePaint)
            canvas.drawText((step * 100).toString(), x + 2f, textPaint.textSize, textPaint)
            canvas.drawText((step * 100).toString(), 2f, y - 2f, textPaint)
        }
    }

    fun dispatchPath(points: List<Pair<Int, Int>>, durationMs: Long, callback: GestureResultCallback? = null): Boolean {
        if (points.size < 2) return false
        val path = Path().apply {
            moveTo(points.first().first.toFloat(), points.first().second.toFloat())
            points.drop(1).forEach { lineTo(it.first.toFloat(), it.second.toFloat()) }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(1, 10_000))
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), callback, null)
    }

    fun dispatchPinch(firstStart: Pair<Int, Int>, firstEnd: Pair<Int, Int>, secondStart: Pair<Int, Int>, secondEnd: Pair<Int, Int>, durationMs: Long): Boolean {
        fun stroke(start: Pair<Int, Int>, end: Pair<Int, Int>): GestureDescription.StrokeDescription {
            val path = Path().apply {
                moveTo(start.first.toFloat(), start.second.toFloat())
                lineTo(end.first.toFloat(), end.second.toFloat())
            }
            return GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(1, 10_000))
        }
        return dispatchGesture(
            GestureDescription.Builder()
                .addStroke(stroke(firstStart, firstEnd))
                .addStroke(stroke(secondStart, secondEnd))
                .build(),
            null,
            null
        )
    }

    fun tapNodeByLabel(label: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = root.findAccessibilityNodeInfosByText(label)
            .firstOrNull { it.isVisibleToUser && (it.isClickable || it.parent?.isClickable == true) }
        val success = target?.let { node ->
            val clickable = if (node.isClickable) node else node.parent
            clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
        } ?: false
        root.recycle()
        return success
    }

    fun setTextAt(x: Int?, y: Int?, value: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = if (x != null && y != null) {
            findEditableAt(root, x, y)
        } else {
            findFocusedEditable(root)
        }
        val success = target?.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        ) ?: false
        root.recycle()
        return success
    }

    private fun findEditableAt(node: AccessibilityNodeInfo, x: Int, y: Int): AccessibilityNodeInfo? {
        val bounds = android.graphics.Rect()
        node.getBoundsInScreen(bounds)
        if (node.isEditable && bounds.contains(x, y)) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val result = findEditableAt(child, x, y)
            if (result != null) return result
            child.recycle()
        }
        return null
    }

    private fun findFocusedEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isFocused) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val result = findFocusedEditable(child)
            if (result != null) return result
            child.recycle()
        }
        return null
    }
}
