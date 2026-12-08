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
- Vulkan queue smoke test: submits a tiny buffer-fill command, waits for completion, and verifies the readback.
- Vulkan compute-shader smoke test: compiles a minimal GLSL compute shader to SPIR-V during the Android build, dispatches one 64-thread workgroup, applies a compute-to-host memory barrier, and verifies 64 transformed integers by readback. This validates basic shader execution, descriptor/storage-buffer support and synchronization; it is not AI inference.
- Exported MP4 is copied to the phone's Movies/TextToAIVideo gallery folder on Android 10+; older Android versions use the app's Movies folder.

## Important scope and limitations

The current Media tab is a real image-sequence video renderer, not AI video generation. The AI Video tab performs a native Vulkan hardware probe, a GPU-queue fill/readback test, and a small compute-shader dispatch/readback test. The project now builds a pinned MIT-licensed stable-diffusion.cpp Wan backend for Android arm64/Vulkan and packages its native CLI executable. The AI diagnostics screen now includes a runtime smoke test that attempts to launch the extracted executable with `--help`, without loading a model. This confirms process launch only; model download, generation process supervision, native-memory budgeting, progressive model loading, and actual video inference remain unfinished. Alpha11 adds a local model-pack preflight that checks for the Wan 2.1 T2V 1.3B diffusion weights, Wan 2.1 VAE, and UMT5-XXL text encoder in the app-private `files/models/wan21-t2v-1.3b` directory. It reports file presence, size, ambiguity, available RAM, JVM heap, and free storage; it does not download, load, or run the model, and it never marks the device as inference-ready. The build requires `glslangValidator` (`glslang-tools`) to compile `app/src/main/shaders/compute_smoke.comp` into the app asset `compute_smoke.spv`. It does not yet create new AI images, animate subjects with generative motion, add transitions, generate narration, synchronize subtitles, or offer a full preview/timeline editor. Do not present these as implemented.

## Latest CI status

- The isolated Hosted runner diagnostic completed successfully on 2026-12-07. It confirms GitHub provisioned an Ubuntu 24.04 runner and executed the smoke-test commands. This does not yet validate the Android build; the next check is a fresh Android workflow run.

## Build and verification

GitHub Actions runs unit tests and assembles a debug APK. A successful CI build confirms Kotlin/C++ compilation and unit tests, not runtime Vulkan compute support or model inference on a physical phone.

First real-device validation for the Media tab must check:
1. Import 2–3 photos from the phone.
2. Change the per-image duration.
3. Export MP4.
4. Confirm the file appears in Gallery under Movies/TextToAIVideo and plays with the expected duration.

## Current AI engine integration

- Pinned Wan backend source: `leejet/stable-diffusion.cpp` commit `e31a86ce9110b11a98bd5990c329093244c2d1e3`, MIT license, with the local Android memory/progress patch in `engine/wan/videoai-android.patch`.
- CI builds the arm64-v8a Vulkan CLI using Android NDK 27.1.12297006. The executable is packaged as `libquartz-wan.so` under `jniLibs`; it is an executable CLI, not a JNI shared library. `WanEngineRunner` resolves it from Android's extracted native-library directory and runs a bounded `--help` smoke test from the AI diagnostics screen.
- The 4.73 GB model pack is not bundled in the APK. No model download starts automatically. Alpha10 adds runtime diagnostics for the JVM maximum heap and free internal storage, and explicitly keeps model download/inference disabled pending native-memory budgeting and progressive loading. Alpha11 adds a local component-file preflight for the diffusion model, Wan VAE, and UMT5-XXL text encoder. Alpha12 extends the preflight with native heap allocation/free measurements and process RSS/peak-RSS from /proc/self/status, alongside total/available system RAM and Android's low-memory flag. It applies a conservative 6 GB available-RAM diagnostic floor only as a warning gate; passing it never authorizes inference. The next steps are a resumable checksum-verified installer, validated native/GPU memory budgeting, process supervision, and a controlled Redmi inference test. The `--help` smoke test is not a video-generation test.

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

Alpha13 adds a non-invasive CLI capability probe. The Android app parses the bundled engine's `--help` output to report whether the pinned executable advertises `--max-vram`, `--stream-layers`, memory mapping switches, and backend/params-backend selection. Unit tests cover positive, negative, and `--no-mmap` detection. This is capability discovery only: it does not prove that the selected backend can successfully offload Wan weights on a Mali GPU, and it does not enable model loading or inference. The experimental `engine/wan/videoai-android.patch` remains unapplied because its graph-memory and tensor-release changes require isolated native correctness tests before use.


## Alpha15 — Wan generation integration

- Adds a prompt-to-video screen wired to the bundled `sd-cli` in `vid_gen` mode.
- Uses the locally installed Wan 2.1 T2V 1.3B diffusion weights, Wan VAE, and UMT5-XXL encoder from the app-private model directory.
- Starts a bounded generation process (45-minute timeout), captures diagnostics, and only reports success when a non-empty AVI output is produced.
- Uses a conservative 480×272, 9-frame first-generation profile.
- No model files are bundled or downloaded automatically. Until all three compatible model components are installed, the generation action reports exactly which components are missing. Actual inference on the Redmi Mali-G57 remains unverified.

## Alpha16 — AI Model Manager

- Adds a dedicated Model Manager screen to the bottom navigation.
- Installs the Wan 2.1 T2V 1.3B Q4 GGUF generator, UMT5-XXL Q4_K_M encoder, and Wan 2.1 VAE into the app-private files/models/wan21-t2v-1.3b directory.
- Downloads one large component at a time and shows progress, percentage, transferred bytes, and transfer speed.
- Keeps .part files and HTTP ETag metadata so an interrupted download can resume with HTTP Range requests after reopening the app.
- Retrieves the SHA256SUMS manifest from the corresponding Hugging Face model repository and verifies each completed file before atomically promoting it into the installed filename. A missing or ambiguous checksum entry blocks installation.
- Pins both model files and their checksum manifests to immutable Hugging Face commit revisions, avoiding silent changes on the repositories' main branches.
- Provides per-component verification, deletion, partial-download cleanup, free-space preflight with a 512 MiB reserve, and package-wide sequential installation.
- Adds the Android INTERNET permission and updates the Wan runner to recognize the official Q4 GGUF filenames.
- The Q4 pack is approximately 4.725 GB decimal. The app does not download anything automatically.
- Download resume is app-managed and resumes when the user returns to the Model Manager; this milestone does not claim an always-running background service.
- Model installation and SHA-256 verification do not prove that the Redmi Mali-G57 can safely load the weights or complete inference. Actual device inference remains a separate validation gate.


## Alpha17 — extended device preflight

- Expands the Model Manager diagnostic with Android application memory class, native heap allocation/free values, and process RSS/peak RSS.
- Runs the existing bounded native Vulkan inspection from the Model Manager and displays the GPU name, API version, compute-queue result, device-local memory report, storage-buffer limit, queue execution test, and compute-shader test.
- Makes the memory diagnostic card internally scrollable so all diagnostic fields remain reachable on smaller phone screens.
- Keeps model inference explicitly unapproved: Vulkan smoke tests are not Wan model loading or video generation.
- Increments Android versionCode/versionName to 17 / 0.1.0-alpha17. The application ID and existing debug signing cache key remain unchanged so the APK can update Alpha16 in place.
