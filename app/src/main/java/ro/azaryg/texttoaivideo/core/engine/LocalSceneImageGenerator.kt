package ro.azaryg.texttoaivideo.core.engine

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mediapipe.framework.image.BitmapExtractor
import com.google.mediapipe.tasks.vision.imagegenerator.ImageGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ro.azaryg.texttoaivideo.core.scene.Scene
import java.io.File
import java.io.FileOutputStream

data class SceneImageProgress(val completed: Int, val total: Int, val sceneText: String)

/** Real on-device Stable Diffusion generation. No network calls are made during inference. */
object LocalSceneImageGenerator {
    private const val ITERATIONS = 8

    suspend fun generateAll(
        context: Context,
        scenes: List<Scene>,
        onProgress: suspend (SceneImageProgress) -> Unit
    ): List<Uri> = withContext(Dispatchers.Default) {
        require(scenes.isNotEmpty()) { "Nu există scene pentru care să generez imagini." }
        check(ImageModelInstaller.isInstalled(context)) {
            "Modelul Stable Diffusion 1.5 nu este instalat. Deschide Managerul modelelor și instalează-l."
        }

        // MediaPipe's native image generator can allocate several GB outside the Java heap.
        // Refuse to initialize when Android reports memory pressure instead of risking an app crash.
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val availableMb = memoryInfo.availMem / (1024L * 1024L)
        val totalMb = memoryInfo.totalMem / (1024L * 1024L)
        check(!memoryInfo.lowMemory && totalMb >= 6_000L && availableMb >= 2_500L) {
            "Memorie insuficientă pentru Stable Diffusion. RAM total: ${totalMb} MB; disponibil: ${availableMb} MB. Închide aplicațiile din fundal și încearcă din nou."
        }

        onProgress(SceneImageProgress(0, scenes.size, "Verificare model și memorie: RAM ${totalMb} MB total / ${availableMb} MB disponibilă."))
        val modelDirectory = ImageModelInstaller.modelDirectory(context)
        val modelFiles = modelDirectory.listFiles()?.filter { it.isFile } ?: emptyList()
        check(modelFiles.any { it.extension.equals("bin", true) } &&
            File(modelDirectory, "bpe_simple_vocab_16e6.txt").isFile) {
            "Modelul Stable Diffusion este incomplet: lipsesc fișierele .bin sau vocabularul BPE."
        }
        onProgress(SceneImageProgress(0, scenes.size, "Se încarcă modelul Stable Diffusion în motorul MediaPipe. Prima inițializare poate dura câteva minute…"))
        val options = ImageGenerator.ImageGeneratorOptions.builder()
            .setImageGeneratorModelDirectory(modelDirectory.absolutePath)
            .build()
        val generator = try {
            ImageGenerator.createFromOptions(context.applicationContext, options)
        } catch (error: Throwable) {
            val diagnosticDirectory = File(context.filesDir, "diagnostics").apply { mkdirs() }
            File(diagnosticDirectory, "image-generation-last-error.txt").writeText(
                "stage=mediapipe_initialization\ntimestamp_ms=${System.currentTimeMillis()}\nram_total_mb=${totalMb}\nram_available_mb=${availableMb}\n" +
                    "model_files=${modelFiles.size}\nerror=${error.javaClass.name}: ${error.message.orEmpty()}\n"
            )
            throw error
        }
        onProgress(SceneImageProgress(0, scenes.size, "Motor MediaPipe inițializat. Se pregătește directorul de ieșire…"))
        val outputDirectory = File(context.filesDir, "projects/auto-images")
        if (!outputDirectory.exists() && !outputDirectory.mkdirs()) {
            generator.close()
            error("Nu pot crea directorul imaginilor generate.")
        }

        try {
            val generated = mutableListOf<Uri>()
            scenes.forEachIndexed { index, scene ->
                val prompt = buildPrompt(scene.sourceText)
                val result = generator.generate(prompt, ITERATIONS, 7319 + scene.index)
                val bitmap = BitmapExtractor.extract(result?.generatedImage())
                    ?: error("Generatorul nu a returnat imagine pentru scena ${scene.index}.")
                val destination = File(outputDirectory, "scene_${scene.index.toString().padStart(3, '0')}.png")
                FileOutputStream(destination).use { output ->
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        error("Nu s-a putut salva imaginea scenei ${scene.index}.")
                    }
                    output.fd.sync()
                }
                generated += Uri.fromFile(destination)
                bitmap.recycle()
                onProgress(SceneImageProgress(index + 1, scenes.size, scene.sourceText.take(90)))
            }
            generated
        } finally {
            generator.close()
        }
    }

    private fun buildPrompt(sourceText: String): String {
        val clean = sourceText.replace(Regex("\\s+"), " ").trim().take(420)
        return "Cinematic historical documentary photograph, realistic scene, historically grounded costumes and architecture, natural dramatic lighting, detailed environment, wide 16:9 composition, no text, no captions. Scene: $clean"
    }
}
