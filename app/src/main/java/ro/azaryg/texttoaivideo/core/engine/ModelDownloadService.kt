package ro.azaryg.texttoaivideo.core.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Owns model downloads independently of any Compose screen or Activity.
 * Progress and the last result are persisted so the UI can reconnect after
 * navigation, process recreation, or a temporary loss of the Activity.
 */
class ModelDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var task: Job? = null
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
                task?.cancel(CancellationException("Oprit de utilizator"))
                persist(active = false, status = "Descărcarea a fost oprită. Datele parțiale au fost păstrate.")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_START_WAN, ACTION_START_IMAGE -> Unit
            else -> return START_NOT_STICKY
        }
        if (task?.isActive == true) return START_REDELIVER_INTENT

        val action = request.action ?: return START_NOT_STICKY
        val ids = request.getStringArrayListExtra(EXTRA_MODEL_IDS).orEmpty()
        if (action == ACTION_START_WAN && ids.isEmpty()) {
            persist(false, "Nu au fost selectate componente Wan pentru descărcare.")
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val initial = if (action == ACTION_START_IMAGE) "Se pregătește Stable Diffusion 1.5…" else "Se pregătește descărcarea modelelor Wan…"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification(initial), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification(initial))
        }
        acquireWakeLock()
        persist(true, initial, progress = 0f, downloaded = 0L, total = 0L, speed = 0L)

        task = serviceScope.launch {
            try {
                if (action == ACTION_START_IMAGE) {
                    ImageModelInstaller.downloadAndInstall(applicationContext) { p ->
                        val percent = (p.fraction * 100).toInt()
                        val speed = 0L
                        val message = "${p.status} · $percent%"
                        persist(true, message, p.fraction, p.downloadedBytes, p.totalBytes, speed, modelId = "image")
                        updateNotification(message)
                    }
                    val message = "Stable Diffusion 1.5 instalat și verificat."
                    persist(false, message, 1f, ImageModelInstaller.ARCHIVE_BYTES, ImageModelInstaller.ARCHIVE_BYTES, 0L, success = true)
                    updateNotification(message)
                } else {
                    val selected = WanModelInstaller.catalog.filter { it.id in ids }
                    for ((index, spec) in selected.withIndex()) {
                        val prefix = if (selected.size > 1) "Model ${index + 1}/${selected.size}: " else ""
                        val initialStatus = prefix + "Se pregătește ${spec.title}…"
                        persist(true, initialStatus, modelId = spec.id)
                        updateNotification(initialStatus)
                        WanModelInstaller.download(applicationContext, spec) { p ->
                            val percent = (p.fraction * 100).toInt()
                            val message = "$prefix${spec.title}: $percent% · ${formatBytes(p.downloadedBytes)} / ${formatBytes(p.totalBytes)}"
                            persist(true, message, p.fraction, p.downloadedBytes, p.totalBytes, p.bytesPerSecond, modelId = spec.id)
                            updateNotification(message)
                        }
                        val complete = prefix + "${spec.title}: instalat și verificat SHA-256."
                        persist(true, complete, 1f, spec.sizeBytes, spec.sizeBytes, 0L, modelId = spec.id)
                        updateNotification(complete)
                    }
                    val message = "Toate componentele Wan selectate au fost instalate și verificate."
                    persist(false, message, 1f, success = true)
                    updateNotification(message)
                }
            } catch (cancelled: CancellationException) {
                persist(false, "Descărcare oprită. Fișierul parțial poate fi reluat.")
                throw cancelled
            } catch (error: Throwable) {
                val message = "Eroare la descărcare: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                persist(false, message, success = false)
                updateNotification(message)
            } finally {
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_REDELIVER_INTENT
    }

    override fun onDestroy() {
        task?.cancel()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        runCatching {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TextToAIVideo:ModelDownload").apply {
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
        downloaded: Long = 0L,
        total: Long = 0L,
        speed: Long = 0L,
        success: Boolean = false,
        modelId: String = ""
    ) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, active)
            .putString(KEY_STATUS, status)
            .putFloat(KEY_PROGRESS, progress)
            .putLong(KEY_DOWNLOADED, downloaded)
            .putLong(KEY_TOTAL, total)
            .putLong(KEY_SPEED, speed)
            .putBoolean(KEY_SUCCESS, success)
            .putString(KEY_MODEL_ID, modelId)
            .putLong(KEY_UPDATED, System.currentTimeMillis())
            .apply()
        sendBroadcast(Intent(ACTION_STATE).setPackage(packageName))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Descărcări modele AI", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progresul descărcării și instalării modelelor AI"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun notification(message: String): Notification {
        val stop = PendingIntent.getService(
            this, STOP_REQUEST,
            Intent(this, ModelDownloadService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Text to AI Video · Modele AI")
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

    private fun formatBytes(value: Long): String = when {
        value >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", value / 1_000_000_000.0)
        value >= 1_000_000L -> String.format(Locale.US, "%.0f MB", value / 1_000_000.0)
        else -> "$value B"
    }


    companion object {
        const val ACTION_START_WAN = "ro.azaryg.texttoaivideo.action.DOWNLOAD_WAN_MODELS"
        const val ACTION_START_IMAGE = "ro.azaryg.texttoaivideo.action.DOWNLOAD_IMAGE_MODEL"
        const val ACTION_STOP = "ro.azaryg.texttoaivideo.action.STOP_MODEL_DOWNLOAD"
        const val ACTION_STATE = "ro.azaryg.texttoaivideo.action.MODEL_DOWNLOAD_STATE"
        const val EXTRA_MODEL_IDS = "model_ids"
        const val PREFS_NAME = "model_download_state"
        const val KEY_ACTIVE = "active"
        const val KEY_STATUS = "status"
        const val KEY_PROGRESS = "progress"
        const val KEY_DOWNLOADED = "downloaded"
        const val KEY_TOTAL = "total"
        const val KEY_SPEED = "speed"
        const val KEY_SUCCESS = "success"
        const val KEY_MODEL_ID = "model_id"
        const val KEY_UPDATED = "updated"
        private const val CHANNEL_ID = "model_downloads"
        private const val NOTIFICATION_ID = 2410
        private const val STOP_REQUEST = 2411
    }
}
