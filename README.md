# Text to AI Video Android

Independent Android project. Package: `ro.azaryg.texttoaivideo`.

## Current milestone: native media assembly prototype

Implemented in source:
- Native Android/Kotlin app with compact Text / Scene / Media bottom navigation.
- Romanian text editor and deterministic scene segmentation that preserves exact source substrings and offsets.
- Local draft saving and restore, clear confirmation, and Android Back gesture navigation.
- Multi-image import through Android's document picker, with persisted URI read access and a 20-image project limit.
- Native MP4 rendering pipeline using AndroidX Media3 Transformer: each selected image becomes a timed video segment, rendered at 30 fps with H.264.
- Native Vulkan capability probe (NDK/JNI): enumerates the physical GPU, API version, compute queue availability, device-local heap size and maximum storage-buffer range.
- Vulkan queue smoke test: submits a tiny buffer-fill command, waits for completion, and verifies the readback. This validates queue submission and synchronization, not yet shader execution.
- Exported MP4 is copied to the phone's Movies/TextToAIVideo gallery folder on Android 10+; older Android versions use the app's Movies folder.

## Important scope and limitations

The current Media tab is a real image-sequence video renderer, not AI video generation. The AI Video tab performs a native Vulkan hardware probe and a small GPU-queue fill/readback smoke test; it does not yet execute a compute shader, load model weights or generate video. It does not yet create new AI images, animate subjects with generative motion, add transitions, generate narration, synchronize subtitles, or offer a full preview/timeline editor. Do not present these as implemented.

## Build and verification

GitHub Actions runs unit tests and assembles a debug APK. A successful CI build confirms Kotlin/C++ compilation and unit tests, not runtime Vulkan compute support or model inference on a physical phone.

First real-device validation for the Media tab must check:
1. Import 2–3 photos from the phone.
2. Change the per-image duration.
3. Export MP4.
4. Confirm the file appears in Gallery under Movies/TextToAIVideo and plays with the expected duration.

## Current AI engine investigation

- Wan2.1 T2V 1.3B is being evaluated through a mobile Vulkan backend. The upstream model documentation reports 8.19 GB VRAM for the 1.3B model; a third-party mobile implementation demonstrates a quantized 4.73 GB model pack on a Samsung S24, but that is not proof of compatibility with the Redmi Mali-G57 GPU.
- The app now queries Vulkan directly through NDK/JNI. A compute queue and reported heap are necessary diagnostics, not a guarantee of safe inference.
- Do not download the multi-gigabyte model pack or launch inference until the Redmi device passes the native probe and a separate memory/performance preflight.

## Architecture direction

- `core/scene`: exact-text segmentation and future AI scene planning contracts.
- `core/visual`: future image/video generation adapters.
- `core/audio`: future TTS, voiceover and subtitle timing.
- `core/render`: native Media3 composition and MP4 export.
- `data`: project persistence and media references.
- `ui`: compact Android screens only; keep generation logic out of composables.

## Quality rule

A feature is complete only after implementation, automated tests where applicable, and a real Redmi Note 14 Pro test. A UI control must not imply a feature that is not implemented.
