package ro.azaryg.texttoaivideo.core.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class WanGenerationResult(
    val success: Boolean,
    val outputFile: File?,
    val exitCode: Int?,
    val message: String
)

/**
 * Runs the bundled Wan CLI against a locally installed Wan 2.1 T2V 1.3B pack.
 * Model files are never downloaded implicitly and the process is always bounded.
 */
object WanVideoGenerator {
    private const val MODEL_DIRECTORY = "models/wan21-t2v-1.3b"
    private const val PROCESS_TIMEOUT_MINUTES = 45L

    suspend fun generate(
        context: Context,
        prompt: String,
        onLog: (String) -> Unit = {}
    ): WanGenerationResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val nativeDir = app.applicationInfo.nativeLibraryDir
        val executable = File(nativeDir, "libquartz-wan.so")
        if (!executable.isFile || !executable.canExecute()) {
            return@withContext WanGenerationResult(false, null, null, "Motorul Wan nu este disponibil în APK.")
        }
        if (prompt.isBlank()) {
            return@withContext WanGenerationResult(false, null, null, "Introdu o descriere pentru videoclip.")
        }

        val modelDir = File(app.filesDir, MODEL_DIRECTORY)
        // Use the Q4 GGUF checkpoint published specifically for stable-diffusion.cpp mobile-sized runs.
        val diffusion = findModel(modelDir, listOf("Wan2.1-T2V-1.3B-Q4_K_S.gguf", "Wan2.1-T2V-1.3B-calibrated-Q4_K_S.gguf"))
        val vae = File(modelDir, "wan_2.1_vae.safetensors").takeIf { it.isFile && it.length() > 0L }
        val encoder = findModel(modelDir, listOf("umt5-xxl-encoder-Q4_K_M.gguf", "umt5-xxl-encoder-Q8_0.gguf", "umt5_xxl_fp16.safetensors", "umt5-xxl-encoder-Q5_K_M.gguf"))
        if (diffusion == null || vae == null || encoder == null) {
            val missing = buildList {
                if (diffusion == null) add("modelul de difuzie Wan 1.3B")
                if (vae == null) add("VAE wan_2.1_vae.safetensors")
                if (encoder == null) add("encoderul UMT5-XXL")
            }
            return@withContext WanGenerationResult(
                false, null, null,
                "Lipsesc componentele: ${missing.joinToString(", ")}. Pune fișierele în ${modelDir.absolutePath}."
            )
        }

        val outputDir = File(app.filesDir, "generated")
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            return@withContext WanGenerationResult(false, null, null, "Nu se poate crea directorul de export.")
        }
        val output = File(outputDir, "wan_${System.currentTimeMillis()}.avi")
        val logFile = File(app.cacheDir, "wan-generation.log")
        val args = listOf(
            executable.absolutePath,
            "-M", "vid_gen",
            "--diffusion-model", diffusion.absolutePath,
            "--vae", vae.absolutePath,
            "--t5xxl", encoder.absolutePath,
            "-p", prompt.trim(),
            "--cfg-scale", "6.0",
            "--sampling-method", "euler",
            "-W", "256",
            "-H", "256",
            // Keep large parameter tensors off the GPU where possible.
            // These flags are supported by the pinned stable-diffusion.cpp CLI.
            "--offload-to-cpu",
            "--max-vram", "-1",
            "--stream-layers",
            "--mmap",
            "--diffusion-fa",
            "--conv-direct", "on",
            "--vae-tiling",
            "--video-frames", "9",
            "--flow-shift", "3.0",
            "-o", output.absolutePath,
            "-v"
        )

        var process: Process? = null
        try {
            onLog("Pregătesc Wan 1.3B la 256×256 și 9 cadre. Activ: offload CPU, buget VRAM adaptiv, stream pe straturi, mmap, Flash Attention și VAE tiling. Pe telefon poate dura mult; dacă memoria nu ajunge, motorul va raporta eroarea în jurnal.")
            logFile.delete()
            process = ProcessBuilder(args)
                .directory(modelDir)
                .redirectErrorStream(true)
                .redirectOutput(logFile)
                .start()

            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(PROCESS_TIMEOUT_MINUTES)
            var lastLength = 0L
            while (process.isAlive && System.nanoTime() < deadline) {
                if (logFile.isFile && logFile.length() != lastLength) {
                    lastLength = logFile.length()
                    val tail = runCatching { logFile.readLines().takeLast(8).joinToString("\n") }.getOrDefault("")
                    if (tail.isNotBlank()) onLog(tail)
                }
                Thread.sleep(700)
            }
            if (process.isAlive) {
                process.destroy()
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
                return@withContext WanGenerationResult(false, null, null, "Generarea a depășit limita de 45 de minute și a fost oprită.")
            }
            val code = process.exitValue()
            val tail = if (logFile.isFile) logFile.readLines().takeLast(20).joinToString("\n") else ""
            if (code == 0 && output.isFile && output.length() > 1024L) {
                onLog("Generarea s-a încheiat. Fișier: ${output.absolutePath}")
                WanGenerationResult(true, output, code, "Videoclip AI generat: ${output.absolutePath}")
            } else {
                WanGenerationResult(false, null, code, "Wan a terminat cu codul $code, dar nu a produs un videoclip valid.\n$tail")
            }
        } catch (error: Exception) {
            process?.destroyForcibly()
            WanGenerationResult(false, null, null, "Eroare la pornirea generării: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
        } finally {
            logFile.delete()
        }
    }

    private fun findModel(directory: File, candidates: List<String>): File? =
        candidates.asSequence().map { File(directory, it) }.firstOrNull { it.isFile && it.length() > 0L }
}
