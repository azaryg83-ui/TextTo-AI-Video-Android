package ro.azaryg.texttoaivideo.core.device

data class NativeVulkanInfo(
    val available: Boolean,
    val deviceName: String,
    val apiVersion: String,
    val computeQueue: Boolean,
    val deviceLocalMemoryMb: Long,
    val maxStorageBufferMb: Long,
    val diagnostic: String,
    val queueExecutionTest: String,
    val computeShaderTest: String
)

object NativeVulkanProbe {
    private val libraryLoaded: Boolean = try {
        System.loadLibrary("videoai_vulkan")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: SecurityException) {
        false
    }

    private external fun inspect(shaderSpirv: ByteArray): Array<String>

    fun run(context: android.content.Context): NativeVulkanInfo {
        if (!libraryLoaded) {
            return NativeVulkanInfo(
                false, "Indisponibil", "Indisponibil", false, 0, 0,
                "Biblioteca nativă Vulkan nu a putut fi încărcată.",
                "not_run",
                "not_run"
            )
        }
        return try {
            val shaderSpirv = context.applicationContext.assets.open("compute_smoke.spv").use { it.readBytes() }
            val result = inspect(shaderSpirv)
            NativeVulkanInfo(
                available = result.getOrNull(0) == "true",
                deviceName = result.getOrNull(1) ?: "Necunoscut",
                apiVersion = result.getOrNull(2) ?: "Necunoscut",
                computeQueue = result.getOrNull(3) == "true",
                deviceLocalMemoryMb = result.getOrNull(4)?.toLongOrNull() ?: 0,
                maxStorageBufferMb = result.getOrNull(5)?.toLongOrNull() ?: 0,
                diagnostic = result.getOrNull(6) ?: "Rezultat incomplet",
                queueExecutionTest = result.getOrNull(7) ?: "not_run",
                computeShaderTest = result.getOrNull(8) ?: "not_run"
            )
        } catch (error: Exception) {
            NativeVulkanInfo(
                false, "Indisponibil", "Indisponibil", false, 0, 0,
                error.message ?: "Eroare la interogarea Vulkan.",
                "not_run",
                "not_run"
            )
        }
    }
}
