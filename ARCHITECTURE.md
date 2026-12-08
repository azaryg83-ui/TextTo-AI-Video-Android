# Architecture decision record

1. Native Android/Kotlin first; no webview-based fake editor.
2. UI, scene planning, visual generation, audio, rendering and persistence remain separate modules/packages.
3. Text provenance is preserved with exact character offsets into the original input.
4. Every generation adapter must declare model license, local storage footprint, peak RAM/VRAM, supported Android ABIs and tested device compatibility before integration.
5. **Hard product requirement: generation and editing run locally on the Android device.** No cloud inference, hosted generation API, external website, account, subscription, credits or remote rendering may be required to create or export a video.
6. Model acquisition is separate from inference. A model may be installed once through the app's own model manager or imported from local storage; after installation, generation must work in airplane mode. No browser hand-off or mandatory third-party app/site.
7. Do not silently substitute cloud services when a local model is unavailable. Explain the missing model/device requirement and keep the offline workflow available.
8. Never label pan/zoom over a still image as AI-generated motion. Still-image animation, AI image generation and true AI video generation must be named and tested as separate capabilities.
9. Never mark a module complete until automated tests and a real Redmi Note 14 Pro test pass. CI compilation is not proof of on-device inference.
10. Native MP4 rendering uses AndroidX Media3 Transformer. Image-sequence export is an assembly feature and must remain clearly distinguished from generative AI motion.
11. Use Android's Storage Access Framework for user media selection and MediaStore for exported video on Android 10+; do not request broad storage access.
12. Keep the primary UI compact: independent Text, Scene and Media destinations rather than one vertically growing page.
13. The bundled Wan CLI must pass a bounded process smoke test before model inference is enabled; a successful `--help` launch is not proof of video generation.
14. Prefer a genuinely runnable, smaller local model over a large model that only passes diagnostics. Do not download multi-gigabyte weights automatically; check free storage, RAM and device compatibility first.
