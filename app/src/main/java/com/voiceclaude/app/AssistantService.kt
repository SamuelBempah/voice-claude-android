package com.voiceclaude.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground service (microphone type) that keeps listening while the screen is off and wires
 * together speech recognition, the state machine, the model, text-to-speech, Bluetooth routing and
 * earbud button capture.
 */
class AssistantService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val board = StatusBoard.shared
    private var scope: CoroutineScope? = null
    private var engine: AssistantEngine? = null
    private var speech: Recognizer? = null
    private var tts: TtsSpeaker? = null
    private var router: BluetoothRouter? = null
    private var media: MediaButtonController? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var started = false

    private val tick = object : Runnable {
        override fun run() {
            engine?.tick()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // A headset connected or disconnected: re-route shortly after the system settles.
            handler.removeCallbacks(reroute)
            handler.postDelayed(reroute, REROUTE_DELAY_MS)
        }
    }

    private val reroute = Runnable {
        val activeRouter = router ?: return@Runnable
        board.log(activeRouter.enable())
        speech?.restart()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TRIGGER -> {
                engine?.onButton()
                return START_NOT_STICKY
            }
        }
        if (!promoteToForeground(buildNotification("Starting…"))) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) begin()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (started) {
            runCatching { unregisterReceiver(bluetoothReceiver) }
            speech?.stop()
            media?.stop()
            tts?.shutdown()
            engine?.stop()
            router?.release()
            scope?.cancel()
            wakeLock?.takeIf { it.isHeld }?.release()
            board.log("Service stopped.")
        }
        board.update { it.copy(running = false, phase = "Stopped", partial = "", queue = emptyList()) }
        started = false
        super.onDestroy()
    }

    private fun begin() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            board.log("Microphone permission is missing; cannot start.")
            stopSelf()
            return
        }
        started = true
        val store = SettingsStore.get(this)
        val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = serviceScope

        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceClaude:listening")
            .apply { acquire() }

        val audioRouter = BluetoothRouter(this)
        router = audioRouter
        board.log(audioRouter.enable())

        val speaker = TtsSpeaker(
            context = this,
            handler = handler,
            log = board::log,
            rate = { store.load().speechRate },
            useCommunicationRoute = { audioRouter.routed },
            onSpeakingChanged = { speaking ->
                if (speaking) speech?.pause() else speech?.resume()
            },
        )
        tts = speaker

        val assistant = AssistantEngine(
            scope = serviceScope,
            backend = OpenRouterClient(),
            speaker = speaker,
            settings = { store.load() },
            board = board,
        )
        engine = assistant

        val recognizerListener = object : RecognizerListener {
            override fun onPartial(text: String) {
                // A command at the end of the partial text was handled immediately; cut the
                // utterance so its final result is not processed a second time.
                if (assistant.onPartial(text)) speech?.restart()
            }

            override fun onFinal(text: String) = assistant.onFinalUtterance(text)

            override fun onFatal(message: String) {
                board.log(message)
                speaker.speak(message)
                stopSelf()
            }

            override fun onProblem(message: String) = speaker.speak(message)
        }
        val chosen = store.load().speechEngine
        speech = if (chosen == SpeechEngine.CLOUD) {
            board.log("Speech recognition: OpenRouter transcription (hears whispers).")
            CloudSpeechLoop(
                handler = handler,
                board = board,
                listener = recognizerListener,
                scope = serviceScope,
                transcriber = TranscriptionClient(),
                settings = { store.load() },
                useCommunicationSource = { audioRouter.routed },
            )
        } else {
            board.log("Speech recognition: phone built-in (free, ignores quiet speech).")
            SpeechLoop(context = this, handler = handler, board = board, listener = recognizerListener)
        }

        media = MediaButtonController(this, handler) { assistant.onButton() }.also { it.start() }

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(this, bluetoothReceiver, filter, ContextCompat.RECEIVER_EXPORTED)

        serviceScope.launch {
            board.state.map { it.phase }.distinctUntilChanged().collect { phase ->
                if (phase != "Stopped") notificationManager().notify(NOTIFICATION_ID, buildNotification(phase))
            }
        }

        assistant.start()
        speech?.start()
        handler.postDelayed(tick, TICK_MS)
        speaker.speak("Voice Claude is listening.")
    }

    private fun notificationManager() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun promoteToForeground(notification: Notification): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (e: Exception) {
        board.log("Could not start the foreground service: ${e.message}")
        false
    }

    private fun buildNotification(status: String): Notification {
        val manager = notificationManager()
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Voice assistant", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while Voice Claude is listening in the background."
                    setShowBadge(false)
                },
            )
        }
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PENDING_FLAGS,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, AssistantService::class.java).setAction(ACTION_STOP),
            PENDING_FLAGS,
        )
        val send = PendingIntent.getService(
            this,
            2,
            Intent(this, AssistantService::class.java).setAction(ACTION_TRIGGER),
            PENDING_FLAGS,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mic)
            .setContentTitle("Voice Claude is listening")
            .setContentText(status)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Send / Next", send)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "voice_claude_listening"
        private const val NOTIFICATION_ID = 1001
        private const val TICK_MS = 1_000L
        private const val REROUTE_DELAY_MS = 1_500L
        private const val PENDING_FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        private const val ACTION_STOP = "com.voiceclaude.app.action.STOP"
        private const val ACTION_TRIGGER = "com.voiceclaude.app.action.TRIGGER"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, AssistantService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AssistantService::class.java))
        }
    }
}
