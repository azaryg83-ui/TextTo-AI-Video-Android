package ro.azaryg.texttoaivideo.core.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import ro.azaryg.texttoaivideo.core.render.ImageSequenceExporter
import ro.azaryg.texttoaivideo.core.scene.Scene
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@UnstableApi
class ProjectProcessingService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var task: Job? = null
    private var imageInitWatchdog: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = intent ?: return START_NOT_STICKY
        when (request.action) {
            ACTION_STOP -> {
                persist(false, "Generarea imaginilor a fost oprită la cererea utilizatorului.", taskType = "images")
                task?.cancel(CancellationException("Oprit de utilizator"))
                imageInitWatchdog?.cancel()
                stopForeground(STOP_FOREGROUND_REMOVE)
                Process.killProcess(Process.myPid())
                return START_NOT_STICKY
            }
            ACTION_GENERATE_IMAGES, ACTION_EXPORT_MP4 -> Unit
            else -> return START_NOT_STICKY
        }
        if (task?.isActive == true) return START_REDELIVER_INTENT
        val action = request.action ?: return START_NOT_STICKY
        val taskType = if (action == ACTION_GENERATE_IMAGES) "images" else "export"
        persist(true, "Serviciul pornește…", taskType = taskType)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification("Se pregătește operațiunea…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notification("Se pregătește operațiunea…"))
            }
        } catch (error: Throwable) {
            val diagnostic = "Pornirea serviciului Android a eșuat: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
            persist(false, diagnostic, taskType = taskType)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        acquireWakeLock()
        persist(true, "Serviciul a pornit. Se pregătește operațiunea…", taskType = taskType)

        task = serviceScope.launch {
            try {
                when (action) {
                    ACTION_GENERATE_IMAGES -> {
                        val texts = request.getStringArrayListExtra(EXTRA_SCENE_TEXTS).orEmpty()
                        val indexes = request.getIntegerArrayListExtra(EXTRA_SCENE_INDEXES).orEmpty()
                        val scenes = texts.mapIndexed { i, text ->
                            val index = indexes.getOrNull(i) ?: i + 1
                            Scene(index, text, 0, text.length)
                        }
                        check(scenes.isNotEmpty()) { "Nu există scene pentru generarea imaginilor." }
                        val generated = LocalSceneImageGenerator.generateAll(applicationContext, scenes) { p ->
                            val fraction = p.completed.toFloat() / p.total.coerceAtLeast(1)
                            val message = "Generez imaginile scenelor: ${p.completed}/${p.total} · ${p.sceneText}"
                            persist(true, message, fraction, taskType = "images")
                            updateNotification(message)
                        }
                        val paths = generated.joinToString("\n") { it.toString() }
                        persist(false, "Au fost generate ${generated.size} imagini pentru scene.", 1f, taskType = "images", output = paths, success = true)
                        updateNotification("Generarea imaginilor s-a încheiat.")
                    }
                    ACTION_EXPORT_MP4 -> {
                        val uris = request.getStringArrayListExtra(EXTRA_IMAGE_URIS).orEmpty().map(Uri::parse)
                        val seconds = request.getIntExtra(EXTRA_SECONDS_PER_IMAGE, 5)
                        val result = exportMp4(uris, seconds) { message ->
                            persist(true, message, taskType = "export")
                            updateNotification(message)
                        }
                        persist(false, "Videoclip MP4 salvat în Galerie.", 1f, taskType = "export", output = result.toString(), success = true)
                        updateNotification("Exportul MP4 s-a încheiat.")
                    }
                }
            } catch (cancelled: CancellationException) {
                persist(false, "Operațiunea a fost întreruptă. Poți relua.")
                throw cancelled
            } catch (error: Throwable) {
                val message = "Eroare: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                persist(false, message, success = false)
                updateNotification(message)
            } finally {
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        if (action == ACTION_GENERATE_IMAGES) {
            imageInitWatchdog?.cancel()
            imageInitWatchdog = serviceScope.launch {
                delay(12L * 60L * 1000L)
                val state = getSharedPreferences(PREFS_NAME, MODE_PRIVATE or MODE_MULTI_PROCESS)
                val active = state.getBoolean(KEY_ACTIVE, false)
                val type = state.getString(KEY_TYPE, "")
                val status = state.getString(KEY_STATUS, "").orEmpty()
                if (active && type == "images" && status.contains("MediaPipe", ignoreCase = true)) {
                    persist(false, "MediaPipe nu a terminat inițializarea în 12 minute. Procesul motorului a fost repornit în siguranță; verifică instalarea modelului și încearcă din nou.", taskType = "images")
                    Process.killProcess(Process.myPid())
                }
            }
        }
        return START_REDELIVER_INTENT
    }

    private suspend fun exportMp4(uris: List<Uri>, seconds: Int, onStatus: (String) -> Unit): Uri =
        suspendCancellableCoroutine { continuation ->
            ImageSequenceExporter.export(
                context = applicationContext,
                imageUris = uris,
                secondsPerImage = seconds,
                onStatus = onStatus,
                onSuccess = { uri -> if (continuation.isActive) continuation.resume(uri) },
                onError = { message -> if (continuation.isActive) continuation.resumeWithException(IllegalStateException(message)) }
            )
        }

    private fun acquireWakeLock() {
        runCatching {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TextToAIVideo:ProjectProcessing").apply {
                setReferenceCounted(false)
                acquire(6L * 60L * 60L * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    private fun persist(
        active: Boolean,
        status: String,
        progress: Float = 0f,
        taskType: String = "",
        output: String = "",
        success: Boolean = false
    ) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, active)
            .putString(KEY_STATUS, status)
            .putFloat(KEY_PROGRESS, progress)
            .putString(KEY_TYPE, taskType)
            .putString(KEY_OUTPUT, output)
            .putBoolean(KEY_SUCCESS, success)
            .putLong(KEY_UPDATED, System.currentTimeMillis())
            .commit()
        sendBroadcast(
            Intent(ACTION_STATE).setPackage(packageName)
                .putExtra(KEY_ACTIVE, active)
                .putExtra(KEY_STATUS, status)
                .putExtra(KEY_PROGRESS, progress)
                .putExtra(KEY_TYPE, taskType)
                .putExtra(KEY_OUTPUT, output)
                .putExtra(KEY_SUCCESS, success)
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Procesare proiect video", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progresul generării imaginilor și exportului MP4"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun notification(message: String): Notification {
        val stop = PendingIntent.getService(
            this, STOP_REQUEST,
            Intent(this, ProjectProcessingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Text to AI Video · Procesare")
            .setContentText(message.take(160))
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.take(400)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(android.R.drawable.ic_media_pause, "Oprește", stop)
            .build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(message))
    }

    override fun onDestroy() {
        task?.cancel()
        imageInitWatchdog?.cancel()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_GENERATE_IMAGES = "ro.azaryg.texttoaivideo.action.GENERATE_SCENE_IMAGES"
        const val ACTION_EXPORT_MP4 = "ro.azaryg.texttoaivideo.action.EXPORT_MP4"
        const val ACTION_STOP = "ro.azaryg.texttoaivideo.action.STOP_PROJECT_PROCESSING"
        const val ACTION_STATE = "ro.azaryg.texttoaivideo.action.PROJECT_PROCESSING_STATE"
        const val EXTRA_SCENE_TEXTS = "scene_texts"
        const val EXTRA_SCENE_INDEXES = "scene_indexes"
        const val EXTRA_IMAGE_URIS = "image_uris"
        const val EXTRA_SECONDS_PER_IMAGE = "seconds_per_image"
        const val PREFS_NAME = "project_processing_state"
        const val KEY_ACTIVE = "active"
        const val KEY_STATUS = "status"
        const val KEY_PROGRESS = "progress"
        const val KEY_TYPE = "task_type"
        const val KEY_OUTPUT = "output"
        const val KEY_SUCCESS = "success"
        const val KEY_UPDATED = "updated"
        private const val CHANNEL_ID = "project_processing"
        private const val NOTIFICATION_ID = 2420
        private const val STOP_REQUEST = 2421
    }
}
