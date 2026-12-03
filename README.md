# Voice Claude

A hands-free, background voice assistant for Android that talks to the Anthropic Messages API.
It keeps listening with the screen off, speaks short answer chunks through your Bluetooth earbuds,
and lets you advance by voice or with a silent earbud tap.

## Get the APK (no Android Studio needed)

1. Push to GitHub. The **Build APK** workflow runs on every push (or run it manually from the
   *Actions* tab).
2. Open the finished run and download the **voice-claude-apk** artifact (a zip containing
   `app-debug.apk`).
3. Copy `app-debug.apk` to your phone and install it (allow "install unknown apps" if asked).

## First run

1. Enter your Anthropic API key (stored with `EncryptedSharedPreferences`).
2. Tap **Start background service** and grant microphone, notification and Bluetooth permissions.
3. Tap **Request unrestricted battery optimization** and allow it, so Android does not stop the
   service while the phone is locked. Some phones also need *Battery -> Unrestricted* in system
   app settings.
4. Connect your earbuds first for Bluetooth routing; if they connect later the route is applied
   automatically.

## How it works

| State | Behaviour |
|---|---|
| A. Listening | Final speech results are appended to a rolling 30-second buffer. |
| B. Trigger | Saying the trigger phrase (default `go ahead`) or tapping the earbud sends the buffer to Claude. The reply is split on `\|\|\|` into a queue and chunk 1 is spoken. |
| C. Advancing | Buffering pauses. The trigger phrase, `next`, or an earbud tap speaks the next chunk. When the queue is empty you are back in A. |
| Reset | A short utterance (3 words or fewer) containing `clear` or `reset` wipes buffer and queue. Longer sentences containing those words are ignored on purpose. |

Models: Haiku 4.5 (`claude-haiku-4-5-20251001`, fast) or Sonnet 4 (`claude-sonnet-4-20250514`).
**Coding Mode** asks Claude to spell symbols as words (`{` becomes "open curly brace").

## Notes and limitations

- Speech recognition uses Android's `SpeechRecognizer` (normally Google's service). Many devices
  need internet for it; an offline language pack may allow offline use.
- Recognition is paused while the phone is speaking so it does not hear itself, so you cannot
  interrupt a chunk by voice. Tap the earbud to skip ahead.
- Some devices play a short beep each time the recognizer restarts. This is a system sound that
  apps cannot reliably disable.
- Each query is independent; Claude does not see earlier questions.
- Voice transcripts and your API key are sent only to `api.anthropic.com`.

## Build locally

```
./gradlew assembleDebug      # APK at app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest  # state-machine tests
```

Requires JDK 17 and the Android SDK (compileSdk 34). Stack: AGP 8.5.2, Kotlin 1.9.24,
Gradle 8.9, Jetpack Compose (BOM 2024.06.00), minSdk 26, targetSdk 34.
