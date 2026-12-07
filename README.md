# Text to AI Video Android

Independent Android project. Package: `ro.azaryg.texttoaivideo`.

## Current milestone: native media assembly prototype

Implemented in source:
- Native Android/Kotlin app with compact Text / Scene / Media bottom navigation.
- Romanian text editor and deterministic scene segmentation that preserves exact source substrings and offsets.
- Local draft saving and restore, clear confirmation, and Android Back gesture navigation.
- Multi-image import through Android's document picker, with persisted URI read access and a 20-image project limit.
- Native MP4 rendering pipeline using AndroidX Media3 Transformer: each selected image becomes a timed video segment, rendered at 30 fps with H.264.
- Exported MP4 is copied to the phone's Movies/TextToAIVideo gallery folder on Android 10+; older Android versions use the app's Movies folder.

## Important scope and limitations

The current Media tab is a real image-sequence video renderer, not AI video generation. It does not yet create new AI images, animate subjects with generative motion, add transitions, generate narration, synchronize subtitles, or offer a full preview/timeline editor. Do not present these as implemented.

## Build and verification

GitHub Actions runs unit tests and assembles a debug APK. A successful CI build confirms compilation and unit tests, not runtime media export on a physical phone.

First real-device validation for the Media tab must check:
1. Import 2–3 photos from the phone.
2. Change the per-image duration.
3. Export MP4.
4. Confirm the file appears in Gallery under Movies/TextToAIVideo and plays with the expected duration.

## Architecture direction

- `core/scene`: exact-text segmentation and future AI scene planning contracts.
- `core/visual`: future image/video generation adapters.
- `core/audio`: future TTS, voiceover and subtitle timing.
- `core/render`: native Media3 composition and MP4 export.
- `data`: project persistence and media references.
- `ui`: compact Android screens only; keep generation logic out of composables.

## Quality rule

A feature is complete only after implementation, automated tests where applicable, and a real Redmi Note 14 Pro test. A UI control must not imply a feature that is not implemented.
