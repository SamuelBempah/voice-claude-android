# Voice Claude

A hands-free, background voice assistant for Android that sends what you say to a model on [OpenRouter](https://openrouter.ai) (pay-as-you-go credits, no Anthropic API key needed).
It keeps listening with the screen off, speaks short answer chunks through your Bluetooth earbuds,
and lets you advance by voice or with a silent earbud tap.

## Get the APK (no Android Studio needed)

1. Push to GitHub. The **Build APK** workflow runs on every push (or run it manually from the
   *Actions* tab).
2. Open the finished run and download the **voice-claude-apk** artifact (a zip containing
   `app-debug.apk`).
3. Copy `app-debug.apk` to your phone and install it (allow "install unknown apps" if asked).

## First run

1. Create a key at openrouter.ai/keys and enter it in the app (stored with `EncryptedSharedPreferences`). Your OpenRouter credits pay for usage.
2. Tap **Start background service** and grant microphone, notification and Bluetooth permissions.
3. Tap **Request unrestricted battery optimization** and allow it, so Android does not stop the
   service while the phone is locked. Some phones also need *Battery -> Unrestricted* in system
   app settings.
4. Connect your earbuds first for Bluetooth routing; if they connect later the route is applied
   automatically.

## Speech recognition (hears whispers)

Android's built-in recogniser ignores quiet speech, so the default engine is **OpenRouter
transcription**: the app records the microphone itself, detects speech relative to the room's
noise level (a whisper only has to be louder than the background), boosts quiet audio, and sends
each utterance to a speech model through OpenRouter's `/audio/transcriptions` endpoint. The
default model is `openai/whisper-large-v3`; any transcription model ID from openrouter.ai/models
can be typed in. Set the spoken language (default `en`) for the best accuracy on whispers.

- Costs a little OpenRouter credit per second of speech; only detected speech is uploaded.
- Adds about 1 to 2 seconds between you speaking and the app reacting, plus network time.
- Choose **Phone built-in** in the app for a free engine with no uploads, at lower accuracy.
- Speech-model quirks such as "Thank you." on near-silence are filtered out.

## How it works

| State | Behaviour |
|---|---|
| A. Listening | Final speech results are appended to a rolling 30-second buffer. |
| B. Trigger | Saying the trigger phrase (default `go ahead`) or tapping the earbud sends the buffer to the model. The reply is split on `\|\|\|` into a queue and chunk 1 is spoken. |
| C. Advancing | Buffering pauses. The trigger phrase, `next`, or an earbud tap speaks the next chunk. When the queue is empty you are back in A. |
| Reset | A short utterance (3 words or fewer) containing `clear` or `reset` wipes buffer and queue. Longer sentences containing those words are ignored on purpose. |

Model: type any OpenRouter model ID (default `openai/gpt-4o-mini`; presets for a few cheap, fast models).
Small fast models suit meetings; use a stronger one for hard coding questions. **Coding Mode** asks the model to spell symbols as words (`{` becomes "open curly brace").

## Notes and limitations

- The optional phone engine uses Android's `SpeechRecognizer` (normally Google's service).
- Listening is paused while the phone is speaking so it does not hear itself, so you cannot
  interrupt a chunk by voice. Tap the earbud to skip ahead.
- With the phone engine, some devices beep each time the recognizer restarts. The OpenRouter engine does not.
- Each query is independent; the model does not see earlier questions.
- Recorded speech (OpenRouter engine), transcripts and your API key are sent only to `openrouter.ai`, which forwards the text to the model provider you choose.

## Build locally

```
./gradlew assembleDebug      # APK at app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest  # state-machine tests
```

Requires JDK 17 and the Android SDK (compileSdk 34). Stack: AGP 8.5.2, Kotlin 1.9.24,
Gradle 8.9, Jetpack Compose (BOM 2024.06.00), minSdk 26, targetSdk 34.
