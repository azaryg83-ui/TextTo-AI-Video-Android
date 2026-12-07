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
    val details: String
)

object WanEngineRunner {
    private const val EXECUTABLE_NAME = "libquartz-wan.so"

    suspend fun check(context: Context): WanEngineCheck = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val executable = File(appContext.applicationInfo.nativeLibraryDir, EXECUTABLE_NAME)
        if (!executable.isFile) {
            return@withContext WanEngineCheck(
                false,
                executable.absolutePath,
                null,
                "Executabilul Wan nu a fost extras de Android în directorul bibliotecilor native."
            )
        }
        if (!executable.canExecute()) {
            return@withContext WanEngineCheck(
                false,
                executable.absolutePath,
                null,
                "Fișierul Wan există, dar Android nu îl marchează executabil."
            )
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
                return@withContext WanEngineCheck(
                    false,
                    executable.absolutePath,
                    null,
                    "Motorul a depășit limita de 20 secunde la testul --help și a fost oprit."
                )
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

            WanEngineCheck(
                available = passed,
                executablePath = executable.absolutePath,
                exitCode = exitCode,
                details = when {
                    passed -> "Motorul Wan a pornit și a răspuns la --help.\n$firstLines"
                    output.isBlank() -> "Motorul s-a închis cu codul $exitCode fără să afișeze informații."
                    else -> "Testul motorului nu a fost confirmat (cod $exitCode).\n$firstLines"
                }
            )
        } catch (error: Exception) {
            WanEngineCheck(
                false,
                executable.absolutePath,
                null,
                "Android nu a putut porni executabilul Wan: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
            )
        } finally {
            outputFile.delete()
        }
    }
}
