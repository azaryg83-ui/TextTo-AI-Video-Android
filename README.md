# Text to AI Video Android

Independent Android project. Package: `ro.azaryg.texttoaivideo`.

## Non-negotiable product requirement: offline/local

- Video generation, editing and export must run on the Android device.
- No cloud inference, hosted generation API, external website, account, subscription, credits or remote rendering may be required.
- Models are installed/imported locally. Once the required model files are present, generation must work without an internet connection.
- Network access, if used, is limited to optional in-app model acquisition and updates. It must never be required during generation or export.
- Do not silently replace local generation with a cloud service.
- Do not describe pan/zoom over a still image as AI-generated motion.

## Current verified implementation

- Native Android/Kotlin app with compact Text / Scene / Media bottom navigation.
- Romanian text editor and deterministic scene segmentation that preserves exact source substrings and offsets.
- Local draft saving and restore, clear confirmation, and Android Back gesture navigation.
- Multi-image import through Android's document picker, with persisted URI read access and a 20-image project limit.
- Native MP4 rendering pipeline using AndroidX Media3 Transformer: each selected image becomes a timed video segment, rendered at 30 fps with H.264. This is media assembly, not generative AI video.
- Native Vulkan capability probe, queue smoke test and compute-shader smoke test. These validate basic GPU operations, not AI inference.
- Bundled Android arm64 Vulkan CLI based on pinned stable-diffusion.cpp/Wan source.
- Wan prompt runner wired to local model files and bounded process execution. The code expects Wan diffusion weights, VAE and UMT5 encoder under the app-private model directory.
- Alpha18 surfaces live process logs and generation failures.

## Critical limitation — actual AI video is not yet validated

The Wan runner and model manager exist in source, but no successful end-to-end Wan inference has been demonstrated on the Redmi Note 14 Pro. The bundled executable's `--help` response proves only that the process launches. Vulkan smoke tests are not model inference. Do not call the app a working AI video generator until it creates a valid video on the target phone.

The currently catalogued Wan model pack is approximately 4.73 GB. Its installation does not prove that the phone can load it or complete inference. The device's available memory, GPU compatibility, peak native memory and actual inference time must be measured before enabling the model by default.

## Current generation pipeline

1. User enters a prompt and chooses format/duration.
2. App prepares a local scene plan.
3. A compatible on-device generative model creates video motion (not merely a pan/zoom effect).
4. Native renderer packages the generated result as MP4.
5. App saves the result locally and exposes it in the gallery.

Steps 2–5 must remain usable without a remote generation service. If a local model cannot run on the target hardware, do not fake success or silently switch to cloud generation.

## Required next engineering milestones

1. Validate the exact Wan CLI arguments and model formats against the pinned native build; capture actionable native logs.
2. Establish realistic peak-RAM/GPU requirements for the actual quantized model on the Redmi Note 14 Pro. The existing generic 6 GB preflight is only a warning, not proof.
3. Run a tiny, bounded end-to-end inference test with conservative dimensions/frame count and hard memory/time limits.
4. If Wan 1.3B cannot run reliably, evaluate a smaller genuinely generative local model/backend. Do not substitute image pan/zoom and call it AI video.
5. Convert/compose successful generated output into MP4 using the native renderer and verify playback on device.
6. Add tests for cancellation, process death, low storage, missing/corrupt model files and recovery.

## Build and verification

GitHub Actions runs unit tests and assembles a debug APK. A successful CI build confirms compilation and tests only, not runtime Vulkan compute support or model inference on a physical phone.

A feature is complete only after implementation, automated tests where applicable, and a real Redmi Note 14 Pro test. A UI control must not imply a feature that is not implemented.
