package ro.azaryg.texttoaivideo.core.engine

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

data class NativeMemoryProbeResult(
    val passed: Boolean,
    val allocatedMb: Int,
    val baselineAvailableMb: Long,
    val lowestAvailableMb: Long,
    val rssBeforeMb: Long?,
    val rssAfterMb: Long?,
    val nativeHeapBeforeMb: Long,
    val nativeHeapAfterMb: Long,
    val message: String
)

/**
 * Bounded direct-buffer probe. This tests Android process native/direct-memory allocation only;
 * it does not allocate Vulkan device memory or load any Wan model component.
 */
object NativeMemoryProbe {
    private const val MB = 1024L * 1024L
    private const val CHUNK_MB = 4
    private const val MAX_PROBE_MB = 16L
    private const val MIN_SYSTEM_RESERVE_MB = 1_536L

    internal fun safeBudgetMb(availableRamMb: Long, lowMemory: Boolean): Int {
        if (lowMemory || availableRamMb <= MIN_SYSTEM_RESERVE_MB) return 0
        return minOf(MAX_PROBE_MB, availableRamMb - MIN_SYSTEM_RESERVE_MB).toInt()
    }

    suspend fun run(context: Context): NativeMemoryProbeResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val manager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        fun memoryInfo() = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        fun rssMb(): Long? = readStatusKb("VmRSS")?.div(1024L)
        fun nativeHeapMb() = Debug.getNativeHeapAllocatedSize() / MB

        val before = memoryInfo()
        val baseline = before.availMem / MB
        val budget = safeBudgetMb(baseline, before.lowMemory)
        val rssBefore = rssMb()
        val heapBefore = nativeHeapMb()
        if (budget < CHUNK_MB) {
            return@withContext NativeMemoryProbeResult(
                false, 0, baseline, baseline, rssBefore, rssBefore, heapBefore, heapBefore,
                "Test oprit înainte de alocare: memoria disponibilă este prea mică sau Android a semnalat low-memory."
            )
        }

        val buffers = ArrayList<ByteBuffer>()
        var allocated = 0
        var lowestAvailable = baseline
        var stoppedSafely = false
        var failure: String? = null
        try {
            while (allocated + CHUNK_MB <= budget) {
                val current = memoryInfo()
                val available = current.availMem / MB
                lowestAvailable = minOf(lowestAvailable, available)
                if (current.lowMemory || available <= MIN_SYSTEM_RESERVE_MB) {
                    stoppedSafely = true
                    break
                }
                val buffer = ByteBuffer.allocateDirect(CHUNK_MB * MB.toInt())
                // Touch one byte per page so the allocation is backed by resident pages.
                var offset = 0
                while (offset < buffer.capacity()) {
                    buffer.put(offset, 1)
                    offset += 4_096
                }
                buffers += buffer
                allocated += CHUNK_MB
            }
        } catch (_: OutOfMemoryError) {
            failure = "Android a refuzat o alocare nativă; testul s-a oprit în siguranță."
        } catch (error: Exception) {
            failure = "Testul s-a oprit: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
        }

        val after = memoryInfo()
        lowestAvailable = minOf(lowestAvailable, after.availMem / MB)
        val rssAfter = rssMb()
        val heapAfter = nativeHeapMb()
        buffers.clear()

        NativeMemoryProbeResult(
            passed = allocated > 0 && failure == null && !stoppedSafely,
            allocatedMb = allocated,
            baselineAvailableMb = baseline,
            lowestAvailableMb = lowestAvailable,
            rssBeforeMb = rssBefore,
            rssAfterMb = rssAfter,
            nativeHeapBeforeMb = heapBefore,
            nativeHeapAfterMb = heapAfter,
            message = when {
                failure != null -> failure
                stoppedSafely -> "Test oprit preventiv pentru a păstra rezerva de RAM."
                allocated == budget -> "Alocarea directă nativă controlată a reușit până la limita de test."
                else -> "Test încheiat fără atingerea limitei maxime."
            } + " Bufferele de test au fost eliberate din referințele aplicației."
        )
    }

    private fun readStatusKb(key: String): Long? = try {
        java.io.File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("$key:") }
                ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()
        }
    } catch (_: Exception) {
        null
    }
}
