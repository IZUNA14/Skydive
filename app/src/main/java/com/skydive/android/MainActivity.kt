package com.skydive.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.skydive.android.core.AgentState
import com.skydive.android.core.AppConfig
import com.skydive.android.core.HybridAiRouter
import com.skydive.android.core.LocalEngine
import com.skydive.android.core.Provider
import com.skydive.android.core.RoutingMode
import com.skydive.android.core.UiMode
import com.skydive.android.service.SkydiveAccessibilityService
import com.skydive.android.service.SkydiveOverlayService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SkydiveApp(this) }
    }
}

private val SkydiveColors = darkColorScheme(
    primary = Color(0xFF32D9F5),
    secondary = Color(0xFF88E9F8),
    background = Color(0xFF080D16),
    surface = Color(0xFF111923),
    onPrimary = Color(0xFF031116),
    onBackground = Color(0xFFE8F0F7),
    onSurface = Color(0xFFE8F0F7),
    error = Color(0xFFFF5252)
)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun SkydiveApp(activity: MainActivity) {
    MaterialTheme(colorScheme = SkydiveColors) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            var tab by rememberSaveable { mutableIntStateOf(0) }
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                            Text("SKYDIVE AI", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            Text("Silent voice-to-action agent", style = MaterialTheme.typography.bodySmall, color = Color(0xFF91A1B2))
                        }
                        TabRow(selectedTabIndex = tab) {
                            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Controller") })
                            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("AI Settings") })
                        }
                    }
                }
            ) { padding ->
                if (tab == 0) ControllerScreen(activity, Modifier.padding(padding))
                else SettingsScreen(activity, Modifier.padding(padding))
            }
        }
    }
}

@Composable
private fun ControllerScreen(activity: MainActivity, modifier: Modifier = Modifier) {
    val status by AgentState.status.collectAsState()
    val logs by AgentState.logs.collectAsState()
    var uiMode by rememberSaveable { mutableStateOf(UiMode.AUTO) }
    var refresh by remember { mutableIntStateOf(0) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh++
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    val overlayGranted = remember(refresh) { Settings.canDrawOverlays(activity) }
    val accessibilityEnabled = remember(refresh) {
        SkydiveAccessibilityService.instance != null || isAccessibilityEnabled(activity)
    }
    val serviceRunning = remember(refresh) { SkydiveOverlayService.instance != null }
    val online = remember(refresh) { isOnline(activity) }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusBadge(if (online) "ONLINE" else "OFFLINE", if (online) Color(0xFF36D99A) else Color(0xFFFFB74D))
            Text(
                if (online) "Validated internet connection" else "No validated internet connection",
                color = Color(0xFF9EACBA),
                style = MaterialTheme.typography.bodySmall
            )
        }
        SectionCard("Permissions") {
            PermissionRow("Accessibility service", accessibilityEnabled, "Open settings") {
                activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            PermissionRow("Display over other apps", overlayGranted, "Grant") {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")))
            }
            PermissionRow(
                "Microphone",
                activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED,
                "Grant"
            ) {
                permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            }
            if (Build.VERSION.SDK_INT >= 33) {
                PermissionRow(
                    "Notifications",
                    activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED,
                    "Grant"
                ) {
                    permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                }
            }
        }
        SectionCard("Control mode") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeChoice("Auto Control", uiMode == UiMode.AUTO, Modifier.weight(1f)) { uiMode = UiMode.AUTO }
                ModeChoice("Visual Guide", uiMode == UiMode.GUIDE, Modifier.weight(1f)) { uiMode = UiMode.GUIDE }
            }
            Text(
                if (uiMode == UiMode.AUTO) "Actions run across apps after you start a task." else "The agent highlights suggested controls; it does not tap them.",
                color = Color(0xFF9EACBA),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 14.dp)) {
                Button(
                    onClick = {
                        if (!overlayGranted) {
                            activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")))
                        } else if (serviceRunning) {
                            activity.stopService(Intent(activity, SkydiveOverlayService::class.java))
                        } else {
                            val intent = Intent(activity, SkydiveOverlayService::class.java).apply {
                                action = SkydiveOverlayService.ACTION_START
                                putExtra(SkydiveOverlayService.EXTRA_MODE, uiMode.name)
                            }
                            if (Build.VERSION.SDK_INT >= 26) activity.startForegroundService(intent) else activity.startService(intent)
                            refresh++
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(if (serviceRunning) "Stop floating overlay" else "Start floating overlay") }
                OutlinedButton(
                    onClick = {
                        activity.startService(Intent(activity, SkydiveOverlayService::class.java).setAction(SkydiveOverlayService.ACTION_STOP))
                        refresh++
                    },
                    enabled = serviceRunning
                ) { Text("Stop task", color = Color(0xFFFF5252)) }
            }
        }
        SectionCard("Live action log") {
            Text(status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            Divider(Modifier.padding(vertical = 8.dp), color = Color(0xFF293543))
            if (logs.isEmpty()) {
                Text("Tasks and actions will appear here.", color = Color(0xFF91A1B2), style = MaterialTheme.typography.bodySmall)
            } else {
                logs.take(18).forEach { Text(it, color = Color(0xFFB6C3D0), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 3.dp)) }
            }
        }
        Text(
            "Skydive only listens or acts after you press Mic or Go. It never generates speech or audio responses.",
            color = Color(0xFF788A9B),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun SettingsScreen(activity: MainActivity, modifier: Modifier = Modifier) {
    var routing by remember { mutableStateOf(AppConfig.routingMode(activity)) }
    var provider by remember { mutableStateOf(AppConfig.provider(activity)) }
    var apiKey by remember { mutableStateOf(AppConfig.apiKey(activity)) }
    var model by remember { mutableStateOf(AppConfig.model(activity)) }
    var vision by remember { mutableStateOf(AppConfig.vision(activity)) }
    var coordinateGrid by remember { mutableStateOf(AppConfig.coordinateGrid(activity)) }
    var engine by remember { mutableStateOf(AppConfig.localEngine(activity)) }
    var localUrl by remember { mutableStateOf(AppConfig.localUrl(activity)) }
    var localModel by remember { mutableStateOf(AppConfig.localModel(activity)) }
    var maxSteps by remember { mutableIntStateOf(AppConfig.maxSteps(activity)) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            AppConfig.setModelUri(activity, uri.toString())
            message = "Model file selected: ${uri.lastPathSegment ?: uri}"
        }
    }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SectionCard("Routing mode") {
            ChoiceRow(listOf("Auto" to RoutingMode.AUTO, "Online" to RoutingMode.ONLINE_ONLY, "Offline" to RoutingMode.OFFLINE_ONLY), routing) {
                routing = it
                AppConfig.setRoutingMode(activity, it)
            }
            Text("Auto uses a cloud provider when the connection is validated, then falls back to your local engine.", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9EACBA))
        }
        SectionCard("Online provider") {
            ChoiceRow(listOf("Gemini" to Provider.GEMINI, "OpenAI" to Provider.OPENAI, "OpenRouter" to Provider.OPENROUTER), provider) {
                provider = it
                AppConfig.setProvider(activity, it)
                val defaultModel = when (it) {
                    Provider.GEMINI -> "gemini-2.5-flash"
                    Provider.OPENAI -> "gpt-4o-mini"
                    Provider.OPENROUTER -> "openai/gpt-4o-mini"
                }
                model = defaultModel
                AppConfig.setModel(activity, defaultModel)
            }
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it; AppConfig.setApiKey(activity, it) },
                label = { Text("API key") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = model,
                onValueChange = { model = it; AppConfig.setModel(activity, it) },
                label = { Text("Model ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Send screenshot vision", modifier = Modifier.weight(1f))
                Switch(checked = vision, onCheckedChange = { vision = it; AppConfig.setVision(activity, it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Coordinate grid on screenshots", modifier = Modifier.weight(1f))
                Switch(checked = coordinateGrid, onCheckedChange = {
                    coordinateGrid = it
                    AppConfig.setCoordinateGrid(activity, it)
                })
            }
        }
        SectionCard("Offline local engine") {
            ChoiceRow(listOf("GGUF server" to LocalEngine.GGUF_SERVER, "MediaPipe LLM" to LocalEngine.MEDIAPIPE), engine) {
                engine = it
                AppConfig.setLocalEngine(activity, it)
            }
            if (engine == LocalEngine.GGUF_SERVER) {
                OutlinedTextField(
                    value = localUrl,
                    onValueChange = { localUrl = it; AppConfig.setLocalUrl(activity, it) },
                    label = { Text("OpenAI-compatible server URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = localModel,
                    onValueChange = { localModel = it; AppConfig.setLocalModel(activity, it) },
                    label = { Text("Local model ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                    Text(if (AppConfig.modelUri(activity) == null) "Choose .task or .bin model" else "Choose a different model")
                }
            }
            Button(onClick = {
                message = "Testing local connection…"
                scope.launch {
                    message = runCatching { HybridAiRouter(activity).testLocalConnection() }
                        .fold({ it }, { "Local test failed: ${it.message ?: it.javaClass.simpleName}" })
                }
            }) { Text("Test local connection") }
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
        SectionCard("Task safety") {
            Text("Maximum sequential steps: $maxSteps")
            Slider(
                value = maxSteps.toFloat(),
                onValueChange = { maxSteps = it.toInt().coerceIn(5, 25) },
                onValueChangeFinished = { AppConfig.setMaxSteps(activity, maxSteps) },
                valueRange = 5f..25f,
                steps = 19
            )
            Text("Each step rechecks the screen. The floating STOP control cancels the active task.", color = Color(0xFF9EACBA), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun <T> ChoiceRow(options: List<Pair<String, T>>, selected: T, onSelected: (T) -> Unit) {
    Column {
        options.forEach { (label, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selected == value, onClick = { onSelected(value) })
                Text(label, modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF111923)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content(this)
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, actionLabel: String, action: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(if (granted) "✓" else "○", color = if (granted) Color(0xFF36D99A) else Color(0xFFFFB74D), modifier = Modifier.width(24.dp))
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = action, enabled = !granted) { Text(if (granted) "Enabled" else actionLabel) }
    }
}

@Composable
private fun ModeChoice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick, modifier = modifier) { Text(label) }
    else OutlinedButton(onClick = onClick, modifier = modifier) { Text(label) }
}

@Composable
private fun StatusBadge(label: String, color: Color) {
    Surface(color = color.copy(alpha = 0.14f), shape = MaterialTheme.shapes.small) {
        Text(label, color = color, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

private fun isOnline(context: Context): Boolean {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val network = manager.activeNetwork ?: return false
    val capabilities = manager.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

private fun isAccessibilityEnabled(context: Context): Boolean {
    val expected = "${context.packageName}/${SkydiveAccessibilityService::class.java.name}"
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
    return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
}
