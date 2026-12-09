package ro.azaryg.texttoaivideo.core.engine

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process as AndroidProcess
import android.os.Debug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import java.io.RandomAccessFile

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
    @Volatile private var activeProcess: java.lang.Process? = null

    /** Immediately terminates the native Wan CLI process when the user presses STOP. */
    fun stopActiveProcess(): Boolean {
        val running = activeProcess ?: return false
        return runCatching {
            running.destroyForcibly()
            running.waitFor(3, TimeUnit.SECONDS)
            true
        }.getOrDefault(false)
    }

    private const val MODEL_DIRECTORY = "models/wan21-t2v-1.3b"
    private const val PROCESS_TIMEOUT_MINUTES = 45L
    private const val MIN_START_RAM_MB = 1_800L
    private const val MIN_RUNTIME_RAM_MB = 700L
    private const val LOG_TAIL_BYTES = 48L * 1024L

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
        val telemetryDir = File(app.filesDir, "diagnostics")
        telemetryDir.mkdirs()
        val telemetryFile = File(telemetryDir, "wan-last-run.csv")
        telemetryFile.writeText("elapsed_seconds,available_ram_mb,process_pss_mb,cpu_time_ms,battery_celsius,thermal_status\\n")

        // Release reclaimable app memory immediately before native inference.
        // This does not guarantee enough RAM; Android may still reclaim memory under pressure.
        System.gc()
        Runtime.getRuntime().gc()
        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val availableRamMb = memoryInfo.availMem / (1024L * 1024L)
        val nativeHeapMb = Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)
        onLog("Verificare memorie înainte de generare: RAM disponibilă ${availableRamMb} MB; heap nativ ${nativeHeapMb} MB.")
        if (memoryInfo.lowMemory || availableRamMb < MIN_START_RAM_MB) {
            return@withContext WanGenerationResult(false, null, null,
                "Generarea nu a pornit pentru a proteja telefonul: sunt disponibili ${availableRamMb} MB RAM, iar pragul minim preliminar este ${MIN_START_RAM_MB} MB. Închide aplicațiile nefolosite și încearcă din nou.")
        }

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
            // Restrict CPU parallelism and the Vulkan graph working set for shared-memory mobile GPUs.
            "--threads", "1",
            "--offload-to-cpu",
            "--max-vram", "0.25",
            "--stream-layers",
            "--mmap",
            "--diffusion-fa",
            "--vae-conv-direct",
            "--vae-tiling",
            "--vae-tile-size", "16x16",
            "--video-frames", "9",
            "--flow-shift", "3.0",
            "-o", output.absolutePath,
            "-v"
        )

        var process: java.lang.Process? = null
        try {
            onLog("Pornesc Wan 1.3B la 256×256 și 9 cadre: 2 fire CPU, buget Vulkan 0,35 GiB, offload CPU, mmap, streaming pe straturi și VAE tiles 16×16. Pe telefon poate dura mult; dacă memoria nu ajunge, motorul va raporta eroarea în jurnal.")
            logFile.delete()
            process = ProcessBuilder(args)
                .directory(modelDir)
                .redirectErrorStream(true)
                .redirectOutput(logFile)
                .start()
            activeProcess = process

            val startedAt = System.nanoTime()
            val deadline = startedAt + TimeUnit.MINUTES.toNanos(PROCESS_TIMEOUT_MINUTES)
            var lastLength = 0L
            var lastTelemetryAt = 0L
            var lastStatusAt = 0L
            while (process.isAlive && System.nanoTime() < deadline) {
                if (logFile.isFile && logFile.length() != lastLength) {
                    lastLength = logFile.length()
                    val tail = readBoundedTail(logFile, LOG_TAIL_BYTES)
                    if (tail.isNotBlank()) onLog(tail.lineSequence().toList().takeLast(8).joinToString("\n"))
                }
                val nowNanos = System.nanoTime()
                val liveMemory = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
                val liveAvailableMb = liveMemory.availMem / (1024L * 1024L)
                if (nowNanos - lastTelemetryAt >= TimeUnit.SECONDS.toNanos(5)) {
                    val elapsedSeconds = TimeUnit.NANOSECONDS.toMillis(nowNanos - startedAt) / 1000.0
                    val pssMb = Debug.getPss() / 1024
                    val cpuTimeMs = AndroidProcess.getElapsedCpuTime()
                    val batteryTemp = readBatteryTemperatureC(app)
                    val thermal = readThermalStatus(app)
                    telemetryFile.appendText("$elapsedSeconds,$liveAvailableMb,$pssMb,$cpuTimeMs,${batteryTemp ?: ""},$thermal\\n")
                    lastTelemetryAt = nowNanos
                    if (nowNanos - lastStatusAt >= TimeUnit.SECONDS.toNanos(15)) {
                        onLog("Monitorizare: RAM liber ${liveAvailableMb} MB; memorie proces ${pssMb} MB; CPU proces ${cpuTimeMs} ms; baterie ${batteryTemp?.let { "$it °C" } ?: "indisponibil"}; stare termică $thermal.")
                        lastStatusAt = nowNanos
                    }
                }
                if (liveMemory.lowMemory || liveAvailableMb < MIN_RUNTIME_RAM_MB) {
                    onLog("Protecție activată: RAM disponibilă a scăzut la ${liveAvailableMb} MB. Oprirea generării pentru a lăsa Android să recupereze memoria.")
                    process.destroy()
                    if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
                    return@withContext WanGenerationResult(false, null, null,
                        "Generarea a fost oprită automat pentru a proteja telefonul: memoria RAM disponibilă a scăzut sub ${MIN_RUNTIME_RAM_MB} MB.")
                }
                Thread.sleep(1200)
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
            if (activeProcess === process) activeProcess = null
            logFile.delete()
        }
    }

    private fun readBatteryTemperatureC(context: Context): Double? = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        if (tenths == Int.MIN_VALUE || tenths <= 0) null else tenths / 10.0
    }.getOrNull()

    private fun readThermalStatus(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "unsupported"
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return when (power.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "none"
            PowerManager.THERMAL_STATUS_LIGHT -> "light"
            PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
            PowerManager.THERMAL_STATUS_SEVERE -> "severe"
            PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
            else -> "unknown"
        }
    }

    private fun readBoundedTail(file: File, maxBytes: Long): String = runCatching {
        RandomAccessFile(file, "r").use { input ->
            val start = (input.length() - maxBytes).coerceAtLeast(0L)
            input.seek(start)
            val bytes = ByteArray((input.length() - start).coerceAtMost(maxBytes).toInt())
            input.readFully(bytes)
            String(bytes, Charsets.UTF_8)
        }
    }.getOrDefault("")

    private fun findModel(directory: File, candidates: List<String>): File? =
        candidates.asSequence().map { File(directory, it) }.firstOrNull { it.isFile && it.length() > 0L }
}
