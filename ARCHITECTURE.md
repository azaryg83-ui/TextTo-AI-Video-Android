# Architecture decision record

1. Native Android/Kotlin first; no webview-based fake editor.
2. UI, scene planning, visual generation, audio, rendering and persistence remain separate modules/packages.
3. Text provenance is preserved with exact character offsets into the original input.
4. Model adapters must declare offline/online requirements, model license, memory requirements and device compatibility before integration.
5. The app must remain useful without a paid endpoint; advanced video generation may require an optional compatible local or user-provided compute backend because on-device inference is hardware-limited.
6. Never label pan/zoom over a still image as AI-generated motion.
7. Never mark a module complete until tests and a real Redmi Note 14 Pro test pass.
8. Native MP4 rendering uses AndroidX Media3 Transformer. Image-sequence export is an assembly feature and must remain clearly distinguished from generative AI motion.
9. Use Android's Storage Access Framework for user media selection and MediaStore for exported video on Android 10+; do not request broad storage access.
10. Keep the primary UI compact: independent Text, Scene and Media destinations rather than one vertically growing page.

11. The bundled Wan CLI must be launched through a bounded Android process smoke test before model installation or inference is enabled; a successful `--help` launch is not proof of video generation.
