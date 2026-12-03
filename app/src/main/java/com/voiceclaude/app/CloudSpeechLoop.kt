package com.voiceclaude.app

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Records the microphone, cuts the stream into utterances with [UtteranceSegmenter], and has each
 * utterance transcribed by a speech model (so whispers are heard). Transcripts are delivered in
 * the order they were spoken. Control methods must be called from the main thread; the
 * [scope] must run on the main thread too.
 */
class CloudSpeechLoop(
    private val handler: Handler,
    private val board: StatusBoard,
    private val listener: RecognizerListener,
    private val scope: CoroutineScope,
    private val transcriber: Transcriber,
    private val settings: () -> AssistantSettings,
    private val useCommunicationSource: () -> Boolean,
) : Recognizer {

    @Volatile private var running = false
    @Volatile private var paused = false
    @Volatile private var rebuild = false
    @Volatile private var ignoreUntil = 0L
    private var captureThread: Thread? = null
    private var worker: Job? = null
    private var queue = Channel<ShortArray>(Channel.UNLIMITED)
    private var lastProblemSpokenAt = 0L

    override fun start() {
        if (running) return
        running = true
        paused = false
        rebuild = false
        val uploads = Channel<ShortArray>(Channel.UNLIMITED)
        queue = uploads
        worker = scope.launch {
            for (pcm in uploads) transcribeOne(pcm)
        }
        captureThread = Thread({ captureLoop(uploads) }, "VoiceClaude-capture").also { it.start() }
    }

    override fun stop() {
        running = false
        queue.close()
        worker?.cancel()
        worker = null
        captureThread?.let {
            try {
                it.join(STOP_JOIN_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        captureThread = null
    }

    override fun pause() {
        paused = true
    }

    override fun resume() {
        ignoreUntil = SystemClock.elapsedRealtime() + RESUME_BLACKOUT_MS
        paused = false
    }

    override fun restart() {
        rebuild = true
    }

    private fun captureLoop(uploads: Channel<ShortArray>) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val segmenter = UtteranceSegmenter(
            sampleRate = SAMPLE_RATE,
            onSpeechStart = { handler.post { if (running) listener.onPartial("(hearing speech...)") } },
            onUtterance = { pcm -> uploads.trySend(pcm) },
        )
        val frame = ShortArray(FRAME_SAMPLES)
        var record: AudioRecord? = null
        var announced = false
        try {
            while (running) {
                if (record == null || rebuild) {
                    rebuild = false
                    record?.let(::release)
                    record = openRecord()
                    if (record == null) {
                        if (!running) break
                        sleepQuietly(RETRY_DELAY_MS)
                        continue
                    }
                    if (!announced) {
                        announced = true
                        handler.post { board.log("Microphone is open; transcribing speech with ${settings().effectiveTranscriptionModel}.") }
                    }
                }
                val read = record.read(frame, 0, frame.size)
                if (read < 0) {
                    // Another app took the microphone (e.g. a phone call), or the route changed.
                    handler.post { board.log("Microphone read failed (code $read); reopening.") }
                    release(record)
                    record = null
                    sleepQuietly(RETRY_DELAY_MS)
                    continue
                }
                if (read == 0) continue
                if (paused || SystemClock.elapsedRealtime() < ignoreUntil) {
                    segmenter.reset()
                    continue
                }
                segmenter.accept(if (read == frame.size) frame else frame.copyOf(read))
            }
        } finally {
            record?.let(::release)
        }
    }

    private fun openRecord(): AudioRecord? {
        val source = if (useCommunicationSource()) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            fatal("This device cannot record 16 kHz audio.")
            return null
        }
        return try {
            val candidate = AudioRecord(
                source,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer * 2, SAMPLE_RATE),
            )
            if (candidate.state != AudioRecord.STATE_INITIALIZED) {
                candidate.release()
                handler.post { board.log("Could not open the microphone; will retry.") }
                return null
            }
            candidate.startRecording()
            if (candidate.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                release(candidate)
                handler.post { board.log("The microphone is busy (another app may be using it); will retry.") }
                return null
            }
            candidate
        } catch (e: SecurityException) {
            fatal("Microphone permission was revoked.")
            null
        } catch (e: IllegalArgumentException) {
            fatal("Could not open the microphone: ${e.message}")
            null
        }
    }

    private fun fatal(message: String) {
        running = false
        handler.post { listener.onFatal(message) }
    }

    private fun release(record: AudioRecord) {
        try {
            record.stop()
        } catch (_: IllegalStateException) {
            // Never started.
        }
        record.release()
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private suspend fun transcribeOne(pcm: ShortArray) {
        listener.onPartial("(transcribing...)")
        val wav = withContext(Dispatchers.Default) {
            WavEncoder.encode(AudioGain.normalize(pcm), SAMPLE_RATE)
        }
        try {
            val raw = transcriber.transcribe(wav, settings())
            val text = TranscriptFilter.clean(raw)
            if (text.isEmpty()) {
                listener.onPartial("")
                board.log("(sound with no words in it, ignored)")
            } else {
                listener.onFinal(text)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AssistantException) {
            problem(e.message ?: "Transcription failed.")
        } catch (e: Exception) {
            problem("Transcription failed.")
        }
    }

    private fun problem(message: String) {
        listener.onPartial("")
        board.log("Transcription error: $message")
        val now = SystemClock.elapsedRealtime()
        if (now - lastProblemSpokenAt >= PROBLEM_SPEAK_INTERVAL_MS) {
            lastProblemSpokenAt = now
            listener.onProblem(message)
        }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 320 // 20 ms
        const val RESUME_BLACKOUT_MS = 350L
        const val RETRY_DELAY_MS = 1_000L
        const val STOP_JOIN_MS = 1_500L
        const val PROBLEM_SPEAK_INTERVAL_MS = 120_000L
    }
}
