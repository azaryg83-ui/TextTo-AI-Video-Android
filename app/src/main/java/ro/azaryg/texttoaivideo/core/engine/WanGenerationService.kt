package ro.azaryg.texttoaivideo.core.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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

/**
 * Keeps Wan inference alive when the activity is backgrounded or the screen turns off.
 * Progress is persisted so the UI can reconnect after activity recreation.
 */
class WanGenerationService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var generationJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var stopRequested = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRequested = true
                // Native inference does not observe coroutine cancellation while blocked in JNI.
                val nativeStopped = WanVideoGenerator.stopActiveProcess()
                generationJob?.cancel(CancellationException("Generation stopped by user"))
                persist(
                    active = false,
                    status = if (nativeStopped) "Generarea a fost oprită de utilizator. Procesul nativ Wan a fost terminat." else "Generarea a fost oprită de utilizator. Nu exista un proces Wan activ.",
                    logs = readLogs() + "Comandă ACTION_STOP recepționată la ${System.currentTimeMillis()}."
                )
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().remove(KEY_PROMPT).remove(KEY_PROMPTS).apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_START -> Unit
            null -> return START_NOT_STICKY
            else -> return START_NOT_STICKY
        }

        if (generationJob?.isActive == true) return START_STICKY
        val missingModels = WanModelInstaller.inspect(applicationContext).filterNot { it.installed }
        if (missingModels.isNotEmpty()) {
            val names = missingModels.joinToString(", ") { it.spec.title }
            persist(
                active = false,
                status = "Generarea a fost blocată: lipsesc modele Wan. Instalează din Managerul modelelor AI: $names",
                logs = listOf("Nu s-a pornit inferența. Fișierele necesare nu sunt instalate.")
            )
            stopSelf(startId)
            return START_NOT_STICKY
        }
        stopRequested = false
        val preferences = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val restoredPrompt = if (intent == null) preferences.getString(KEY_PROMPT, "").orEmpty() else ""
        val restoredPrompts = if (intent == null) preferences.getString(KEY_PROMPTS, "").orEmpty()
            .lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList() else emptyList()
        val batchPrompts = intent?.getStringArrayListExtra(EXTRA_PROMPTS)
            ?.map { it.trim() }?.filter { it.isNotBlank() }.orEmpty()
        val prompts = batchPrompts.ifEmpty { restoredPrompts }.ifEmpty {
            (intent?.getStringExtra(EXTRA_PROMPT) ?: restoredPrompt).trim().takeIf { it.isNotBlank() }?.let(::listOf).orEmpty()
        }
        val prompt = (intent?.getStringExtra(EXTRA_PROMPT) ?: restoredPrompt)
            .trim().ifBlank { prompts.firstOrNull().orEmpty() }
        if (prompt.isBlank()) {
            persist(active = false, status = "Generarea nu poate fi reluată: promptul nu este disponibil.")
            preferences.edit().remove(KEY_PROMPT).remove(KEY_PROMPTS).apply()
            stopSelf(startId)
            return START_NOT_STICKY
        }

        preferences.edit().putString(KEY_PROMPT, prompt).putString(KEY_PROMPTS, prompts.joinToString("\n")).apply()
        // Start each run with a clean result; never show an old error as the new run.
        preferences.edit().putBoolean(KEY_SUCCESS, false).putString(KEY_OUTPUT, "").putString(KEY_LOGS, "").apply()
        persist(active = true, status = "Se pregătește motorul Wan…", logs = emptyList(), success = false, output = "")
        persist(active = true, status = "Serviciul Wan pornește…", logs = emptyList(), success = false, output = "")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, buildNotification("Se pregătește motorul Wan…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, buildNotification("Se pregătește motorul Wan…"))
            }
        } catch (error: Throwable) {
            persist(
                active = false,
                status = "Pornirea serviciului Wan a eșuat: ${error.javaClass.simpleName}: ${error.message.orEmpty()}",
                logs = listOf("Foreground service startup error: ${error.stackTraceToString().take(5000)}")
            )
            stopSelf(startId)
            return START_NOT_STICKY
        }

        acquireWakeLock()
        generationJob = serviceScope.launch {
            try {
                val startupLogs = mutableListOf<String>()
                persist(active = true, status = "Etapa 1/3: verific executabilul Wan Vulkan…", logs = startupLogs)
                updateNotification("Etapa 1/3: verific executabilul Wan Vulkan…")
                val engineCheck = WanEngineRunner.check(applicationContext)
                startupLogs.add(engineCheck.details)
                if (!engineCheck.available) {
                    throw IllegalStateException("Executabilul Wan nu a trecut testul de pornire. ${engineCheck.details}")
                }

                persist(active = true, status = "Etapa 2/3: verific fișierele modelului și memoria…", logs = startupLogs)
                updateNotification("Etapa 2/3: verific fișierele modelului și memoria…")
                val packStatus = WanModelPackPreflight.inspect(applicationContext)
                startupLogs.add(packStatus.summary)
                packStatus.components.forEach { component ->
                    startupLogs.add("${component.label}: ${component.fileName ?: "fișier negăsit"} · ${if (component.present && !component.ambiguous) "OK" else "NEVALID"}")
                }
                if (packStatus.components.any { !it.present || it.ambiguous }) {
                    throw IllegalStateException("Pachetul Wan nu corespunde fișierelor așteptate. ${packStatus.summary}")
                }
                if (!packStatus.readyForModelLoad || packStatus.lowMemory || packStatus.availableRamMb < packStatus.memoryThresholdMb) {
                    throw IllegalStateException(
                        "Memorie RAM insuficientă înainte de inferență: ${packStatus.availableRamMb} MB disponibili din ${packStatus.totalRamMb} MB; prag conservator ${packStatus.memoryThresholdMb} MB. " +
                            "Memorie proces: RSS ${packStatus.processRssMb ?: -1} MB, heap nativ ${packStatus.nativeHeapAllocatedMb} MB, heap maxim aplicație ${packStatus.appMaxHeapMb} MB. " +
                            "Motorul nu a fost pornit pentru a proteja telefonul."
                    )
                }

                persist(active = true, status = "Etapa 3/3: pornesc inferența Wan…", logs = startupLogs)
                updateNotification("Etapa 3/3: pornesc inferența Wan…")
                val outputs = mutableListOf<String>()
                var allSucceeded = true
                var finalStatus = "Producția s-a încheiat."
                for ((index, scenePrompt) in prompts.withIndex()) {
                    if (stopRequested) throw CancellationException("Generation stopped by user")
                    val prefix = if (prompts.size > 1) "Scena ${index + 1}/${prompts.size}: " else ""
                    val currentLogs = readLogs().toMutableList()
                    currentLogs.add("${prefix}Pornesc generarea Wan…")
                    persist(active = true, status = "${prefix}generare în curs…", logs = currentLogs)
                    updateNotification("${prefix}generare în curs…")
                    val result = WanVideoGenerator.generate(applicationContext, scenePrompt) { line ->
                        val current = readLogs().toMutableList()
                        line.lineSequence().filter { it.isNotBlank() }.forEach { current.add("${prefix}$it") }
                        val compact = current.takeLast(MAX_LOG_LINES)
                        persist(active = true, status = compact.lastOrNull() ?: "${prefix}Generare în curs…", logs = compact)
                        updateNotification(compact.lastOrNull() ?: "${prefix}Generare Wan în curs…")
                    }
                    result.outputFile?.takeIf { result.success }?.let { outputs.add(it.absolutePath) }
                    if (!result.success) {
                        allSucceeded = false
                        finalStatus = "${prefix}${result.message}"
                        val failedLogs = readLogs().toMutableList().apply { add(finalStatus) }
                        persist(active = false, status = finalStatus, logs = failedLogs, success = false, output = outputs.joinToString("\\n"))
                        break
                    }
                    finalStatus = "${prefix}clip AVI generat."
                    val completedLogs = readLogs().toMutableList().apply { add("${prefix}${result.message}") }
                    persist(active = true, status = finalStatus, logs = completedLogs, output = outputs.joinToString("\\n"))
                }
                if (allSucceeded) {
                    finalStatus = if (prompts.size > 1)
                        "Au fost generate ${outputs.size}/${prompts.size} clipuri AVI. Montajul MP4 final nu este încă automatizat."
                    else finalStatus
                    persist(active = false, status = finalStatus, logs = readLogs(), success = outputs.size == prompts.size, output = outputs.joinToString("\\n"))
                }
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().remove(KEY_PROMPT).remove(KEY_PROMPTS).apply()
                updateNotification(if (allSucceeded) "Generarea s-a încheiat cu succes." else "Generarea s-a oprit la o scenă cu eroare.")
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            } catch (cancelled: CancellationException) {
                persist(
                    active = false,
                    status = if (stopRequested) "Generarea a fost oprită de utilizator." else "Generarea a fost întreruptă."
                )
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().remove(KEY_PROMPT).remove(KEY_PROMPTS).apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                throw cancelled
            } catch (error: Throwable) {
                persist(
                    active = false,
                    status = "Eroare: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                )
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().remove(KEY_PROMPT).remove(KEY_PROMPTS).apply()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        // Prevent Android from recreating an old generation after the user stopped it.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        WanVideoGenerator.stopActiveProcess()
        generationJob?.cancel()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }


    private fun acquireWakeLock() {
        runCatching {
            val power = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TextToAIVideo:WanInference").apply {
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
        logs: List<String> = readLogs(),
        success: Boolean = false,
        output: String = ""
    ) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, active)
            .putString(KEY_STATUS, status)
            .putString(KEY_LOGS, logs.takeLast(MAX_LOG_LINES).joinToString("\n"))
            .putBoolean(KEY_SUCCESS, success)
            .putString(KEY_OUTPUT, output)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
        sendBroadcast(Intent(ACTION_STATE_UPDATE).setPackage(packageName).apply {
            putExtra(EXTRA_STATE_ACTIVE, active)
            putExtra(EXTRA_STATE_STATUS, status)
            putStringArrayListExtra(EXTRA_STATE_LOGS, ArrayList(logs.takeLast(MAX_LOG_LINES)))
            putExtra(EXTRA_STATE_SUCCESS, success)
            putExtra(EXTRA_STATE_OUTPUT, output)
        })
    }

    private fun readLogs(): List<String> =
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_LOGS, "")
            .orEmpty()
            .lineSequence()
            .filter { it.isNotBlank() }
            .toList()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Generare video AI",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Progresul generării locale Wan 2.1"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        val stopIntent = Intent(this, WanGenerationService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this,
            STOP_REQUEST_CODE,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Text to AI Video · Wan 2.1")
            .setContentText(message.take(180))
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.take(500)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(android.R.drawable.ic_media_pause, "Oprește", stopPendingIntent)
            .build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(message))
    }

    companion object {
        const val ACTION_START = "ro.azaryg.texttoaivideo.action.START_WAN_GENERATION"
        const val ACTION_STOP = "ro.azaryg.texttoaivideo.action.STOP_WAN_GENERATION"
        const val ACTION_STATE_UPDATE = "ro.azaryg.texttoaivideo.action.WAN_STATE_UPDATE"
        const val EXTRA_STATE_ACTIVE = "state_active"
        const val EXTRA_STATE_STATUS = "state_status"
        const val EXTRA_STATE_LOGS = "state_logs"
        const val EXTRA_STATE_SUCCESS = "state_success"
        const val EXTRA_STATE_OUTPUT = "state_output"
        const val EXTRA_PROMPT = "generation_prompt"
        const val EXTRA_PROMPTS = "generation_prompts"
        const val PREFS_NAME = "wan_generation_state"
        const val KEY_ACTIVE = "active"
        const val KEY_STATUS = "status"
        const val KEY_LOGS = "logs"
        const val KEY_SUCCESS = "success"
        const val KEY_OUTPUT = "output"
        const val KEY_PROMPT = "prompt"
        const val KEY_PROMPTS = "prompts"
        const val KEY_UPDATED_AT = "updated_at"

        private const val CHANNEL_ID = "wan_generation"
        private const val NOTIFICATION_ID = 2401
        private const val STOP_REQUEST_CODE = 2402
        private const val MAX_LOG_LINES = 40
    }
}
