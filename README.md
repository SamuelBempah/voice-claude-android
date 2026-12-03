# Voice Claude

Two tools in one Android app, both using your [OpenRouter](https://openrouter.ai) credits (pay-as-you-go, no Anthropic API key needed):

- **Reader**: paste or type text and it reads it to you sentence by sentence, slowly, repeating each sentence up to three times, with a pause for you to type. An AI model rewrites tables, lists, numbers, URLs and symbols so they sound right.
- **Assistant**: a hands-free background voice assistant that listens (even whispers), and speaks the AI's answer in short chunks.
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

## Reader

1. Enter your OpenRouter key, open the **Reader** tab, paste text and tap **Start reading**.
2. Each sentence is spoken up to 3 times (choose 1, 2 or 3) at your reading speed (0.5x to 1.2x, default 0.75x), then it waits for the *typing pause* (0 to 8 s) before the next sentence.
3. **AI phrasing** rewrites the text into short sentences without changing ordinary wording. Tables become "Table with 3 columns: Name, Age, City." then "Row 1: Name is Alice, Age is 30, ...". Lists become "Item 1: ...", headings "Heading: ...", and numbers, dates, URLs and code are made speakable. Turn on **Read punctuation and symbols aloud** to hear commas, brackets and underscores spelled out so you can type exactly what you hear.
4. Long texts are prepared part by part, so reading starts after the first part. If the AI request fails, reading continues with a built-in splitter that also handles tables and bullet lists.
5. Reading runs as a foreground service, so it continues with the screen off. **Earbuds:** one tap = pause or resume, two taps = next sentence, three taps = previous sentence. The notification and the app also have Pause, Next, Again, Prev and Stop buttons.
6. **Voice.** The default is a *natural voice* generated through OpenRouter's text-to-speech endpoint (`/audio/speech`) with `hexgrad/kokoro-82m`, one of the cheapest neural voices listed (well under a dollar per million characters, so a few cents per hour of text). Pick a voice preset or type any model and voice name; **Test voice** plays a short sample. Each sentence is synthesised once and cached on the phone, so the repeats and "Read again" cost nothing, and the next sentence is fetched while the current one plays. If the voice service fails (no credit, no connection, unknown voice), the phone's own voice takes over so reading never stops. Choose **Phone voice** for a free, offline, robotic voice.
7. **Read the last text again** replays the prepared sentences without calling the AI.

### Code snippets

Paste code (ideally in ``` fences) and the Reader announces "Code snippet in Python.", reads it **line by line so you can type along**, then says "End of snippet." Every symbol is named, nested lines start with "indent 2,", empty lines are "blank line", and identifiers say their casing ("camel case get user name", "snake case max retries"). Code lines are repeated and followed by your typing pause like normal sentences. With **Explain code snippets** on (and AI phrasing), a short plain-English explanation follows; it is read once, with no typing pause. Without AI phrasing the app still reads the code, but cannot explain it. Explanation quality depends on the chat model you pick.

## Speech recognition for the Assistant (hears whispers)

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

## How the Assistant works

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
