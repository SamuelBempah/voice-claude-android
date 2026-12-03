package com.voiceclaude.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.io.File
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground (media playback) service that prepares the pasted text, then reads it aloud one
 * sentence at a time with repeats, so reading carries on with the screen off. Earbud taps:
 * one = pause/resume, two = next sentence, three = previous sentence.
 */
class ReaderService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val board = ReaderBoard.shared
    private var scope: CoroutineScope? = null
    private var engine: ReaderEngine? = null
    private var tts: TtsSpeaker? = null
    private var cloud: CloudSpeaker? = null
    private var media: MediaButtonController? = null
    private var clicks: ClickCounter? = null
    private var prepareJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                engine?.stop()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> return handleControl { it.toggle() }
            ACTION_NEXT -> return handleControl { it.next() }
            ACTION_PREVIOUS -> return handleControl { it.previous() }
            ACTION_REPEAT -> return handleControl { it.repeatNow() }
        }
        if (!promoteToForeground(buildNotification("Preparing text…"))) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) begin()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (started) {
            prepareJob?.cancel()
            engine?.release()
            media?.stop()
            cloud?.shutdown()
            tts?.shutdown()
            scope?.cancel()
            wakeLock?.takeIf { it.isHeld }?.release()
        }
        board.update {
            val finished = it.phase == ReaderPhase.FINISHED
            it.copy(
                running = false,
                phase = if (finished) ReaderPhase.FINISHED else ReaderPhase.IDLE,
                status = if (finished) "Finished." else "",
            )
        }
        started = false
        super.onDestroy()
    }

    private fun handleControl(action: (ReaderEngine) -> Unit): Int {
        engine?.let(action)
        return START_NOT_STICKY
    }

    private fun begin() {
        started = true
        val store = SettingsStore.get(this)
        val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = serviceScope

        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceClaude:reading")
            .apply { acquire() }

        val preview = board.preview
        board.preview = false
        val replaying = !preview && board.replay && board.state.value.sentences.isNotEmpty()
        val saved = if (replaying) board.state.value.sentences else emptyList()
        board.replay = false
        board.update {
            ReaderState(
                running = true,
                phase = ReaderPhase.PREPARING,
                repeats = store.loadReader().repeats,
                status = if (replaying) "" else "Preparing text…",
            )
        }

        val scheduler = HandlerScheduler(handler)
        lateinit var reader: ReaderEngine
        val log: (String) -> Unit = { message -> board.update { it.copy(status = message) } }
        val phoneVoice = TtsSpeaker(
            context = this,
            handler = handler,
            log = log,
            rate = { store.loadReader().rate },
            useCommunicationRoute = { false },
            onSpeakingChanged = { speaking -> if (!speaking) reader.onSpeechDone() },
        )
        tts = phoneVoice
        val readerSettings = store.loadReader()
        val speaker: Speaker = when {
            readerSettings.voiceEngine == VoiceEngine.PHONE -> phoneVoice
            store.load().apiKey.isBlank() -> {
                log("No API key, so the phone voice is used.")
                phoneVoice
            }
            else -> CloudSpeaker(
                handler = handler,
                scope = serviceScope,
                synthesizer = OpenRouterSpeechClient(),
                cache = SpeechCache(File(cacheDir, "speech")),
                config = { store.loadReader().voiceConfig },
                apiKey = { store.load().apiKey },
                rate = { store.loadReader().rate },
                log = log,
                fallback = phoneVoice,
                onDone = { reader.onSpeechDone() },
            ).also { cloud = it }
        }
        reader = ReaderEngine(
            speaker = speaker,
            scheduler = scheduler,
            board = board,
            settings = {
                val current = store.loadReader()
                if (preview) current.copy(repeats = 1, pauseSeconds = 0) else current
            },
            onFinished = { handler.postDelayed({ stopSelf() }, FINISH_LINGER_MS) },
        )
        engine = reader

        val taps = ClickCounter(scheduler) { count ->
            when (count) {
                1 -> reader.toggle()
                2 -> reader.next()
                else -> reader.previous()
            }
        }
        clicks = taps
        media = MediaButtonController(this, handler, EARBUD_DEBOUNCE_MS) { taps.click() }.also { it.start() }

        serviceScope.launch {
            board.state.map { Triple(it.phase, it.index, it.repeat) }.distinctUntilChanged().collect {
                val s = board.state.value
                notificationManager().notify(NOTIFICATION_ID, buildNotification(describe(s)))
            }
        }

        if (replaying) {
            reader.start(saved, moreComing = false)
        } else {
            prepareJob = serviceScope.launch { prepareAndRead(reader, board.pendingText, store, preview) }
        }
    }

    /** Phrases the text part by part (so reading starts after the first part) and feeds the engine. */
    private suspend fun prepareAndRead(reader: ReaderEngine, text: String, store: SettingsStore, preview: Boolean) {
        val chatSettings = store.load()
        val config = store.loadReader().let { if (preview) it.copy(aiPhrasing = false) else it }
        val options = PhraseOptions(spellSymbols = chatSettings.codingMode, explainCode = config.explainCode)
        val parts = TextChunker.chunk(text)
        val phraser = PhrasingClient()
        var warned = false
        for ((i, part) in parts.withIndex()) {
            if (config.aiPhrasing && parts.size > 1) {
                board.update { it.copy(status = "Preparing part ${i + 1} of ${parts.size}…") }
            }
            val sentences = if (config.aiPhrasing) {
                try {
                    phraser.phrase(part, chatSettings, options).ifEmpty { LocalPhraser.phrase(part, options.spellSymbols) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!warned) {
                        warned = true
                        val reason = (e as? AssistantException)?.message ?: "The AI request failed."
                        board.update { it.copy(status = "$reason Reading without AI phrasing.") }
                    }
                    LocalPhraser.phrase(part, options.spellSymbols)
                }
            } else {
                LocalPhraser.phrase(part, options.spellSymbols)
            }
            if (i == 0) reader.start(sentences, moreComing = i < parts.lastIndex) else reader.append(sentences)
        }
        if (parts.isEmpty()) reader.start(emptyList(), moreComing = false) else reader.finishLoading()
        if (!warned) board.update { it.copy(status = "") }
    }

    private fun describe(state: ReaderState): String = when (state.phase) {
        ReaderPhase.PREPARING -> "Preparing text…"
        ReaderPhase.PAUSED -> "Paused at sentence ${state.index + 1} of ${state.sentences.size}"
        ReaderPhase.WAITING -> "Preparing the next part…"
        ReaderPhase.FINISHED -> "Finished"
        else -> "Sentence ${state.index + 1} of ${state.sentences.size}, reading ${state.repeat} of ${state.repeats}"
    }

    private fun notificationManager() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun promoteToForeground(notification: Notification): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (e: Exception) {
        board.update { it.copy(status = "Could not start reading: ${e.message}") }
        false
    }

    private fun buildNotification(status: String): Notification {
        val manager = notificationManager()
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Reading aloud", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while Voice Claude reads your text aloud."
                    setShowBadge(false)
                },
            )
        }
        fun action(code: Int, name: String) = PendingIntent.getService(
            this,
            code,
            Intent(this, ReaderService::class.java).setAction(name),
            PENDING_FLAGS,
        )
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PENDING_FLAGS,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reader)
            .setContentTitle("Reading aloud")
            .setContentText(status)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Pause / Play", action(11, ACTION_TOGGLE))
            .addAction(0, "Next", action(12, ACTION_NEXT))
            .addAction(0, "Stop", action(13, ACTION_STOP))
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "voice_claude_reader"
        private const val NOTIFICATION_ID = 1002
        private const val FINISH_LINGER_MS = 1_500L
        private const val EARBUD_DEBOUNCE_MS = 120L
        private const val PENDING_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        const val ACTION_STOP = "com.voiceclaude.app.reader.STOP"
        const val ACTION_TOGGLE = "com.voiceclaude.app.reader.TOGGLE"
        const val ACTION_NEXT = "com.voiceclaude.app.reader.NEXT"
        const val ACTION_PREVIOUS = "com.voiceclaude.app.reader.PREVIOUS"
        const val ACTION_REPEAT = "com.voiceclaude.app.reader.REPEAT"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, ReaderService::class.java))
        }

        /** Sends a transport command to a running service. */
        fun send(context: Context, action: String) {
            context.startService(Intent(context, ReaderService::class.java).setAction(action))
        }
    }
}
