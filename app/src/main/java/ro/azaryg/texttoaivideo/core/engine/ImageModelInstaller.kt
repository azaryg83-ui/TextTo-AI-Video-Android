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
import java.util.zip.ZipInputStream

data class ImageModelProgress(val downloadedBytes: Long, val totalBytes: Long, val status: String) {
    val fraction: Float get() = if (totalBytes <= 0L) 0f else (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

/** Downloads and verifies the community-converted SD 1.5 MediaPipe bundle, then extracts it privately. */
object ImageModelInstaller {
    const val ARCHIVE_BYTES = 2_067_658_596L
    const val REQUIRED_FREE_BYTES = 5_500_000_000L
    const val SHA256 = "b8de2f5c339b63d9b9fb6c17d56b73128597e1189bda43965d86bc829b3cfc96"
    private const val DOWNLOAD_URL = "https://huggingface.co/cuesetac/sd15-mediapipe/resolve/main/sd15-mediapipe.zip"
    private const val ROOT = "models/sd15-mediapipe"
    private const val ARCHIVE = "sd15-mediapipe.zip"

    fun modelDirectory(context: Context): File = File(context.filesDir, "$ROOT/sd15_bins")
    fun archiveFile(context: Context): File = File(context.filesDir, "$ROOT/$ARCHIVE")
    fun isInstalled(context: Context): Boolean {
        val dir = modelDirectory(context)
        return dir.isDirectory && dir.listFiles()?.any { it.isFile && it.extension == "bin" } == true &&
            File(dir, "bpe_simple_vocab_16e6.txt").isFile
    }
    fun availableBytes(context: Context): Long = context.filesDir.usableSpace

    suspend fun downloadAndInstall(context: Context, onProgress: suspend (ImageModelProgress) -> Unit): File =
        withContext(Dispatchers.IO) {
            val ctx = currentCoroutineContext()
            val root = File(context.filesDir, ROOT)
            if (!root.exists() && !root.mkdirs()) error("Nu pot crea directorul pentru modelul de imagini.")
            if (availableBytes(context) < REQUIRED_FREE_BYTES) {
                error("Sunt necesari cel puțin 5,5 GB liberi pentru descărcare și extragere în siguranță.")
            }
            val archive = archiveFile(context)
            val partial = File(root, "$ARCHIVE.part")
            var offset = if (partial.isFile) partial.length() else 0L
            val connection = (URL(DOWNLOAD_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 30_000
                readTimeout = 90_000
                instanceFollowRedirects = true
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "TextToAIVideo-Android")
                if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
            }
            try {
                connection.connect()
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                    error("Serverul modelului a răspuns cu HTTP $code.")
                }
                val append = code == HttpURLConnection.HTTP_PARTIAL
                if (offset > 0L && !append) {
                    partial.delete()
                    offset = 0L
                }
                var downloaded = if (append) offset else 0L
                connection.inputStream.use { input ->
                    FileOutputStream(partial, append).use { output ->
                        val buffer = ByteArray(1024 * 1024)
                        var last = System.nanoTime()
                        while (true) {
                            ctx.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            downloaded += count
                            val now = System.nanoTime()
                            if (now - last > 500_000_000L) {
                                onProgress(ImageModelProgress(downloaded, ARCHIVE_BYTES, "Se descarcă modelul de imagini…"))
                                last = now
                            }
                        }
                        output.fd.sync()
                    }
                }
                ctx.ensureActive()
                onProgress(ImageModelProgress(downloaded, ARCHIVE_BYTES, "Se verifică integritatea SHA-256…"))
                if (downloaded != ARCHIVE_BYTES) error("Arhiva este incompletă ($downloaded / $ARCHIVE_BYTES bytes). Poți relua descărcarea.")
                val digest = MessageDigest.getInstance("SHA-256")
                FileInputStream(partial).use { input ->
                    val buffer = ByteArray(2 * 1024 * 1024)
                    while (true) {
                        ctx.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(SHA256, true)) {
                    partial.delete()
                    error("Verificarea SHA-256 a eșuat. Arhiva invalidă a fost ștearsă.")
                }
                if (archive.exists()) archive.delete()
                if (!partial.renameTo(archive)) error("Nu pot finaliza arhiva verificată.")
            } finally {
                connection.disconnect()
            }

            val staging = File(root, "sd15_bins.installing")
            staging.deleteRecursively()
            if (!staging.mkdirs()) error("Nu pot crea directorul temporar de instalare.")
            try {
                ZipInputStream(archive.inputStream().buffered()).use { zip ->
                    val buffer = ByteArray(1024 * 1024)
                    var extracted = 0L
                    while (true) {
                        ctx.ensureActive()
                        val entry = zip.nextEntry ?: break
                        val normalized = entry.name.replace(92.toChar(), '/')
                        if (normalized.startsWith("/") || normalized.split('/').any { it == ".." }) {
                            error("Arhiva conține o cale invalidă.")
                        }
                        val relative = normalized.removePrefix("sd15_bins/").trimStart('/')
                        if (relative.isNotBlank() && !entry.isDirectory) {
                            val target = File(staging, relative).canonicalFile
                            if (!target.toPath().startsWith(staging.canonicalFile.toPath())) error("Arhiva conține o cale în afara directorului.")
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { output ->
                                while (true) {
                                    ctx.ensureActive()
                                    val n = zip.read(buffer)
                                    if (n < 0) break
                                    extracted += n
                                    if (extracted > 5_000_000_000L) error("Modelul extras depășește limita de siguranță de 5 GB.")
                                    output.write(buffer, 0, n)
                                }
                            }
                        }
                        zip.closeEntry()
                    }
                }
                val bins = staging.listFiles()?.any { it.isFile && it.extension == "bin" } == true
                if (!bins || !File(staging, "bpe_simple_vocab_16e6.txt").isFile) {
                    error("Arhiva nu conține structura MediaPipe SD 1.5 așteptată.")
                }
                val destination = modelDirectory(context)
                destination.deleteRecursively()
                if (!staging.renameTo(destination)) error("Nu pot instala directorul modelului.")
                archive.delete()
                onProgress(ImageModelProgress(ARCHIVE_BYTES, ARCHIVE_BYTES, "Modelul Stable Diffusion 1.5 este instalat și verificat."))
                destination
            } catch (error: Exception) {
                staging.deleteRecursively()
                throw error
            }
        }
}
