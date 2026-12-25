package com.skydive.android.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.skydive.android.MainActivity
import com.skydive.android.core.AgentOrchestrator
import com.skydive.android.core.AgentState
import com.skydive.android.core.UiMode
import com.skydive.android.overlay.GuideOverlayView
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SkydiveOverlayService : Service() {
    companion object {
        const val ACTION_START = "com.skydive.android.START_OVERLAY"
        const val ACTION_STOP = "com.skydive.android.STOP_TASK"
        const val ACTION_CLOSE = "com.skydive.android.CLOSE_OVERLAY"
        const val ACTION_RUN = "com.skydive.android.RUN_TASK"
        const val EXTRA_GOAL = "goal"
        const val EXTRA_MODE = "mode"
        @Volatile var instance: SkydiveOverlayService? = null
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private var pill: LinearLayout? = null
    private var guide: GuideOverlayView? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var statusView: TextView? = null
    private var input: EditText? = null
    private var recognizer: SpeechRecognizer? = null
    private var taskJob: Job? = null
    private var uiMode = UiMode.AUTO

    override fun onCreate() {
        super.onCreate()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForegroundCompat()
        addGuideLayer()
        addPill()
        scope.launch {
            AgentState.status.collect { status ->
                statusView?.text = status.take(64)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra(EXTRA_MODE)?.let {
            uiMode = runCatching { UiMode.valueOf(it) }.getOrDefault(uiMode)
        }
        when (intent?.action) {
            ACTION_STOP -> stopTask()
            ACTION_CLOSE -> {
                stopTask()
                stopSelf()
            }
            ACTION_RUN -> {
                val goal = intent.getStringExtra(EXTRA_GOAL).orEmpty()
                runTask(goal)
            }
            else -> intent?.getStringExtra(EXTRA_GOAL)?.takeIf(String::isNotBlank)?.let(::runTask)
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun addGuideLayer() {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        guide = GuideOverlayView(this)
        windowManager.addView(guide, params)
    }

    private fun addPill() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 10, 14, 10)
            background = GradientDrawable().apply {
                setColor(0xEE101923.toInt())
                cornerRadius = 28.dp.toFloat()
                setStroke(1.dp, 0xFF314352.toInt())
            }
            elevation = 14f
        }
        statusView = TextView(this).apply {
            text = "Ready"
            textSize = 11f
            setTextColor(0xFF32D9F5.toInt())
        }
        layout.addView(statusView)
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        input = EditText(this).apply {
            hint = "Task"
            textSize = 14f
            singleLine = true
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF91A1B2.toInt())
            setPadding(8, 3, 8, 3)
            setBackgroundColor(0xFF202B38.toInt())
        }
        controls.addView(input, LinearLayout.LayoutParams(100.dp, 42.dp))
        controls.addView(button("Go") { runTask(input?.text?.toString().orEmpty()) })
        controls.addView(button("Mic") { startListening() })
        controls.addView(button(if (uiMode == UiMode.AUTO) "Auto" else "Guide") {
            uiMode = if (uiMode == UiMode.AUTO) UiMode.GUIDE else UiMode.AUTO
            (it as Button).text = if (uiMode == UiMode.AUTO) "Auto" else "Guide"
        })
        controls.addView(button("STOP", danger = true) { stopTask() })
        controls.addView(button("×") { stopTask(); stopSelf() })
        layout.addView(controls)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 72.dp
        }
        layout.setOnTouchListener(object : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var originX = 0
            private var originY = 0
            override fun onTouch(view: View, event: MotionEvent): Boolean {
                val p = pillParams ?: return false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        originX = p.x; originY = p.y
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        p.x = originX + (event.rawX - downX).toInt()
                        p.y = originY + (event.rawY - downY).toInt()
                        windowManager.updateViewLayout(layout, p)
                        return true
                    }
                }
                return false
            }
        })
        pill = layout
        pillParams = params
        windowManager.addView(layout, params)
    }

    private fun button(label: String, danger: Boolean = false, action: (View) -> Unit) =
        Button(this).apply {
            text = label
            textSize = 11f
            minWidth = 0
            minimumWidth = 0
            setPadding(6, 0, 6, 0)
            if (danger) {
                setTextColor(0xFFFFFFFF.toInt())
                backgroundTintList = ColorStateList.valueOf(0xFFD32F2F.toInt())
            }
            setOnClickListener(action)
        }

    private fun runTask(goal: String) {
        if (goal.isBlank()) {
            Toast.makeText(this, "Enter a command first.", Toast.LENGTH_SHORT).show()
            return
        }
        val accessibility = SkydiveAccessibilityService.instance
        if (accessibility == null) {
            AgentState.updateStatus("Enable Skydive screen control in Accessibility settings.")
            return
        }
        taskJob?.cancel()
        AgentState.log("Mode: ${uiMode.name.lowercase()}")
        taskJob = scope.launch {
            val orchestrator = AgentOrchestrator(
                this@SkydiveOverlayService,
                accessibility,
                beforeCapture = { pill?.visibility = View.INVISIBLE },
                afterCapture = { pill?.visibility = View.VISIBLE },
                showHighlight = { x, y, label -> guide?.highlight(x, y, label) },
                showRipple = { x, y -> if (uiMode == UiMode.AUTO) guide?.ripple(x, y) },
                visualGuide = uiMode == UiMode.GUIDE
            )
            orchestrator.run(goal)
        }
    }

    private fun stopTask() {
        taskJob?.cancel()
        taskJob = null
        SkydiveAccessibilityService.instance?.cancelGesture()
        AgentState.updateStatus("Stopped")
    }

    private fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            AgentState.updateStatus("Speech recognition is unavailable on this device.")
            return
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            AgentState.updateStatus("Grant microphone permission in Skydive settings.")
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: android.os.Bundle?) { AgentState.updateStatus("Listening…") }
                override fun onResults(results: android.os.Bundle?) {
                    val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!phrase.isNullOrBlank()) {
                        input?.setText(phrase)
                        runTask(phrase)
                    } else AgentState.updateStatus("No speech was recognized.")
                }
                override fun onError(error: Int) { AgentState.updateStatus("Speech recognition error ($error).") }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onPartialResults(partialResults: android.os.Bundle?) = Unit
                override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
            })
            startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            })
        }
    }

    private fun startForegroundCompat() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, "skydive_agent")
                .setContentTitle("Skydive AI is ready")
                .setContentText("Tap the floating pill to control your task.")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentIntent(open)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("Skydive AI is ready")
                .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true).build()
        }
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(42, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(42, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel("skydive_agent", "Skydive Agent", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private val Int.dp get() = (this * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        instance = null
        taskJob?.cancel()
        recognizer?.destroy()
        scope.cancel()
        pill?.let { runCatching { windowManager.removeView(it) } }
        guide?.let { runCatching { windowManager.removeView(it) } }
        super.onDestroy()
    }
}
