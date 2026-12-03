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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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

private fun assistantPermissions(): List<String> = buildList {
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
    var model by remember { mutableStateOf(initial.model) }
    var coding by remember { mutableStateOf(initial.codingMode) }
    var tab by rememberSaveable { mutableIntStateOf(0) }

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
            value = model,
            onValueChange = {
                model = it
                store.saveModel(it.trim())
            },
            label = { Text("AI model ID (phrasing and answers)") },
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

        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Reader") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Assistant") })
        }

        if (tab == 0) {
            ReaderTab(
                store = store,
                apiKey = apiKey,
                coding = coding,
                onCodingChange = {
                    coding = it
                    store.saveCodingMode(it)
                },
            )
        } else {
            AssistantTab(
                store = store,
                apiKey = apiKey,
                coding = coding,
                onCodingChange = {
                    coding = it
                    store.saveCodingMode(it)
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderTab(
    store: SettingsStore,
    apiKey: String,
    coding: Boolean,
    onCodingChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val initial = remember { store.loadReader() }
    var text by rememberSaveable { mutableStateOf("") }
    var ai by remember { mutableStateOf(initial.aiPhrasing) }
    var explain by remember { mutableStateOf(initial.explainCode) }
    var repeats by remember { mutableIntStateOf(initial.repeats) }
    var rate by remember { mutableFloatStateOf(initial.rate) }
    var pause by remember { mutableFloatStateOf(initial.pauseSeconds.toFloat()) }
    var voiceEngine by remember { mutableStateOf(initial.voiceEngine) }
    var voiceModel by remember { mutableStateOf(initial.voiceModel) }
    var voice by remember { mutableStateOf(initial.voice) }
    var message by remember { mutableStateOf<String?>(null) }

    val state by ReaderBoard.shared.state.collectAsStateWithLifecycle()
    val assistant by StatusBoard.shared.state.collectAsStateWithLifecycle()

    // Reading continues whether or not the notification permission is granted.
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        ReaderService.start(context)
    }

    fun startService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isGranted(context, Manifest.permission.POST_NOTIFICATIONS)
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            ReaderService.start(context)
        }
    }

    fun startReading() {
        when {
            assistant.running -> message = "Stop the background assistant first (Assistant tab)."
            text.isBlank() -> message = "Paste or type some text first."
            ai && apiKey.isBlank() -> message = "Enter your OpenRouter key above, or turn off AI phrasing."
            else -> {
                message = null
                ReaderBoard.shared.pendingText = text
                ReaderBoard.shared.replay = false
                startService()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Text to read aloud") },
            minLines = 6,
            maxLines = 12,
            modifier = Modifier.fillMaxWidth(),
        )
        if (text.isNotEmpty() && !state.running) {
            OutlinedButton(onClick = { text = "" }) { Text("Clear text") }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = ai,
                onCheckedChange = {
                    ai = it
                    store.saveReaderAi(it)
                },
            )
            Text("AI phrasing (reads tables, lists, numbers and symbols properly)")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = coding, onCheckedChange = onCodingChange)
            Text("Read punctuation and symbols aloud")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(
                checked = explain,
                onCheckedChange = {
                    explain = it
                    store.saveReaderExplainCode(it)
                },
            )
            Text("Explain code snippets after reading them (needs AI phrasing)")
        }

        Text("Voice", style = MaterialTheme.typography.titleSmall)
        EngineOption(
            selected = voiceEngine == VoiceEngine.CLOUD,
            title = "Natural voice (recommended)",
            detail = "Human-sounding, through OpenRouter. Costs a few cents per hour of text; each sentence is paid for once, however many times it repeats.",
        ) {
            voiceEngine = VoiceEngine.CLOUD
            store.saveVoiceEngine(VoiceEngine.CLOUD)
        }
        EngineOption(
            selected = voiceEngine == VoiceEngine.PHONE,
            title = "Phone voice",
            detail = "Free and works offline, but sounds robotic.",
        ) {
            voiceEngine = VoiceEngine.PHONE
            store.saveVoiceEngine(VoiceEngine.PHONE)
        }
        if (voiceEngine == VoiceEngine.CLOUD) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VOICE_PRESETS.forEach { (label, preset) ->
                    FilterChip(
                        selected = voiceModel.trim() == preset.model && voice.trim() == preset.voice,
                        onClick = {
                            voiceModel = preset.model
                            voice = preset.voice
                            store.saveVoiceModel(preset.model)
                            store.saveVoice(preset.voice)
                        },
                        label = { Text(label) },
                    )
                }
            }
            OutlinedTextField(
                value = voiceModel,
                onValueChange = {
                    voiceModel = it
                    store.saveVoiceModel(it.trim())
                },
                label = { Text("Voice model ID") },
                supportingText = { Text("Blank uses $DEFAULT_VOICE_MODEL (Kokoro, the cheapest). Browse openrouter.ai/models for text-to-speech models.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = voice,
                onValueChange = {
                    voice = it
                    store.saveVoice(it.trim())
                },
                label = { Text("Voice name") },
                supportingText = { Text("Blank uses $DEFAULT_VOICE. Voice names depend on the model.") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (!state.running) {
            OutlinedButton(
                onClick = {
                    when {
                        assistant.running -> message = "Stop the background assistant first (Assistant tab)."
                        voiceEngine == VoiceEngine.CLOUD && apiKey.isBlank() -> message = "Enter your OpenRouter key above to hear the natural voice."
                        else -> {
                            message = null
                            ReaderBoard.shared.pendingText = "This is how I will sound when I read your text. Tables, lists and numbers will be read out clearly."
                            ReaderBoard.shared.preview = true
                            ReaderBoard.shared.replay = false
                            startService()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Test voice")
            }
        }

        Text("Repeat each sentence", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..ReaderSettings.MAX_REPEATS).forEach { n ->
                FilterChip(
                    selected = repeats == n,
                    onClick = {
                        repeats = n
                        store.saveReaderRepeats(n)
                    },
                    label = { Text(if (n == 1) "1 time" else "$n times") },
                )
            }
        }

        Text("Reading speed: ${"%.2f".format(rate)}x", style = MaterialTheme.typography.titleSmall)
        Slider(
            value = rate,
            onValueChange = {
                val rounded = Math.round(it * 20f) / 20f
                rate = rounded
                store.saveReaderRate(rounded)
            },
            valueRange = ReaderSettings.MIN_RATE..ReaderSettings.MAX_RATE,
            steps = 13,
        )

        Text("Typing pause after each sentence: ${pause.toInt()} s", style = MaterialTheme.typography.titleSmall)
        Slider(
            value = pause,
            onValueChange = {
                val rounded = Math.round(it).toFloat()
                pause = rounded
                store.saveReaderPause(rounded.toInt())
            },
            valueRange = 0f..ReaderSettings.MAX_PAUSE_SECONDS.toFloat(),
            steps = ReaderSettings.MAX_PAUSE_SECONDS - 1,
        )

        if (!state.running) {
            Button(
                onClick = { startReading() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp),
            ) {
                Text("Start reading", fontSize = 20.sp)
            }
            if (state.sentences.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        if (assistant.running) {
                            message = "Stop the background assistant first (Assistant tab)."
                        } else {
                            message = null
                            ReaderBoard.shared.replay = true
                            startService()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Read the last text again (no AI cost)")
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { ReaderService.send(context, ReaderService.ACTION_PREVIOUS) }) { Text("Prev") }
                OutlinedButton(onClick = { ReaderService.send(context, ReaderService.ACTION_TOGGLE) }) {
                    Text(if (state.phase == ReaderPhase.PAUSED) "Play" else "Pause")
                }
                OutlinedButton(onClick = { ReaderService.send(context, ReaderService.ACTION_REPEAT) }) { Text("Again") }
                OutlinedButton(onClick = { ReaderService.send(context, ReaderService.ACTION_NEXT) }) { Text("Next") }
            }
            Button(
                onClick = { ReaderService.send(context, ReaderService.ACTION_STOP) },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Text("Stop reading", fontSize = 18.sp)
            }
        }

        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.status.isNotEmpty()) Text(state.status, style = MaterialTheme.typography.bodyMedium)

        if (state.sentences.isNotEmpty()) {
            val total = state.sentences.size
            val current = state.sentences.getOrNull(state.index)
            val label = when (state.phase) {
                ReaderPhase.FINISHED -> "Finished: $total sentences"
                ReaderPhase.IDLE -> "$total sentences ready"
                else -> "Sentence ${state.index + 1} of $total, reading ${state.repeat} of ${state.repeats}" +
                    if (state.phase == ReaderPhase.PAUSED) " (paused)" else ""
            }
            Text(label, style = MaterialTheme.typography.titleSmall)
            if (current != null && state.running) {
                Text(current.text, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            }
            SentenceList(state.sentences, state.index, state.running)
        }

        Text(
            "Earbuds: tap once to pause or resume, twice for the next sentence, three times for the previous one. " +
                "Reading continues with the screen off.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun SentenceList(sentences: List<Sentence>, current: Int, active: Boolean) {
    val listState = rememberLazyListState()
    LaunchedEffect(current) {
        if (active && current in sentences.indices) listState.animateScrollToItem(current)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        itemsIndexed(sentences) { index, sentence ->
            val isCurrent = active && index == current
            Text(
                text = "${index + 1}. " + when (sentence.kind) {
                    SentenceKind.CODE -> "[code] "
                    SentenceKind.NOTE -> "[note] "
                    SentenceKind.TEXT -> ""
                } + sentence.text,
                fontSize = 14.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun AssistantTab(
    store: SettingsStore,
    apiKey: String,
    coding: Boolean,
    onCodingChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val initial = remember { store.load() }

    var trigger by remember { mutableStateOf(initial.trigger) }
    var rate by remember { mutableFloatStateOf(initial.speechRate) }
    var engine by remember { mutableStateOf(initial.speechEngine) }
    var sttModel by remember { mutableStateOf(initial.transcriptionModel) }
    var language by remember { mutableStateOf(initial.language) }
    var message by remember { mutableStateOf<String?>(null) }
    var batteryUnrestricted by remember { mutableStateOf(isBatteryUnrestricted(context)) }

    val board by StatusBoard.shared.state.collectAsStateWithLifecycle()
    val reader by ReaderBoard.shared.state.collectAsStateWithLifecycle()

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

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Listens in the background, hears a trigger phrase, and speaks the AI's answer in short chunks.",
            style = MaterialTheme.typography.bodyMedium,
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

        Text("Answer speech rate: ${"%.1f".format(rate)}x", style = MaterialTheme.typography.titleSmall)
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
            Switch(checked = coding, onCheckedChange = onCodingChange)
            Text("Coding Mode (speak punctuation as words)")
        }

        Button(
            onClick = {
                if (board.running) {
                    AssistantService.stop(context)
                } else if (reader.running) {
                    message = "Stop reading first (Reader tab)."
                } else if (apiKey.isBlank()) {
                    message = "Enter your OpenRouter API key first."
                } else {
                    message = null
                    val missing = assistantPermissions().filterNot { isGranted(context, it) }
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
private fun EngineOption(selected: Boolean, title: String, detail: String, onSelect: () -> Unit) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RadioButton(selected = selected, onClick = onSelect)
        Column(modifier = Modifier.padding(top = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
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
        itemsIndexed(lines) { _, line ->
            Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        }
    }
}
