# Open Skydive for Android

Mobile companion app for [Open Skydive](../README.md) written in Kotlin, Jetpack Compose, and native C++ (`llama.cpp` JNI). It combines Android Accessibility control, screen capture (`MediaProjection`), continuous voice input/TTS, a floating live capsule HUD, cloud vision/reasoning providers, and an in-process `.gguf` inference engine (`arm64-v8a`).

> **Experimental companion client.** Android Accessibility and Screen Capture let the assistant inspect on-screen context and perform gestures across apps. Keep **Step Review** and **Confirm before submit** enabled until you trust a workflow.

## Download prebuilt APK

Prebuilt universal `arm64-v8a` APK (`minSdk 26` / Android 8.0+, tested on Samsung Galaxy F23 `SM-E236B`):

- **GitHub Release:** [android-v0.6.5](https://github.com/jigs1188/open-skydive/releases/tag/android-v0.6.5)
- **Direct APK download:** [open-skydive-android.apk](https://github.com/jigs1188/open-skydive/releases/download/android-v0.6.5/open-skydive-android.apk)
- **Live Galaxy F23 Demo Video (30s):** [open-skydive-android-demo.mp4](https://github.com/jigs1188/open-skydive/releases/download/android-v0.6.5/open-skydive-android-demo.mp4)

Install over USB debugging with ADB:

```sh
adb install -r open-skydive-android.apk
```

## Screenshots

| Assistant & Floating HUD | Provider & Safety Settings |
| --- | --- |
| ![Assistant tab and live floating HUD](../docs/media/android-assistant.png) | ![NVIDIA NIM vision and loop safety settings](../docs/media/android-settings.png) |

| In-App On-Device GGUF | Offline Practice Canvas |
| --- | --- |
| ![In-app On-Device GGUF loader and auto-unload](../docs/media/android-ondevice.png) | ![Offline Practice Canvas for gesture rehearsal](../docs/media/android-lab.png) |

## Features

### 1. Execution & Safety Modes (`AgentCoordinator` / `AgentMode`)
- **Step Review (`GUIDED`)** — Displays the planned coordinate/target and confirmation prompt before dispatching gestures.
- **Auto Agent (`AUTO_AGENT`)** — Continues executing multi-step tasks across apps using screen context + accessibility UI hints until the goal completes or is paused.
- **Watch & Reply (`WATCH_CHAT`)** — Monitors the active conversation thread and composes/sends replies using your saved communication guidelines.
- **Floating HUD (`OverlayControllerService`)** — Lightweight pill overlay over other apps showing current phase, live voice/mic state, and quick stop/approve controls, paired with `AnnotationOverlayView` visual target indicators.
- **Confirm before submit** — Extra checkpoint before final form submissions or send actions.

### 2. Model & Inference Backends (`VisionProvider`)
- **On-Device GGUF (`LOCAL_GGUF`)** — Runs quantized `.gguf` models inside Open Skydive's own process via `llama.cpp` JNI (`LlamaNative` + `LocalGgufEngine`), avoids external-app background kills, imports `.gguf` files into app storage or reads `Downloads/`, and automatically unloads idle models after **15 minutes** (`IDLE_TIMEOUT_MS`) to free RAM.
- **PocketPal AI (`POCKETPAL`)** — Connects to a local OpenAI-compatible server (`http://127.0.0.1:8080/v1`) and discovers loaded models.
- **Cloud Providers (`VisionClient`)** — Supports Google Gemini (`gemini-2.5-flash` / `2.5-flash-lite` / `2.0-flash`), NVIDIA NIM (`integrate.api.nvidia.com/v1`), OpenAI, DeepSeek, OpenRouter, and Custom OpenAI-compatible endpoints with interactive model browsing and live connection tests.

### 3. Permissions Setup (First Launch)
1. **Accessibility Service (`Skydive Accessibility`)** — Reads clickable/editable node geometry (`UiControlHint`) and executes taps, swipes, scrolls, text input, and navigation actions (`back`, `home`, `recents`, `openApp`).
2. **Display Over Other Apps (`SYSTEM_ALERT_WINDOW`)** — Renders the floating capsule HUD and on-screen action markers.
3. **Screen Capture (`MediaProjection`)** — Captures frames via `ScreenCaptureService` when vision models inspect visual layout.
4. **Microphone & Notifications** (`RECORD_AUDIO`, `POST_NOTIFICATIONS`) — Enables hands-free speech commands and foreground service status notifications.

### 4. Offline Practice Canvas (`PracticeCanvasScreen`)
Rehearse instructions and gesture targeting locally inside **The Alpine Journal** theme lab (`Sky`, `Dusk`, `Forest`) without consuming API quota or touching external apps.

## Project Structure

```text
android/app/src/main/
├── AndroidManifest.xml
├── cpp/
│   ├── CMakeLists.txt           # Builds libskydive_llama.so (local or FetchContent llama.cpp)
│   └── llama_jni.cpp            # JNI bridge for GGUF loading & token generation
└── java/ai/valen/openskydive/
    ├── MainActivity.kt
    ├── agent/
    │   ├── ActionParser.kt      # Resilient JSON repair & action normalization
    │   ├── AgentCoordinator.kt  # Step loop, TTS, safety checkpoints, overlay sync
    │   ├── AppRegistry.kt       # Installed launcher app lookup
    │   ├── LlamaNative.kt       # JNI bindings
    │   └── LocalGgufEngine.kt   # GGUF import/discovery & 15-min idle unload timer
    ├── data/ConfigStore.kt      # Persistent provider, safety, and profile settings
    ├── model/Models.kt          # VisionProvider presets, AgentMode, AgentAction
    ├── network/VisionClient.kt  # Gemini & OpenAI-compatible multimodal HTTP clients
    ├── service/
    │   ├── AnnotationOverlayView.kt
    │   ├── OverlayControllerService.kt
    │   ├── ScreenCaptureService.kt
    │   └── SkydiveAccessibilityService.kt
    └── ui/
        ├── MainScreen.kt
        ├── PracticeCanvasScreen.kt
        └── theme/Theme.kt
```

## Build from Source

### Prerequisites
- **JDK 17**
- **Android SDK** (`compileSdk 35`, `minSdk 26`)
- **Android NDK `28.2.13676358`** & **CMake `3.22.1`**
- Internet access on the first native configure so CMake `FetchContent` can check out `ggml-org/llama.cpp` at pinned commit `414ec44fc9d2cb3577891a0d00d0991860e3f0bf` (or pass `-DLLAMA_SRC_DIR=/path/to/llama.cpp` for an offline checkout).

### Run unit tests & build release APK

```sh
cd android
./gradlew testDebugUnitTest assembleRelease
```

The unsigned/debug-signed release APK is emitted at:

```text
android/app/build/outputs/apk/release/app-release.apk
```
