package ro.azaryg.texttoaivideo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ro.azaryg.texttoaivideo.core.device.NativeVulkanInfo
import ro.azaryg.texttoaivideo.core.device.NativeVulkanProbe
import ro.azaryg.texttoaivideo.core.engine.WanModelDownloadProgress
import ro.azaryg.texttoaivideo.core.engine.WanModelFileSpec
import ro.azaryg.texttoaivideo.core.engine.ImageModelInstaller
import ro.azaryg.texttoaivideo.core.engine.ImageModelProgress
import ro.azaryg.texttoaivideo.core.engine.WanModelInstaller
import ro.azaryg.texttoaivideo.core.engine.WanModelPackPreflight
import ro.azaryg.texttoaivideo.core.engine.WanModelPackStatus
import ro.azaryg.texttoaivideo.core.engine.WanModelFileState
import java.util.Locale

private data class ModelUiState(
    val status: String,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSecond: Long = 0L
)

@Composable
fun AiModelManagerScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf(WanModelInstaller.inspect(context)) }
    var uiStates by remember {
        mutableStateOf(
            WanModelInstaller.catalog.associate { it.id to ModelUiState("Neverificat") }
        )
    }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var activeFileId by remember { mutableStateOf<String?>(null) }
    var verifyingFileId by remember { mutableStateOf<String?>(null) }
    var diagnostic by remember { mutableStateOf<WanModelPackStatus?>(null) }
    var vulkanDiagnostic by remember { mutableStateOf<NativeVulkanInfo?>(null) }
    var diagnosticRunning by remember { mutableStateOf(false) }
    var pageMessage by remember { mutableStateOf("Modelele sunt păstrate în spațiul privat al aplicației.") }
    var imageModelInstalled by remember { mutableStateOf(ImageModelInstaller.isInstalled(context)) }
    var imageModelProgress by remember { mutableStateOf(ImageModelProgress(0L, ImageModelInstaller.ARCHIVE_BYTES, "Modelul de imagini nu este instalat.")) }
    var imageModelJob by remember { mutableStateOf<Job?>(null) }
    var showDelete by remember { mutableStateOf<WanModelFileSpec?>(null) }

    fun refreshFiles() {
        files = WanModelInstaller.inspect(context)
    }

    suspend fun downloadFile(spec: WanModelFileSpec) {
        activeFileId = spec.id
        uiStates = uiStates + (spec.id to ModelUiState("Se pregătește verificarea checksum-ului…"))
        try {
            val installed = WanModelInstaller.download(context, spec) { progress: WanModelDownloadProgress ->
                withContext(Dispatchers.Main.immediate) {
                    uiStates = uiStates + (spec.id to ModelUiState(
                        status = "Se descarcă",
                        progress = progress.fraction,
                        downloadedBytes = progress.downloadedBytes,
                        totalBytes = progress.totalBytes,
                        speedBytesPerSecond = progress.bytesPerSecond
                    ))
                }
            }
            uiStates = uiStates + (spec.id to ModelUiState("Instalat și verificat SHA-256"))
            pageMessage = "${spec.title} a fost instalat cu succes."
            refreshFiles()
        } catch (cancelled: CancellationException) {
            uiStates = uiStates + (spec.id to ModelUiState("Întrerupt — poți relua descărcarea"))
            pageMessage = "Descărcarea a fost întreruptă. Datele parțiale au fost păstrate."
            throw cancelled
        } catch (error: Exception) {
            uiStates = uiStates + (spec.id to ModelUiState("Eroare: ${error.message.orEmpty()}"))
            pageMessage = "Nu s-a putut instala ${spec.title}."
            refreshFiles()
            throw error
        } finally {
            activeFileId = null
        }
    }

    fun runDiagnostic() {
        if (diagnosticRunning || activeJob?.isActive == true || verifyingFileId != null) return
        scope.launch {
            diagnosticRunning = true
            pageMessage = "Se verifică fișierele și memoria disponibilă…"
            try {
                diagnostic = WanModelPackPreflight.inspect(context)
                vulkanDiagnostic = withContext(Dispatchers.IO) { NativeVulkanProbe.run(context) }
                pageMessage = "Diagnostic complet. Testele Vulkan verifică GPU-ul, nu inferența Wan."
            } catch (error: Exception) {
                pageMessage = "Diagnosticul a eșuat: ${error.message.orEmpty()}"
            } finally {
                diagnosticRunning = false
            }
        }
    }

    fun verifyFile(spec: WanModelFileSpec) {
        if (activeJob?.isActive == true || verifyingFileId != null) return
        scope.launch {
            verifyingFileId = spec.id
            uiStates = uiStates + (spec.id to ModelUiState("Se verifică SHA-256…"))
            try {
                val valid = WanModelInstaller.verify(context, spec)
                uiStates = uiStates + (spec.id to ModelUiState(if (valid) "Integritate confirmată · SHA-256 valid" else "Fișier corupt sau checksum diferit"))
                pageMessage = if (valid) "${spec.title}: verificarea integrității a reușit." else "${spec.title}: fișierul trebuie reinstalat."
            } catch (error: Exception) {
                uiStates = uiStates + (spec.id to ModelUiState("Verificare eșuată: ${error.message.orEmpty()}"))
            } finally {
                verifyingFileId = null
            }
        }
    }

    fun startDownload(spec: WanModelFileSpec? = null) {
        if (activeJob?.isActive == true || verifyingFileId != null) return
        val missing = if (spec == null) {
            files.filterNot { it.installed }.map { it.spec }
        } else {
            listOf(spec)
        }
        if (missing.isEmpty()) {
            pageMessage = "Toate componentele sunt deja prezente. Folosește Verifică pentru controlul integrității."
            return
        }
        val required = missing.sumOf { spec ->
            val partial = files.firstOrNull { it.spec.id == spec.id }?.partialBytes ?: 0L
            (spec.sizeBytes - partial).coerceAtLeast(0L)
        } + 512L * 1024L * 1024L
        val available = WanModelInstaller.availableStorageBytes(context)
        if (available < required) {
            pageMessage = "Spațiu insuficient. Sunt necesari aproximativ ${formatBytes(required)} liberi, inclusiv rezerva de siguranță."
            return
        }
        activeJob = scope.launch {
            try {
                for (file in missing) downloadFile(file)
                refreshFiles()
                pageMessage = "Pachetul selectat a fost instalat și verificat."
            } catch (cancelled: CancellationException) {
                pageMessage = "Descărcarea a fost oprită. Fișierul parțial poate fi reluat."
                throw cancelled
            } catch (error: Exception) {
                pageMessage = "Instalarea s-a oprit: ${error.message.orEmpty()}"
            } finally {
                activeJob = null
                refreshFiles()
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshFiles()
        imageModelInstalled = ImageModelInstaller.isInstalled(context)
    }

    fun installImageModel() {
        if (imageModelJob?.isActive == true || imageModelInstalled) return
        if (ImageModelInstaller.availableBytes(context) < ImageModelInstaller.REQUIRED_FREE_BYTES) {
            imageModelProgress = imageModelProgress.copy(status = "Spațiu insuficient. Sunt necesari cel puțin 5,5 GB liberi.")
            return
        }
        imageModelJob = scope.launch {
            try {
                imageModelProgress = ImageModelProgress(0L, ImageModelInstaller.ARCHIVE_BYTES, "Se pregătește descărcarea…")
                ImageModelInstaller.downloadAndInstall(context) { progress ->
                    withContext(Dispatchers.Main.immediate) { imageModelProgress = progress }
                }
                imageModelInstalled = ImageModelInstaller.isInstalled(context)
                pageMessage = "Stable Diffusion 1.5 este instalat local."
            } catch (cancelled: CancellationException) {
                imageModelProgress = imageModelProgress.copy(status = "Descărcare întreruptă. Poți relua.")
                throw cancelled
            } catch (error: Exception) {
                imageModelProgress = imageModelProgress.copy(status = "Eroare: ${error.message.orEmpty()}")
            } finally {
                imageModelJob = null
                imageModelInstalled = ImageModelInstaller.isInstalled(context)
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Manager modele AI", style = MaterialTheme.typography.titleLarge)
            Text(
                "Wan 2.1 T2V 1.3B · instalare locală, descărcări reluabile și verificare SHA-256",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Generator local de imagini · Stable Diffusion 1.5", style = MaterialTheme.typography.titleMedium)
                Text("Generează imagini din descrierile scenelor direct pe telefon. După instalarea modelului, inferența funcționează offline, fără API sau abonament.")
                Text("Pachet extern: aproximativ 2,07 GB descărcare; necesită minimum 5,5 GB spațiu liber pentru instalare. Licență CreativeML OpenRAIL-M.")
                Text("Spațiu liber: ${formatBytes(ImageModelInstaller.availableBytes(context))}", style = MaterialTheme.typography.labelLarge)
                Text(if (imageModelInstalled) "Model instalat și structură verificată." else imageModelProgress.status, style = MaterialTheme.typography.bodySmall)
                if (imageModelJob?.isActive == true || imageModelProgress.downloadedBytes > 0L) {
                    LinearProgressIndicator(progress = { imageModelProgress.fraction }, modifier = Modifier.fillMaxWidth())
                    Text("${formatBytes(imageModelProgress.downloadedBytes)} / ${formatBytes(imageModelProgress.totalBytes)} · ${(imageModelProgress.fraction * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                }
                Button(
                    onClick = { installImageModel() },
                    enabled = !imageModelInstalled && imageModelJob?.isActive != true,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (imageModelInstalled) "Model instalat" else if (imageModelJob?.isActive == true) "Se instalează…" else "Descarcă și instalează modelul de imagini") }
                if (imageModelJob?.isActive == true) {
                    OutlinedButton(onClick = { imageModelJob?.cancel() }, modifier = Modifier.fillMaxWidth()) { Text("Oprește descărcarea") }
                }
                Text("Pachetul modelului nu este inclus în APK și se descarcă doar la apăsarea butonului.", style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Pachetul Wan 2.1 · Q4 calibrat", style = MaterialTheme.typography.titleMedium)
                Text("Aproximativ 4,725 GB în total. Folosim checkpoint-ul Q4 calibrat recomandat de proiectul modelului și cele două componente obligatorii. Descărcarea se face numai la cerere, una după alta.")
                Text(
                    "Licență: Apache 2.0. Fișierele nu sunt incluse în APK și nu se descarcă fără acțiunea ta.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text("Spațiu liber: ${formatBytes(WanModelInstaller.availableStorageBytes(context))}", style = MaterialTheme.typography.labelLarge)
                Button(
                    onClick = { startDownload() },
                    enabled = activeJob?.isActive != true && files.any { !it.installed },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (activeJob?.isActive == true) "Descărcare în curs…" else "Descarcă / reia pachetul complet")
                }
                OutlinedButton(
                    onClick = { refreshFiles(); pageMessage = "Lista fișierelor a fost actualizată." },
                    enabled = activeJob?.isActive != true && !diagnosticRunning,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Reîmprospătează starea") }
                OutlinedButton(
                    onClick = { runDiagnostic() },
                    enabled = activeJob?.isActive != true && !diagnosticRunning && verifyingFileId == null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (diagnosticRunning) "Se verifică…" else "Diagnostic modele și memorie") }
            }
        }

        activeFileId?.let { downloadingId ->
            val downloadingSpec = WanModelInstaller.catalog.firstOrNull { it.id == downloadingId }
            val downloadingState = uiStates[downloadingId] ?: ModelUiState("Se pregătește descărcarea…")
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text("DESCĂRCARE ÎN TIMP REAL", style = MaterialTheme.typography.labelLarge)
                    Text(downloadingSpec?.title ?: "Model AI", style = MaterialTheme.typography.titleSmall)
                    Text(downloadingState.status, style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(
                        progress = { downloadingState.progress },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "${(downloadingState.progress * 100).toInt()}% · ${formatBytes(downloadingState.downloadedBytes)} / ${formatBytes(downloadingState.totalBytes)}",
                            style = MaterialTheme.typography.labelMedium
                        )
                        if (downloadingState.speedBytesPerSecond > 0L) {
                            Text("${formatBytes(downloadingState.speedBytesPerSecond)}/s", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        diagnostic?.let { status ->
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Diagnostic dispozitiv", style = MaterialTheme.typography.titleMedium)
                    Text(status.summary, style = MaterialTheme.typography.bodySmall)
                    Text("RAM disponibil: ${status.availableRamMb} MB / ${status.totalRamMb} MB")
                    Text("Prag preliminar: ${status.memoryThresholdMb} MB · Low memory: ${if (status.lowMemory) "Da" else "Nu"}")
                    Text("Clasă memorie aplicație: ${status.appMemoryClassMb} MB")
                    Text("Heap maxim aplicație: ${status.appMaxHeapMb} MB")
                    Text("Heap nativ alocat / liber: ${status.nativeHeapAllocatedMb} / ${status.nativeHeapFreeMb} MB")
                    Text("RAM proces RSS / vârf: ${status.processRssMb?.let { "$it MB" } ?: "indisponibil"} / ${status.processPeakRssMb?.let { "$it MB" } ?: "indisponibil"}")
                    Text("Spațiu intern liber: ${status.storageAvailableMb} MB")
                    status.components.forEach { component ->
                        val state = when {
                            component.ambiguous -> "mai multe fișiere candidate"
                            component.present -> "prezent"
                            else -> "lipsește"
                        }
                        Text("${component.label}: $state", style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        "Acest diagnostic nu confirmă încărcarea Vulkan sau inferența. Nu autorizează pornirea generării.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }


        vulkanDiagnostic?.let { gpu ->
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Diagnostic GPU Vulkan", style = MaterialTheme.typography.titleMedium)
                    Text("Dispozitiv: ${gpu.deviceName}")
                    Text("Vulkan API: ${gpu.apiVersion}")
                    Text("Vulkan disponibil: ${if (gpu.available) "Da" else "Nu"} · coadă compute: ${if (gpu.computeQueue) "Da" else "Nu"}")
                    Text("Memorie GPU locală raportată: ${gpu.deviceLocalMemoryMb} MB")
                    Text("Limită storage buffer: ${gpu.maxStorageBufferMb} MB")
                    Text("Test coadă GPU: ${gpu.queueExecutionTest}")
                    Text("Test shader compute: ${gpu.computeShaderTest}")
                    Text(gpu.diagnostic, style = MaterialTheme.typography.bodySmall)
                    Text("Aceste teste nu încarcă modelele Wan și nu confirmă inferența AI.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(WanModelInstaller.catalog, key = { it.id }) { spec ->
                val fileState = files.firstOrNull { it.spec.id == spec.id }
                val state = uiStates[spec.id] ?: ModelUiState("Neverificat")
                ModelFileCard(
                    spec = spec,
                    fileState = fileState,
                    uiState = state,
                    busy = activeJob?.isActive == true || verifyingFileId != null,
                    active = activeFileId == spec.id,
                    onDownload = { startDownload(spec) },
                    onVerify = { verifyFile(spec) },
                    verifying = verifyingFileId == spec.id,
                    onDelete = { showDelete = spec }
                )
            }
        }

        Text(
            pageMessage,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (activeJob?.isActive == true) {
            OutlinedButton(
                onClick = { activeJob?.cancel(); activeJob = null },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Oprește descărcarea") }
        }
    }

    showDelete?.let { spec ->
        AlertDialog(
            onDismissRequest = { showDelete = null },
            title = { Text("Ștergi componenta?") },
            text = { Text("Se vor șterge fișierul instalat și orice descărcare parțială pentru ${spec.title}.") },
            confirmButton = {
                TextButton(onClick = {
                    WanModelInstaller.delete(context, spec)
                    uiStates = uiStates + (spec.id to ModelUiState("Șters"))
                    refreshFiles()
                    pageMessage = "${spec.title} a fost eliminat."
                    showDelete = null
                }) { Text("Șterge") }
            },
            dismissButton = {
                TextButton(onClick = { showDelete = null }) { Text("Anulează") }
            }
        )
    }
}

@Composable
private fun ModelFileCard(
    spec: WanModelFileSpec,
    fileState: WanModelFileState?,
    uiState: ModelUiState,
    busy: Boolean,
    active: Boolean,
    verifying: Boolean,
    onDownload: () -> Unit,
    onVerify: () -> Unit,
    onDelete: () -> Unit
) {
    val installed = fileState?.installed == true
    Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(spec.title, style = MaterialTheme.typography.titleMedium)
            Text(spec.role, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Dimensiune", style = MaterialTheme.typography.labelMedium)
                Text(formatBytes(spec.sizeBytes), style = MaterialTheme.typography.labelMedium)
            }
            Text(
                when {
                    installed -> "Prezent local · ${formatBytes(fileState?.installedBytes ?: 0L)}"
                    (fileState?.partialBytes ?: 0L) > 0L -> "Parțial · ${formatBytes(fileState?.partialBytes ?: 0L)} disponibili pentru reluare"
                    else -> "Nu este instalat"
                },
                style = MaterialTheme.typography.bodySmall
            )
            Text(uiState.status, style = MaterialTheme.typography.bodySmall)
            if (active || uiState.progress > 0f) {
                LinearProgressIndicator(
                    progress = { uiState.progress },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "${formatBytes(uiState.downloadedBytes)} / ${formatBytes(uiState.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Text("${(uiState.progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                }
                if (uiState.speedBytesPerSecond > 0L) {
                    Text("${formatBytes(uiState.speedBytesPerSecond)}/s", style = MaterialTheme.typography.labelSmall)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onDownload, enabled = !busy && !installed, modifier = Modifier.weight(1f)) {
                    Text(if ((fileState?.partialBytes ?: 0L) > 0L) "Reia" else "Descarcă")
                }
                OutlinedButton(onClick = onVerify, enabled = !busy && !verifying && installed, modifier = Modifier.weight(1f)) {
                    Text(if (verifying) "Verific…" else "Verifică")
                }
                OutlinedButton(onClick = onDelete, enabled = !busy && (installed || (fileState?.partialBytes ?: 0L) > 0L)) {
                    Text("Șterge")
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val gb = bytes / 1_000_000_000.0
    return if (gb >= 1.0) String.format(Locale.ROOT, "%.2f GB", gb)
    else String.format(Locale.ROOT, "%.0f MB", bytes / 1_000_000.0)
}
