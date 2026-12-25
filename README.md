# Skydive AI

Skydive AI is a Kotlin/Jetpack Compose Android app for silent, user-started voice and text automation. It never uses text-to-speech or plays voice responses. The app combines accessibility UI data, optional screenshots, cloud/local model routing, and a built-in offline command fallback.

## Build and download the debug APK

Push this project to GitHub, then open **Actions → Build debug APK**. The workflow runs `gradle assembleDebug --stacktrace` with JDK 21 and Gradle 8.9. Download **skydive-ai-debug-apk** from the completed run's Artifacts section. The artifact is an unsigned debug APK, not a Play Store release.

## Install and enable permissions

1. Install `app-debug.apk` on an Android 10 (API 29) or newer device.
2. Open Skydive AI and grant **Display over other apps**, **Microphone**, and **Notifications** when requested.
3. Enable **Skydive screen control** under Android **Settings → Accessibility → Downloaded apps/Installed services**. This access is required to read visible controls, capture screenshots, and perform gestures.
4. Return to Skydive AI and start the floating overlay. Enter a text task or press **Mic** and speak a command. **STOP** cancels the current task; **Guide** mode displays suggestions without executing actions.

Accessibility and overlay access are powerful permissions. Keep automation user-initiated, review the task and the live action log, and stop it if the screen or requested action is unexpected.

## AI configuration

- **Auto** uses the selected online provider when Android reports a validated internet connection, then tries the selected offline engine if cloud access fails.
- **Online** requires a configured provider, API key, and internet connection. Supported providers are Gemini, OpenAI, and OpenRouter.
- **Offline** uses an OpenAI-compatible local server or an imported MediaPipe `.task`/`.bin` language model. Without a working local engine, built-in commands support `open <app>`, `back`, `home`, `scroll up`, `scroll down`, and `tap <label>`.
- For Termux `llama-server`, run a compatible server on the phone at `http://127.0.0.1:8080/v1/chat/completions` and set its model ID in AI Settings. Use a model/server that accepts the OpenAI chat-completions format; screenshot vision requires a vision-capable server/model and can be disabled in Settings.
- The screenshot coordinate grid and screenshot-to-model vision transmission are independently configurable. API keys and settings are stored in app-private preferences.

Models can misread custom 3D interfaces and perform unintended actions; complex workflows are best run in Guide mode first. The app re-observes the screen after each action, retains up to eight recent action/screen-change summaries, and stops at the configured step limit.
