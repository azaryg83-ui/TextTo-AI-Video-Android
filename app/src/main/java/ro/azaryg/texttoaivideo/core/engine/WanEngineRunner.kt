package ro.azaryg.texttoaivideo.core.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class WanEngineCheck(
    val available: Boolean,
    val executablePath: String,
    val exitCode: Int?,
    val supportsMaxVram: Boolean,
    val supportsStreamLayers: Boolean,
    val supportsMmap: Boolean,
    val supportsBackendSelection: Boolean,
    val details: String
)

object WanEngineRunner {
    private const val EXECUTABLE_NAME = "libquartz-wan.so"

    internal fun parseCapabilities(output: String): WanEngineCapabilities {
        return WanEngineCapabilities(
            maxVram = output.contains("--max-vram"),
            streamLayers = output.contains("--stream-layers"),
            mmap = output.contains("--mmap") || output.contains("--no-mmap"),
            backendSelection = output.contains("--backend") && output.contains("--params-backend")
        )
    }

    suspend fun check(context: Context): WanEngineCheck = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val executable = File(appContext.applicationInfo.nativeLibraryDir, EXECUTABLE_NAME)
        if (!executable.isFile) {
            return@withContext failed(executable, "Executabilul Wan nu a fost extras de Android în directorul bibliotecilor native.")
        }
        if (!executable.canExecute()) {
            return@withContext failed(executable, "Fișierul Wan există, dar Android nu îl marchează executabil.")
        }

        val outputFile = File(appContext.cacheDir, "wan-engine-check.txt")
        try {
            outputFile.delete()
            val process = ProcessBuilder(executable.absolutePath, "--help")
                .redirectErrorStream(true)
                .redirectOutput(outputFile)
                .start()

            if (!process.waitFor(20, TimeUnit.SECONDS)) {
                process.destroy()
                if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
                return@withContext failed(executable, "Motorul a depășit limita de 20 secunde la testul --help și a fost oprit.")
            }

            val exitCode = process.exitValue()
            val output = outputFile.takeIf { it.isFile }?.readText().orEmpty()
            val firstLines = output.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(8)
                .joinToString("\n")
                .take(1200)
            val reportsUsage = output.contains("Usage:", ignoreCase = true) ||
                output.contains("options:", ignoreCase = true)
            val passed = exitCode == 0 && reportsUsage
            val capabilities = parseCapabilities(output)

            WanEngineCheck(
                available = passed,
                executablePath = executable.absolutePath,
                exitCode = exitCode,
                supportsMaxVram = capabilities.maxVram,
                supportsStreamLayers = capabilities.streamLayers,
                supportsMmap = capabilities.mmap,
                supportsBackendSelection = capabilities.backendSelection,
                details = buildString {
                    append(if (passed) "Motorul Wan a pornit și a răspuns la --help." else "Testul motorului nu a fost confirmat (cod $exitCode).")
                    append("\nOpțiuni detectate în executabil:")
                    append("\n• Încărcare cu buget --max-vram: ").append(if (capabilities.maxVram) "DA" else "NU")
                    append("\n• Încărcare progresivă --stream-layers: ").append(if (capabilities.streamLayers) "DA" else "NU")
                    append("\n• Memory mapping --mmap: ").append(if (capabilities.mmap) "DA" else "NU")
                    append("\n• Selectare backend: ").append(if (capabilities.backendSelection) "DA" else "NU")
                    if (firstLines.isNotBlank()) append("\n\n").append(firstLines)
                }
            )
        } catch (error: Exception) {
            failed(executable, "Android nu a putut porni executabilul Wan: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
        } finally {
            outputFile.delete()
        }
    }

    private fun failed(executable: File, details: String) = WanEngineCheck(
        available = false,
        executablePath = executable.absolutePath,
        exitCode = null,
        supportsMaxVram = false,
        supportsStreamLayers = false,
        supportsMmap = false,
        supportsBackendSelection = false,
        details = details
    )
}

internal data class WanEngineCapabilities(
    val maxVram: Boolean,
    val streamLayers: Boolean,
    val mmap: Boolean,
    val backendSelection: Boolean
)
