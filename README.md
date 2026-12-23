# SkyPilot — Zero-Server Android Screen Agent (BYOK Gemini + Live Voice)

SkyPilot is a native Android screen-control, visual guidance, and real-time voice agent inspired by OpenAI Skydive. It runs **100% on-device with zero developer servers** by calling Gemini APIs directly using your own Gemini API key (**BYOK**).

## Features
- **Gemini Live Voice Streaming (`gemini-4-live`):** Full-duplex WebSocket streaming (`v1beta` `BidiGenerateContent`) with 16 kHz PCM mic capture (hardware AEC + noise suppression when available), 24 kHz PCM voice playback, instant **barge-in interruption**, live user/model transcripts, preset voices (`Kore`, `Puck`, `Charon`, `Aoede`, `Fenrir`), optional periodic screen-frame sharing, and optional proactive visual responses.
- **Hybrid Live + Computer Use Handoff:** Talk naturally to Gemini Live; for multi-step UI tasks it calls non-blocking tools (`run_screen_task`, `point_and_note`, `open_app`, `go_back`, `clear_notes`, `stop_screen_task`) which trigger the precision mobile `computer_use` agent loop.
- **Act Mode:** Uses Gemini's native mobile `computer_use` tool (`v1/interactions`, `environment: "mobile"`) over Android's `AccessibilityService` to see the screen, open apps, tap, long-press, swipe/drag, type, and navigate.
- **Guide Mode:** Draws Skydive-style glowing pointers and callout notes directly on top of apps using `point_and_note` without touching anything for you.
- **Floating HUD Overlay:** Draggable pill over any app with **Start Live Voice**, **Mute/Unmute**, one-shot voice (`SpeechRecognizer`), text prompt input, `ACT`/`GUIDE` toggle, live intent ticker, step counter, and **Stop** control.
- **BYOK Security & Safety:**
  - API key encrypted at rest with **AES-256-GCM in the Android Keystore** (excluded from backups) and sent only to `generativelanguage.googleapis.com`.
  - `enable_prompt_injection_detection: true` enabled by default.
  - Honors Gemini `safety_decision: require_confirmation` and `blocked`, plus local sensitive-intent confirmation (`delete`, `pay`, `send message`, etc.).
  - Custom `yield_to_user` tool for passwords, 2FA, or payments, plus blocked app package/keyword filter.
  - **Hardware Kill Switch:** Double-press **Volume Down** anytime while running (or during Live Voice) to stop immediately.
- **R8 Release Shrinking:** Release builds enable `isMinifyEnabled = true` and `isShrinkResources = true` with tuned ProGuard rules in `app/proguard-rules.pro`.

## Requirements
- Android 11+ (`minSdk 30` — required for `AccessibilityService.takeScreenshot()`).
- Your own Gemini API key from [Google AI Studio](https://aistudio.google.com/apikey).

## Setup on Device
1. Install `app-release.apk` (smaller R8-shrunk APK, debug-signed for easy sideloading; swap in your own release keystore before publishing) or `app-debug.apk`.
2. Open **SkyPilot** → **Settings** → paste your Gemini API key → **Save Key** → **Test Key**.
3. On the **Pilot** tab, enable:
   - **Accessibility Service** → *SkyPilot Screen Agent* (Android 13+ sideloaded apps: open **App Info → ⋮ → Allow restricted settings** first)
   - **Display Over Other Apps**
   - **Microphone** (required for **Gemini Live Voice** and HUD voice input)
   - **Notifications** (quick Stop button in notification shade)
4. Tap **Launch Floating HUD** or **Start Live Voice**.

## Build from Source
```bash
gradle testDebugUnitTest assembleDebug assembleRelease
```
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- Shrunk Release APK: `app/build/outputs/apk/release/app-release.apk`
