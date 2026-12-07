package ro.azaryg.texttoaivideo.core.render

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.media.MediaScannerConnection
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Creates a real H.264 MP4 from user-selected still images using AndroidX Media3 Transformer.
 * This is a deterministic image-sequence renderer, not AI-generated motion.
 */
@UnstableApi
object ImageSequenceExporter {
    fun export(
        context: Context,
        imageUris: List<Uri>,
        secondsPerImage: Int,
        onStatus: (String) -> Unit,
        onSuccess: (Uri) -> Unit,
        onError: (String) -> Unit
    ) {
        require(imageUris.isNotEmpty()) { "Selectează cel puțin o imagine." }
        require(imageUris.size <= MAX_IMAGES) { "Poți folosi maximum $MAX_IMAGES imagini într-un singur export." }
        require(secondsPerImage in MIN_SECONDS..MAX_SECONDS) { "Durata unei imagini trebuie să fie între $MIN_SECONDS și $MAX_SECONDS secunde." }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val tempFile = File(context.cacheDir, "text_to_ai_video_$timestamp.mp4")
        if (tempFile.exists()) tempFile.delete()

        val editedItems = imageUris.map { uri ->
            val mediaItem = MediaItem.Builder()
                .setUri(uri)
                .setImageDurationMs(secondsPerImage * 1000L)
                .build()
            EditedMediaItem.Builder(mediaItem)
                .setFrameRate(FRAME_RATE)
                .build()
        }
        val sequence = EditedMediaItemSequence.withVideoFrom(editedItems)
        val composition = Composition.Builder(sequence).build()

        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                try {
                    onStatus("Videoclipul a fost randat. Se salvează în Galerie…")
                    val savedUri = copyToMovies(context, tempFile, "TextToAI_$timestamp.mp4")
                    tempFile.delete()
                    onSuccess(savedUri)
                } catch (error: Exception) {
                    tempFile.delete()
                    onError("Videoclipul a fost randat, dar salvarea a eșuat: ${error.localizedMessage ?: "eroare necunoscută"}")
                }
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException
            ) {
                tempFile.delete()
                onError("Exportul MP4 a eșuat: ${exportException.localizedMessage ?: exportException.errorCodeName}")
            }
        }

        try {
            onStatus("Se pregătește exportul MP4…")
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .addListener(listener)
                .build()
            transformer.start(composition, tempFile.absolutePath)
            onStatus("Se generează videoclipul MP4…")
        } catch (error: Exception) {
            tempFile.delete()
            onError("Nu s-a putut porni exportul: ${error.localizedMessage ?: "eroare necunoscută"}")
        }
    }

    private fun copyToMovies(context: Context, source: File, displayName: String): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/TextToAIVideo")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val destination = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Telefonul nu a putut crea fișierul video în Galerie.")
            try {
                resolver.openOutputStream(destination)?.use { output ->
                    FileInputStream(source).use { input -> input.copyTo(output) }
                } ?: error("Nu s-a putut deschide fișierul video pentru salvare.")
                val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(destination, publish, null, null)
                return destination
            } catch (error: Exception) {
                resolver.delete(destination, null, null)
                throw error
            }
        }

        val movies = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: error("Folderul Movies nu este disponibil.")
        val destination = File(movies, displayName)
        FileInputStream(source).use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
        MediaScannerConnection.scanFile(context, arrayOf(destination.absolutePath), arrayOf("video/mp4"), null)
        return Uri.fromFile(destination)
    }

    const val MAX_IMAGES = 20
    const val MIN_SECONDS = 2
    const val MAX_SECONDS = 15
    private const val FRAME_RATE = 30
}
