package ro.azaryg.texttoaivideo.core.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class WanModelComponentStatus(
    val label: String,
    val fileName: String?,
    val sizeMb: Long,
    val present: Boolean,
    val ambiguous: Boolean
)

data class WanModelPackStatus(
    val modelDirectory: String,
    val components: List<WanModelComponentStatus>,
    val availableRamMb: Long,
    val totalRamMb: Long,
    val memoryThresholdMb: Long,
    val lowMemory: Boolean,
    val appMemoryClassMb: Int,
    val appMaxHeapMb: Long,
    val nativeHeapAllocatedMb: Long,
    val nativeHeapFreeMb: Long,
    val processRssMb: Long?,
    val processPeakRssMb: Long?,
    val storageAvailableMb: Long,
    val readyForModelLoad: Boolean,
    val summary: String
)

object WanModelPackPreflight {
    private const val MODEL_DIRECTORY = "models/wan21-t2v-1.3b"

    suspend fun inspect(context: Context): WanModelPackStatus = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val directory = File(app.filesDir, MODEL_DIRECTORY)
        val files = directory.listFiles()?.filter { it.isFile } ?: emptyList()
        val names = files.associateBy { it.name.lowercase(Locale.ROOT) }

        fun find(label: String, predicate: (String) -> Boolean): WanModelComponentStatus {
            val matches = names.filterKeys(predicate).values.toList()
            val selected = matches.singleOrNull()
            return WanModelComponentStatus(
                label = label,
                fileName = selected?.name ?: matches.firstOrNull()?.name,
                sizeMb = selected?.length()?.div(1024L * 1024L) ?: 0L,
                present = selected != null && selected.length() > 0L,
                ambiguous = matches.size > 1
            )
        }

        val diffusion = find("Wan 2.1 T2V 1.3B", { name ->
            name.contains("wan") && name.contains("1.3b") &&
                (name.endsWith(".safetensors") || name.endsWith(".gguf")) &&
                !name.contains("vae") && !name.contains("umt5") && !name.contains("encoder")
        })
        val vae = find("Wan 2.1 VAE", { name ->
            name.contains("wan") && name.contains("vae") &&
                (name.endsWith(".safetensors") || name.endsWith(".gguf"))
        })
        val textEncoder = find("UMT5-XXL text encoder", { name ->
            name.contains("umt5") && name.contains("xxl") &&
                (name.endsWith(".safetensors") || name.endsWith(".gguf"))
        })

        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        val availableRamMb = memoryInfo.availMem / MB
        val totalRamMb = memoryInfo.totalMem / MB
        val appMaxHeapMb = Runtime.getRuntime().maxMemory() / MB
        val nativeHeapAllocatedMb = Debug.getNativeHeapAllocatedSize() / MB
        val nativeHeapFreeMb = Debug.getNativeHeapFreeSize() / MB
        val processMemory = readProcessMemory()
        val storageAvailableMb = app.filesDir.usableSpace / MB
        val components = listOf(diffusion, vae, textEncoder)
        val allPresent = components.all { it.present && !it.ambiguous }

        // A conservative diagnostic floor, not a claim about the backend's exact requirements.
        // Passing it never authorizes inference; native/GPU allocations still need a separate test.
        val memoryThresholdMb = 2_500L
        val summary = when {
            !directory.exists() -> "Directorul modelului nu există încă. Nu s-a descărcat nimic."
            components.any { it.ambiguous } -> "Există mai multe fișiere candidate pentru o componentă. Pachetul trebuie clarificat."
            !allPresent -> "Lipsesc una sau mai multe componente. Nu se poate încărca modelul."
            memoryInfo.lowMemory || availableRamMb < memoryThresholdMb ->
                "Pachetul este prezent, dar memoria disponibilă este sub pragul conservator de siguranță. Nu încerca încărcarea."
            else -> "Componentele au fost găsite și memoria de sistem a trecut pragul preliminar. Inferența rămâne blocată până la validarea nativă/GPU."
        }

        WanModelPackStatus(
            modelDirectory = directory.absolutePath,
            components = components,
            availableRamMb = availableRamMb,
            totalRamMb = totalRamMb,
            memoryThresholdMb = memoryThresholdMb,
            lowMemory = memoryInfo.lowMemory,
            appMemoryClassMb = activityManager.memoryClass,
            appMaxHeapMb = appMaxHeapMb,
            nativeHeapAllocatedMb = nativeHeapAllocatedMb,
            nativeHeapFreeMb = nativeHeapFreeMb,
            processRssMb = processMemory["VmRSS"],
            processPeakRssMb = processMemory["VmHWM"],
            storageAvailableMb = storageAvailableMb,
            readyForModelLoad = allPresent && !memoryInfo.lowMemory && availableRamMb >= memoryThresholdMb,
            summary = summary
        )
    }

    private fun readProcessMemory(): Map<String, Long> {
        return try {
            File("/proc/self/status").useLines { lines ->
                lines.mapNotNull { line ->
                    val key = line.substringBefore(':')
                    if (key != "VmRSS" && key != "VmHWM") return@mapNotNull null
                    val kb = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull()
                        ?: return@mapNotNull null
                    key to (kb / 1024L)
                }.toMap()
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private const val MB = 1024L * 1024L
}
