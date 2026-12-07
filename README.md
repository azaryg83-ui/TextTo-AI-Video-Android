# Text to AI Video Android

Independent Android project. Package: `ro.azaryg.texttoaivideo`.

## Current milestone: 0.1.0-alpha01 — Android foundation

Implemented:
- Native Android app shell using Kotlin and Jetpack Compose.
- Romanian first-screen text input.
- Deterministic sentence segmentation prototype that stores exact, contiguous source substrings and character offsets (including whitespace separators).
- Unit tests for empty input, exact source preservation, newline preservation and multi-scene splitting.
- GitHub Actions workflow for unit tests and debug APK assembly.

Not implemented yet (do not present as working):
- AI/LLM text analysis.
- AI image generation or actual video generation/motion.
- Narration, subtitle timing, transitions, preview player or MP4 export.

## Build

Open this folder in Android Studio (current stable with JDK 17+ and Android SDK Platform 37), allow Gradle sync, then run `:app:assembleDebug`.

Alternatively, push the source to GitHub and run the included `Android build and tests` workflow. It runs unit tests and uploads the debug APK as a workflow artifact.

The first build needs internet access to download Gradle and Maven dependencies. This source archive does not include a Gradle wrapper JAR or a compiled APK.

## Architecture direction

- `core/scene`: exact-text segmentation and future AI scene planning contracts.
- `core/visual`: future image/video generation adapters.
- `core/audio`: future TTS and subtitle timing.
- `core/render`: future composition and MP4 export.
- `data`: future persistence and project repository.
- `ui`: Android screens only; keep generation logic out of composables.

## Quality rule

A feature is complete only after implementation, automated tests where applicable, and a real-device test. A UI control must not imply a feature that is not implemented.
