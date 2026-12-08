package ro.azaryg.texttoaivideo.core.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class WanModelFileSpec(
    val id: String,
    val title: String,
    val fileName: String,
    val repository: String,
    val revision: String,
    val sizeBytes: Long,
    val role: String,
    val repositoryPath: String = fileName,
    val expectedSha256: String? = null
) {
    val downloadUrl: String
        get() = "https://huggingface.co/${repository}/resolve/${revision}/${repositoryPath}?download=true"

    val checksumUrl: String
        get() = "https://huggingface.co/${repository}/resolve/${revision}/SHA256SUMS"
}

data class WanModelFileState(
    val spec: WanModelFileSpec,
    val installedBytes: Long,
    val partialBytes: Long,
    val installed: Boolean
)

data class WanModelDownloadProgress(
    val fileId: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long
) {
    val fraction: Float
        get() = if (totalBytes <= 0L) 0f else (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

object WanModelInstaller {
    const val MODEL_DIRECTORY = "models/wan21-t2v-1.3b"
    private const val CONNECT_TIMEOUT_MS = 30_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val BUFFER_SIZE = 4 * 1024 * 1024L
    private const val STORAGE_RESERVE_BYTES = 512L * 1024L * 1024L

    val catalog = listOf(
        WanModelFileSpec(
            id = "diffusion",
            title = "Wan 2.1 T2V 1.3B · FP16 oficial",
            fileName = "wan2.1_t2v_1.3B_fp16.safetensors",
            repository = "Comfy-Org/Wan_2.1_ComfyUI_repackaged",
            revision = "076edd32f85faa9a30e6f6421c22089fb68ad390",
            sizeBytes = 3_050_000_000L,
            role = "Modelul principal Wan 2.1 T2V 1.3B",
            repositoryPath = "split_files/diffusion_models/wan2.1_t2v_1.3B_fp16.safetensors",
            expectedSha256 = "be531024cd9018cb5b48c40cfbb6a6191645b1c792eb8bf4f8c1c6e10f924dc5"
        ),
        WanModelFileSpec(
            id = "encoder",
            title = "UMT5-XXL · Q4_K_M",
            fileName = "umt5-xxl-encoder-Q4_K_M.gguf",
            repository = "off-grid-ai/Video-Companions-GGUF",
            revision = "18b5ae5e93799acd6cd20819f898ff60f4b822d1",
            sizeBytes = 3_655_000_000L,
            role = "Encoderul de text necesar promptului"
        ),
        WanModelFileSpec(
            id = "vae",
            title = "Wan 2.1 VAE",
            fileName = "wan_2.1_vae.safetensors",
            repository = "off-grid-ai/Video-Companions-GGUF",
            revision = "18b5ae5e93799acd6cd20819f898ff60f4b822d1",
            sizeBytes = 254_000_000L,
            role = "Componenta VAE pentru decodarea cadrelor"
        )
    )

    fun modelDirectory(context: Context): File =
        File(context.applicationContext.filesDir, MODEL_DIRECTORY)

    fun inspect(context: Context): List<WanModelFileState> {
        val directory = modelDirectory(context)
        return catalog.map { spec ->
            val finalFile = File(directory, spec.fileName)
            val partialFile = File(directory, "${spec.fileName}.part")
            WanModelFileState(
                spec = spec,
                installedBytes = if (finalFile.isFile) finalFile.length() else 0L,
                partialBytes = if (partialFile.isFile) partialFile.length() else 0L,
                installed = finalFile.isFile && finalFile.length() > 0L
            )
        }
    }

    fun availableStorageBytes(context: Context): Long =
        context.applicationContext.filesDir.usableSpace

    fun requiredBytesForMissing(context: Context): Long =
        inspect(context).filterNot { it.installed }.sumOf { it.spec.sizeBytes } + STORAGE_RESERVE_BYTES

    suspend fun download(
        context: Context,
        spec: WanModelFileSpec,
        onProgress: suspend (WanModelDownloadProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val coroutineContext = currentCoroutineContext()
        val directory = modelDirectory(context)
        if (!directory.exists() && !directory.mkdirs()) {
            error("Nu pot crea directorul privat pentru modele.")
        }

        val destination = File(directory, spec.fileName)
        val partial = File(directory, "${spec.fileName}.part")
        val etagFile = File(directory, "${spec.fileName}.etag")
        val expectedHash = fetchExpectedSha256(spec)
        coroutineContext.ensureActive()

        if (destination.isFile && destination.length() > 0L) {
            if (sha256(destination, coroutineContext).equals(expectedHash, ignoreCase = true)) {
                return@withContext destination
            }
            destination.delete()
        }

        val offset = if (partial.isFile) partial.length() else 0L
        val previousEtag = etagFile.takeIf { it.isFile }?.readText()?.trim().orEmpty()
        val connection = (URL(spec.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "TextToAIVideo-Android/0.1")
            if (offset > 0L) {
                setRequestProperty("Range", "bytes=${offset}-")
                if (previousEtag.isNotBlank()) setRequestProperty("If-Range", previousEtag)
            }
        }

        try {
            connection.connect()
            val response = connection.responseCode

            if (response == 416) {
                if (partial.isFile && sha256(partial, coroutineContext).equals(expectedHash, ignoreCase = true)) {
                    if (destination.exists()) destination.delete()
                    if (!partial.renameTo(destination)) error("Nu pot finaliza fișierul descărcat.")
                    etagFile.delete()
                    return@withContext destination
                }
                partial.delete()
                etagFile.delete()
                error("Serverul a respins reluarea descărcării. Fișierul parțial a fost resetat; apasă din nou Descarcă.")
            }
            if (response != HttpURLConnection.HTTP_OK && response != HttpURLConnection.HTTP_PARTIAL) {
                error("Serverul de modele a răspuns cu HTTP ${response}.")
            }

            val append = response == HttpURLConnection.HTTP_PARTIAL
            if (append) {
                val range = connection.getHeaderField("Content-Range").orEmpty()
                val start = Regex("^bytes (\\d+)-", RegexOption.IGNORE_CASE)
                    .find(range)?.groupValues?.getOrNull(1)?.toLongOrNull()
                if (start != offset) {
                    partial.delete()
                    etagFile.delete()
                    error("Serverul a returnat un interval de date neașteptat. Reia descărcarea.")
                }
            }

            val responseEtag = connection.getHeaderField("ETag").orEmpty()
            if (responseEtag.isNotBlank()) etagFile.writeText(responseEtag)

            val contentRangeTotal = Regex("/(\\d+)$").find(connection.getHeaderField("Content-Range").orEmpty())
                ?.groupValues?.getOrNull(1)?.toLongOrNull()
            val responseLength = connection.contentLengthLong
            val verifiedTotalBytes = contentRangeTotal ?: if (responseLength > 0L) {
                responseLength + if (append) offset else 0L
            } else 0L
            val displayTotalBytes = verifiedTotalBytes.takeIf { it > 0L } ?: spec.sizeBytes

            var downloaded = if (append) offset else 0L
            val startedAt = System.nanoTime()
            val input = connection.inputStream
            FileOutputStream(partial, append).use { output ->
                input.use { stream ->
                    val buffer = ByteArray(BUFFER_SIZE.toInt())
                    var lastReport = startedAt
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = stream.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        val now = System.nanoTime()
                        if (now - lastReport >= 350_000_000L) {
                            val elapsed = ((now - startedAt) / 1_000_000_000.0).coerceAtLeast(0.001)
                            val speed = ((downloaded - (if (append) offset else 0L)) / elapsed).toLong()
                            onProgress(WanModelDownloadProgress(spec.id, downloaded, displayTotalBytes, speed))
                            lastReport = now
                        }
                    }
                    output.fd.sync()
                }
            }

            coroutineContext.ensureActive()
            onProgress(WanModelDownloadProgress(spec.id, downloaded, displayTotalBytes, 0L))
            if (downloaded <= 0L || (verifiedTotalBytes > 0L && downloaded != verifiedTotalBytes)) {
                error("Descărcarea s-a încheiat incomplet (${downloaded} / ${displayTotalBytes} bytes). Fișierul parțial a fost păstrat pentru reluare.")
            }

            val actualHash = sha256(partial, coroutineContext)
            if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                partial.delete()
                etagFile.delete()
                error("Verificarea SHA-256 a eșuat pentru ${spec.fileName}. Fișierul invalid a fost șters.")
            }

            if (destination.exists() && !destination.delete()) error("Nu pot înlocui fișierul model existent.")
            if (!partial.renameTo(destination)) error("Verificarea a reușit, dar nu pot instala fișierul în directorul modelelor.")
            etagFile.delete()
            destination
        } finally {
            connection.disconnect()
        }
    }

    suspend fun verify(context: Context, spec: WanModelFileSpec): Boolean = withContext(Dispatchers.IO) {
        val file = File(modelDirectory(context), spec.fileName)
        if (!file.isFile || file.length() <= 0L) return@withContext false
        val expected = fetchExpectedSha256(spec)
        sha256(file, currentCoroutineContext()).equals(expected, ignoreCase = true)
    }

    fun delete(context: Context, spec: WanModelFileSpec) {
        val directory = modelDirectory(context)
        File(directory, spec.fileName).delete()
        File(directory, "${spec.fileName}.part").delete()
        File(directory, "${spec.fileName}.etag").delete()
    }

    private fun fetchExpectedSha256(spec: WanModelFileSpec): String {
        spec.expectedSha256?.let { return it }
        val connection = (URL(spec.checksumUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "TextToAIVideo-Android/0.1")
        }
        try {
            val response = connection.responseCode
            if (response != HttpURLConnection.HTTP_OK) error("Nu pot prelua manifestul SHA-256 (HTTP ${response}).")
            val manifest = connection.inputStream.bufferedReader().use { it.readText() }
            val entry = manifest.lineSequence().mapNotNull { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@mapNotNull null
                val parts = trimmed.split(Regex("\\s+"), limit = 2)
                if (parts.size != 2) return@mapNotNull null
                val fileName = parts[1].trim().removePrefix("*").trim()
                if (fileName == spec.fileName && parts[0].matches(Regex("[a-fA-F0-9]{64}"))) parts[0] else null
            }.singleOrNull()
            return entry ?: error("Manifestul oficial nu conține un checksum SHA-256 unic pentru ${spec.fileName}.")
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File, coroutineContext: kotlin.coroutines.CoroutineContext): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(2 * 1024 * 1024)
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }
}
