package com.voiceclaude.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) { MainScreen() }
            }
        }
    }
}

private fun requiredPermissions(): List<String> = buildList {
    add(Manifest.permission.RECORD_AUDIO)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
}

private fun isGranted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun isBatteryUnrestricted(context: Context): Boolean =
    (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .isIgnoringBatteryOptimizations(context.packageName)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val store = remember { SettingsStore.get(context) }
    val initial = remember { store.load() }

    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var trigger by remember { mutableStateOf(initial.trigger) }
    var model by remember { mutableStateOf(initial.model) }
    var rate by remember { mutableFloatStateOf(initial.speechRate) }
    var coding by remember { mutableStateOf(initial.codingMode) }
    var engine by remember { mutableStateOf(initial.speechEngine) }
    var sttModel by remember { mutableStateOf(initial.transcriptionModel) }
    var language by remember { mutableStateOf(initial.language) }
    var message by remember { mutableStateOf<String?>(null) }
    var batteryUnrestricted by remember { mutableStateOf(isBatteryUnrestricted(context)) }

    val board by StatusBoard.shared.state.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        batteryUnrestricted = isBatteryUnrestricted(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        if (isGranted(context, Manifest.permission.RECORD_AUDIO)) {
            message = null
            AssistantService.start(context)
        } else {
            message = "Microphone permission is required for the assistant to listen."
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Voice Claude", style = MaterialTheme.typography.headlineMedium)

        OutlinedTextField(
            value = apiKey,
            onValueChange = {
                apiKey = it
                store.saveApiKey(it)
            },
            label = { Text("OpenRouter API key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = trigger,
            onValueChange = {
                trigger = it
                store.saveTrigger(it)
            },
            label = { Text("Trigger phrase") },
            supportingText = {
                Text("Blank uses \"$DEFAULT_TRIGGER\". While an answer is queued, \"$ADVANCE_WORD\" also advances. Say \"clear\" or \"reset\" to wipe everything.")
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = model,
            onValueChange = {
                model = it
                store.saveModel(it.trim())
            },
            label = { Text("OpenRouter model ID") },
            supportingText = { Text("Blank uses $DEFAULT_MODEL. Any ID from openrouter.ai/models works.") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MODEL_PRESETS.forEach { (label, id) ->
                FilterChip(
                    selected = model.trim() == id,
                    onClick = {
                        model = id
                        store.saveModel(id)
                    },
                    label = { Text(label) },
                )
            }
        }

        Text("Speech recognition", style = MaterialTheme.typography.titleSmall)
        EngineOption(
            selected = engine == SpeechEngine.CLOUD,
            title = "OpenRouter transcription (recommended)",
            detail = "Hears whispers and quiet speech. Uses a little of your OpenRouter credit.",
        ) {
            engine = SpeechEngine.CLOUD
            store.saveSpeechEngine(SpeechEngine.CLOUD)
        }
        EngineOption(
            selected = engine == SpeechEngine.PHONE,
            title = "Phone built-in",
            detail = "Free, but ignores whispers and is less accurate.",
        ) {
            engine = SpeechEngine.PHONE
            store.saveSpeechEngine(SpeechEngine.PHONE)
        }
        if (engine == SpeechEngine.CLOUD) {
            OutlinedTextField(
                value = sttModel,
                onValueChange = {
                    sttModel = it
                    store.saveTranscriptionModel(it.trim())
                },
                label = { Text("Transcription model ID") },
                supportingText = { Text("Blank uses $DEFAULT_TRANSCRIPTION_MODEL.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = language,
                onValueChange = {
                    language = it
                    store.saveLanguage(it.trim())
                },
                label = { Text("Spoken language code") },
                supportingText = { Text("For example en, es, fr. Blank lets the model guess, which is less reliable for whispers.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text("Changes to the speech engine apply the next time you start the service.", style = MaterialTheme.typography.bodySmall)

        Text("Speech rate: ${"%.1f".format(rate)}x", style = MaterialTheme.typography.titleSmall)
        Slider(
            value = rate,
            onValueChange = {
                val rounded = Math.round(it * 10f) / 10f
                rate = rounded
                store.saveSpeechRate(rounded)
            },
            valueRange = SettingsStore.MIN_RATE..SettingsStore.MAX_RATE,
            steps = 7,
        )

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = coding,
                onCheckedChange = {
                    coding = it
                    store.saveCodingMode(it)
                },
            )
            Text("Coding Mode (speak punctuation as words)")
        }

        Button(
            onClick = {
                if (board.running) {
                    AssistantService.stop(context)
                } else if (apiKey.isBlank()) {
                    message = "Enter your OpenRouter API key first."
                } else {
                    message = null
                    val missing = requiredPermissions().filterNot { isGranted(context, it) }
                    if (missing.isEmpty()) {
                        AssistantService.start(context)
                    } else {
                        permissionLauncher.launch(missing.toTypedArray())
                    }
                }
            },
            colors = if (board.running) {
                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            } else {
                ButtonDefaults.buttonColors()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp),
        ) {
            Text(
                if (board.running) "Stop background service" else "Start background service",
                fontSize = 20.sp,
            )
        }

        OutlinedButton(
            onClick = {
                val pkg = Uri.parse("package:${context.packageName}")
                val intent = if (batteryUnrestricted) {
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                } else {
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
                }
                try {
                    context.startActivity(intent)
                } catch (e: Exception) {
                    message = "Could not open battery settings on this device."
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (batteryUnrestricted) {
                    "Battery: unrestricted (tap to review)"
                } else {
                    "Request unrestricted battery optimization"
                },
            )
        }

        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Text("Status: ${board.phase}", style = MaterialTheme.typography.titleMedium)
        Text("Rolling buffer (last 30 s):", style = MaterialTheme.typography.titleSmall)
        Text(
            text = board.buffer.ifEmpty { "(empty)" },
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
        )
        Text("Hearing now:", style = MaterialTheme.typography.titleSmall)
        Text(
            text = board.partial.ifEmpty { "(silence)" },
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
        )
        Text("Remaining chunks (${board.queue.size}):", style = MaterialTheme.typography.titleSmall)
        if (board.queue.isEmpty()) {
            Text("(none)", fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        } else {
            board.queue.forEachIndexed { index, chunk ->
                Text("${index + 1}. $chunk", fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            }
        }

        Text("Log", style = MaterialTheme.typography.titleSmall)
        LogPanel(board.log)
    }
}

@Composable
private fun LogPanel(lines: List<String>) {
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .height(260.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .padding(8.dp),
    ) {
        items(lines) { line ->
            Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
    }
}

@Composable
private fun EngineOption(selected: Boolean, title: String, detail: String, onSelect: () -> Unit) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RadioButton(selected = selected, onClick = onSelect)
        Column(modifier = Modifier.padding(top = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}
