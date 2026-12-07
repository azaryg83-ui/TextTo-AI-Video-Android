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
    val appMaxHeapMb: Long,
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
        val availableRamMb = memoryInfo.availMem / (1024L * 1024L)
        val appMaxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        val storageAvailableMb = app.filesDir.usableSpace / (1024L * 1024L)
        val components = listOf(diffusion, vae, textEncoder)
        val allPresent = components.all { it.present && !it.ambiguous }
        val summary = when {
            !directory.exists() -> "Directorul modelului nu există încă. Nu s-a descărcat nimic."
            components.any { it.ambiguous } -> "Există mai multe fișiere candidate pentru o componentă. Pachetul trebuie clarificat."
            !allPresent -> "Lipsesc una sau mai multe componente. Nu se poate încărca modelul."
            else -> "Toate cele trei componente au fost găsite. Acesta este doar controlul fișierelor, nu aprobă încă inferența."
        }

        WanModelPackStatus(
            modelDirectory = directory.absolutePath,
            components = components,
            availableRamMb = availableRamMb,
            appMaxHeapMb = appMaxHeapMb,
            storageAvailableMb = storageAvailableMb,
            readyForModelLoad = false,
            summary = summary
        )
    }
}
