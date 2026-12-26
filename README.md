# Phone AI

First-version Android assistant for **your own phone**. Talk or type in English. After you grant official Android permissions, it can open apps, read on-screen text, tap, scroll, type into a focused field, and open settings or URLs.

This is **not** malware, spyware, or a hidden controller. Android will **never** give a third-party app unrestricted “god mode.” The supported, legal path is the same class of APIs used by tools like Tasker and Google Assistant:

- **Accessibility** (primary): read the window node tree and perform user-requested actions
- **MediaProjection** (optional): screen capture **only** after you tap Allow on the system dialog
- A **visible** notification while assistance is running

## What it can do

- Voice input (`SpeechRecognizer`) and spoken replies (`TextToSpeech`)
- Text chat
- Open apps by name
- Read / summarize what’s on screen (Accessibility text)
- Tap a control by name, scroll, Home, Back, Recents, notifications shade
- Type into a focused text field **when you ask**
- Open Wi‑Fi, Bluetooth, and system settings
- Web search, maps, and URLs
- Open the **dialer** with a number (`ACTION_DIAL` — it does not place silent calls)
- Optional OpenAI-compatible cloud planner if **you** paste an API key in Settings (empty by default)

## What it cannot do

- Run hidden, capture without consent, or silently log passwords
- Bypass lock screen, PIN, biometrics, banking protections, DRM, or other apps’ security
- Device-admin / device-owner / root control (not used and not needed)
- Control every app the same way: some screens expose little or no Accessibility data
- Work fully without permissions you turn on yourself

## Open in Android Studio

1. Install [Android Studio](https://developer.android.com/studio) (Koala / Ladybug or newer is fine).
2. **File → Open** and choose this folder: `phone-ai` (the directory that contains `settings.gradle.kts`).
3. Let Gradle sync. If the Gradle wrapper JAR is missing, Android Studio will offer to generate the wrapper; accept that, or use **File → New → New Project** wrapper generation on this existing project.
4. Select an emulator (API 26+) or a physical device with **USB debugging**.
5. Run **app** (green play button).

Gradle files are already in the repo (`settings.gradle.kts`, `build.gradle.kts`, `app/build.gradle.kts`, `gradle/wrapper/gradle-wrapper.properties`). Sync from Android Studio if `gradlew` is not yet executable on your machine.

## Grant Accessibility

On the phone or emulator:

1. Open **Settings → Accessibility**
2. Find **Phone AI**
3. Turn it **on** and confirm the system prompt

You can also start from the in-app onboarding button **Open Accessibility settings**.

Turn it off the same way whenever you want.

## Other permissions (onboarding screen)

| Permission | Why |
| --- | --- |
| Microphone | Speak commands |
| Notifications (Android 13+) | Persistent “Phone AI is running” status |
| Display over other apps | Optional floating mic bubble |
| Screen capture | Optional; system consent dialog only |

Permission denial is handled with a short explanation in chat. The app does not crash if a permission is off.

## Optional cloud LLM

Settings → **API key (optional)**. Defaults:

- Base URL: `https://api.openai.com/v1`
- Model: `gpt-4o-mini`

Leave the key empty to stay **fully local** (rule-based intents). **Never** commit a key. None is hardcoded.

## Build an APK

In Android Studio: **Build → Build Bundle(s) / APK(s) → Build APK(s)**.

Or after a successful wrapper sync:

```text
gradlew.bat assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

## Privacy

- Accessibility is used to help **you** with tasks you request, not to hide a logger.
- The service is labeled **Phone AI**, `exported=false`, and described in the Accessibility settings screen.
- Typing fills a field you asked to fill. It does **not** record keystrokes or passwords in the background.
- Screen capture does not start until you accept the Android MediaProjection dialog.
- Chat stays on the device unless you add an API key, in which case the current request and a snippet of on-screen text are sent to **your** chosen endpoint.
- No device-admin, no root, no lock-screen bypass.

## Project layout

```text
phone-ai/
  app/src/main/java/com/phoneai/assistant/
    MainActivity.kt
    ui/            Chat, onboarding, settings, theme
    voice/         SpeechRecognizer + TTS
    agent/         Intent parser, optional LLM planner, loop
    accessibility/ AccessibilityService + node dump/tap/type
    skills/        Local executors (intents + a11y)
    data/          Settings (DataStore) + permission helpers
    capture/       Optional MediaProjection consent
    overlay/       Floating mic bubble
    service/       Visible foreground notification
```

Application id: `com.phoneai.assistant`  
minSdk 26 · target/compile 35 · Kotlin · Jetpack Compose · Material 3
