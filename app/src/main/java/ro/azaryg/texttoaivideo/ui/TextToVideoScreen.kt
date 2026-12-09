package ro.azaryg.texttoaivideo.ui

import android.content.Context
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import ro.azaryg.texttoaivideo.core.device.VideoAiDeviceProfile
import ro.azaryg.texttoaivideo.core.engine.ProjectProcessingService
import ro.azaryg.texttoaivideo.core.engine.ImageModelInstaller
import ro.azaryg.texttoaivideo.core.engine.LocalSceneImageGenerator
import ro.azaryg.texttoaivideo.core.engine.SceneImageProgress
import ro.azaryg.texttoaivideo.core.engine.WanEngineRunner
import ro.azaryg.texttoaivideo.core.engine.WanModelInstaller
import ro.azaryg.texttoaivideo.core.engine.WanModelPackPreflight
import ro.azaryg.texttoaivideo.core.engine.NativeMemoryProbe
import ro.azaryg.texttoaivideo.core.engine.NativeMemoryProbeResult
import ro.azaryg.texttoaivideo.core.engine.WanModelPackStatus
import ro.azaryg.texttoaivideo.core.engine.WanGenerationService
import ro.azaryg.texttoaivideo.core.render.ImageSequenceExporter
import ro.azaryg.texttoaivideo.core.scene.Scene
import ro.azaryg.texttoaivideo.core.scene.SceneSegmenter

private const val PREFS_NAME = "text_to_video_draft"
private const val DRAFT_KEY = "source_text"
private const val IMAGE_URIS_KEY = "image_uris"

private enum class EditorTab { TEXT, SCENES, MEDIA, AI_VIDEO }

@OptIn(UnstableApi::class)
@Composable
fun TextToVideoScreen(onExitEditor: () -> Unit = {}) {
    val context = LocalContext.current
    val preferences = remember {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    var sourceText by remember { mutableStateOf(preferences.getString(DRAFT_KEY, "") ?: "") }
    var scenes by remember { mutableStateOf<List<Scene>>(emptyList()) }
    var selectedTab by remember { mutableStateOf(EditorTab.TEXT) }
    val tabHistory = remember { mutableStateListOf(EditorTab.TEXT) }
    fun navigateToTab(tab: EditorTab) {
        if (tabHistory.lastOrNull() != tab) {
            tabHistory.add(tab)
            selectedTab = tab
        }
    }
    fun goBackTab() {
        if (tabHistory.size > 1) {
            tabHistory.removeAt(tabHistory.lastIndex)
            selectedTab = tabHistory.last()
        } else {
            onExitEditor()
        }
    }
    var advancedEditing by remember { mutableStateOf(false) }
    var showClearConfirmation by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Introdu textul pentru a pregăti scenele.") }
    var imageUris by remember {
        mutableStateOf(
            preferences.getString(IMAGE_URIS_KEY, "")
                .orEmpty()
                .split("\n")
                .filter { it.isNotBlank() }
                .map(Uri::parse)
        )
    }
    var secondsPerImage by remember { mutableIntStateOf(5) }
    var exportStatus by remember { mutableStateOf("Adaugă imagini sau generează automat imagini din scene pentru a crea videoclipul MP4.") }
    var isGeneratingImages by remember { mutableStateOf(false) }
    var imageGenerationStatus by remember { mutableStateOf("Imaginile scenelor pot fi generate automat cu modelul local.") }
    var imageGenerationProgress by remember { mutableStateOf<SceneImageProgress?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var lastProcessingOutput by remember { mutableStateOf("") }
    val segmenter = remember { SceneSegmenter() }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { selected ->
        if (selected.isNotEmpty()) {
            val remaining = ImageSequenceExporter.MAX_IMAGES - imageUris.size
            val accepted = selected.distinct().filterNot { it in imageUris }.take(remaining.coerceAtLeast(0))
            accepted.forEach { uri ->
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: SecurityException) {
                    // The picker may return a temporary grant; the current session can still use it.
                }
            }
            imageUris = imageUris + accepted
            preferences.edit().putString(IMAGE_URIS_KEY, imageUris.joinToString("\n")).apply()
            exportStatus = when {
                accepted.isEmpty() -> "Nu au fost adăugate imagini noi. Limita este ${ImageSequenceExporter.MAX_IMAGES}."
                else -> "Biblioteca proiectului conține ${imageUris.size} imagini."
            }
        }
    }

    BackHandler {
        goBackTab()
        message = "Ai revenit la pagina anterioară."
    }

    DisposableEffect(context) {
        val processingReceiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ProjectProcessingService.ACTION_STATE) return
                val active = intent.getBooleanExtra(ProjectProcessingService.KEY_ACTIVE, false)
                val status = intent.getStringExtra(ProjectProcessingService.KEY_STATUS).orEmpty()
                val type = intent.getStringExtra(ProjectProcessingService.KEY_TYPE).orEmpty()
                val output = intent.getStringExtra(ProjectProcessingService.KEY_OUTPUT).orEmpty()
                isGeneratingImages = active && type == "images"
                isExporting = active && type == "export"
                if (type == "images" && status.isNotBlank()) imageGenerationStatus = status
                if (type == "export" && status.isNotBlank()) exportStatus = status
                if (type == "images" && output.isNotBlank() && output != lastProcessingOutput) {
                    val generated = output.lineSequence().filter { it.isNotBlank() }.map(Uri::parse).toList()
                    if (generated.isNotEmpty()) {
                        imageUris = generated
                        preferences.edit().putString(IMAGE_URIS_KEY, generated.joinToString("\\n")).apply()
                        lastProcessingOutput = output
                        imageGenerationStatus = "Au fost generate ${generated.size} imagini reprezentative."
                        exportStatus = "Imaginile au fost generate local pentru ${generated.size} scene."
                    }
                }
            }
        }
        ContextCompat.registerReceiver(context, processingReceiver, IntentFilter(ProjectProcessingService.ACTION_STATE), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(processingReceiver) } }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val state = context.getSharedPreferences(ProjectProcessingService.PREFS_NAME, Context.MODE_PRIVATE or Context.MODE_MULTI_PROCESS)
            val active = state.getBoolean(ProjectProcessingService.KEY_ACTIVE, false)
            val status = state.getString(ProjectProcessingService.KEY_STATUS, "").orEmpty()
            val type = state.getString(ProjectProcessingService.KEY_TYPE, "").orEmpty()
            val progress = state.getFloat(ProjectProcessingService.KEY_PROGRESS, 0f)
            val output = state.getString(ProjectProcessingService.KEY_OUTPUT, "").orEmpty()
            val updatedAt = state.getLong(ProjectProcessingService.KEY_UPDATED, 0L)
            val imageTaskStale = active && type == "images" && updatedAt > 0L &&
                System.currentTimeMillis() - updatedAt > 12L * 60L * 1000L
            if (imageTaskStale) {
                val diagnostic = "Generarea imaginilor nu a mai raportat progres de 12 minute. Motorul MediaPipe poate fi blocat; serviciul izolat va fi repornit."
                state.edit()
                    .putBoolean(ProjectProcessingService.KEY_ACTIVE, false)
                    .putString(ProjectProcessingService.KEY_STATUS, diagnostic)
                    .putLong(ProjectProcessingService.KEY_UPDATED, System.currentTimeMillis())
                    .apply()
                isGeneratingImages = false
                imageGenerationStatus = diagnostic
            } else {
                isGeneratingImages = active && type == "images"
            }
            isExporting = active && type == "export"
            if (type == "images" && output.isNotBlank() && output != lastProcessingOutput) {
                val generated = output.lineSequence().filter { it.isNotBlank() }.map(Uri::parse).toList()
                if (generated.isNotEmpty()) {
                    imageUris = generated
                    preferences.edit().putString(IMAGE_URIS_KEY, generated.joinToString("\n")).apply()
                    lastProcessingOutput = output
                    imageGenerationStatus = "Au fost generate " + generated.size + " imagini reprezentative."
                    exportStatus = "Imaginile au fost generate local pentru " + generated.size + " scene."
                }
            }
            if (type == "images") {
                imageGenerationStatus = status
                imageGenerationProgress = if (active) SceneImageProgress(
                    (progress * scenes.size).toInt().coerceIn(0, scenes.size),
                    scenes.size.coerceAtLeast(1),
                    status.take(90)
                ) else imageGenerationProgress
            }
            if (type == "export" && status.isNotBlank()) exportStatus = status
            delay(900)
        }
    }

    Scaffold(
        topBar = {
            Surface(tonalElevation = 2.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.TextButton(onClick = {
                            goBackTab()
                            message = "Ai revenit la pagina anterioară."
                        }) { Text("‹ Înapoi", maxLines = 1, softWrap = false) }
                        Column(
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("Text to AI Video", style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false)
                            Text(
                                if (advancedEditing) "Editare avansată" else "Flux automat",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        if (!advancedEditing && (selectedTab == EditorTab.SCENES || selectedTab == EditorTab.MEDIA)) {
                            androidx.compose.material3.TextButton(onClick = {
                                when (selectedTab) {
                                    EditorTab.SCENES -> navigateToTab(EditorTab.MEDIA)
                                    EditorTab.MEDIA -> navigateToTab(EditorTab.AI_VIDEO)
                                    else -> Unit
                                }
                            }) { Text("Continuă ›", maxLines = 1, softWrap = false) }
                        } else { Spacer(Modifier.width(8.dp)) }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (advancedEditing) {
                            OutlinedButton(
                                onClick = { advancedEditing = false },
                                modifier = Modifier.weight(1f)
                            ) { Text("Flux automat", maxLines = 1) }
                            Button(
                                onClick = { advancedEditing = true },
                                modifier = Modifier.weight(1f)
                            ) { Text("Editare avansată", maxLines = 1) }
                        } else {
                            Button(
                                onClick = { advancedEditing = false },
                                modifier = Modifier.weight(1f)
                            ) { Text("Flux automat", maxLines = 1) }
                            OutlinedButton(
                                onClick = { advancedEditing = true },
                                modifier = Modifier.weight(1f)
                            ) { Text("Editare avansată", maxLines = 1) }
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (advancedEditing) NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == EditorTab.TEXT,
                    onClick = { navigateToTab(EditorTab.TEXT) },
                    icon = { Text("T", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("Text") }
                )
                NavigationBarItem(
                    selected = selectedTab == EditorTab.SCENES,
                    onClick = { if (scenes.isNotEmpty()) navigateToTab(EditorTab.SCENES) },
                    enabled = scenes.isNotEmpty(),
                    icon = { Text("S", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("Scene") }
                )
                NavigationBarItem(
                    selected = selectedTab == EditorTab.MEDIA,
                    onClick = { navigateToTab(EditorTab.MEDIA) },
                    icon = { Text("M", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("Media") }
                )
                NavigationBarItem(
                    selected = selectedTab == EditorTab.AI_VIDEO,
                    onClick = { navigateToTab(EditorTab.AI_VIDEO) },
                    icon = { Text("AI", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("AI Video") }
                )            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            EditorTab.TEXT -> EditorContent(
                sourceText = sourceText,
                onTextChange = { sourceText = it },
                message = message,
                onAnalyze = {
                    scenes = segmenter.segment(sourceText)
                    if (scenes.isNotEmpty()) navigateToTab(EditorTab.SCENES)
                    message = if (scenes.isEmpty()) {
                        "Adaugă text înainte de analiză."
                    } else {
                        "Au fost pregătite ${scenes.size} scene. Textul original a fost păstrat."
                    }
                },
                onSave = {
                    preferences.edit().putString(DRAFT_KEY, sourceText).apply()
                    Toast.makeText(context, "Text salvat pe telefon.", Toast.LENGTH_SHORT).show()
                    message = "Text salvat pe telefon."
                },
                onClear = { showClearConfirmation = true },
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            )
            EditorTab.SCENES -> ScenesContent(
                scenes = scenes,
                onContinue = {
                    navigateToTab(EditorTab.MEDIA)
                    message = "Scenele sunt pregătite. Următorul pas este pregătirea imaginilor."
                },
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            )
            EditorTab.MEDIA -> MediaContent(
                imageUris = imageUris,
                scenes = scenes,
                secondsPerImage = secondsPerImage,
                exportStatus = exportStatus,
                isExporting = isExporting,
                isGeneratingImages = isGeneratingImages,
                imageGenerationStatus = imageGenerationStatus,
                imageGenerationProgress = imageGenerationProgress,
                onStopImageGeneration = {
                    runCatching {
                        context.startService(Intent(context, ProjectProcessingService::class.java).setAction(ProjectProcessingService.ACTION_STOP))
                    }.onFailure { imageGenerationStatus = "Nu s-a putut opri motorul: ${it.message.orEmpty()}" }
                },
                onGenerateImages = {
                    if (!isGeneratingImages && scenes.isNotEmpty()) {
                        val selectedScenes = scenes.take(ImageSequenceExporter.MAX_IMAGES)
                        val intent = Intent(context, ProjectProcessingService::class.java).apply {
                            action = ProjectProcessingService.ACTION_GENERATE_IMAGES
                            putStringArrayListExtra(ProjectProcessingService.EXTRA_SCENE_TEXTS, ArrayList(selectedScenes.map { it.sourceText }))
                            putIntegerArrayListExtra(ProjectProcessingService.EXTRA_SCENE_INDEXES, ArrayList(selectedScenes.map { it.index }))
                        }
                        runCatching { ContextCompat.startForegroundService(context, intent) }
                            .onSuccess {
                                isGeneratingImages = true
                                imageGenerationStatus = "Generarea imaginilor continuă în serviciul Android, inclusiv în fundal."
                            }
                            .onFailure { imageGenerationStatus = "Nu s-a putut porni generarea în fundal: " + it.message.orEmpty() }
                    }
                },
                onAddImages = { imagePicker.launch(arrayOf("image/*")) },
                onRemoveImage = { uri ->
                    imageUris = imageUris.filterNot { it == uri }
                    preferences.edit().putString(IMAGE_URIS_KEY, imageUris.joinToString("\n")).apply()
                    exportStatus = "Imagine eliminată din proiect."
                },
                onDurationChange = { secondsPerImage = it },
                onExport = {
                    if (!isExporting && imageUris.isNotEmpty()) {
                        val intent = Intent(context, ProjectProcessingService::class.java).apply {
                            action = ProjectProcessingService.ACTION_EXPORT_MP4
                            putStringArrayListExtra(ProjectProcessingService.EXTRA_IMAGE_URIS, ArrayList(imageUris.map { it.toString() }))
                            putExtra(ProjectProcessingService.EXTRA_SECONDS_PER_IMAGE, secondsPerImage)
                        }
                        runCatching { ContextCompat.startForegroundService(context, intent) }
                            .onSuccess {
                                isExporting = true
                                exportStatus = "Exportul MP4 continuă în fundal."
                            }
                            .onFailure { exportStatus = "Nu s-a putut porni exportul în fundal: " + it.message.orEmpty() }
                    }
                },
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            )
            EditorTab.AI_VIDEO -> AiVideoGenerationContent(
                scenes = scenes,
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            )
        }
    }

    if (showClearConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearConfirmation = false },
            title = { Text("Ștergi textul?") },
            text = { Text("Textul și scenele pregătite vor fi șterse. Imaginile proiectului rămân păstrate.") },
            confirmButton = {
                TextButton(onClick = {
                    sourceText = ""
                    scenes = emptyList()
                    selectedTab = EditorTab.TEXT
                    tabHistory.clear()
                    tabHistory.add(EditorTab.TEXT)
                    preferences.edit().remove(DRAFT_KEY).apply()
                    message = "Textul a fost șters."
                    showClearConfirmation = false
                }) { Text("Șterge") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmation = false }) { Text("Anulează") }
            }
        )
    }
}

@Composable
private fun EditorContent(
    sourceText: String,
    onTextChange: (String) -> Unit,
    message: String,
    onAnalyze: () -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Creează un videoclip", style = MaterialTheme.typography.titleLarge)
            Text(
                "Adaugă scenariul sau textul documentarului.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        OutlinedTextField(
            value = sourceText,
            onValueChange = onTextChange,
            modifier = Modifier.fillMaxWidth().weight(1f),
            label = { Text("Textul videoclipului") },
            placeholder = { Text("Lipește aici textul poveștii sau documentarului…") },
            minLines = 5,
            maxLines = 12
        )

        Button(
            onClick = onAnalyze,
            enabled = sourceText.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Analizează și împarte în scene")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onSave,
                enabled = sourceText.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text("Salvează") }

            OutlinedButton(
                onClick = onClear,
                enabled = sourceText.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) { Text("Șterge textul") }
        }

        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ScenesContent(
    scenes: List<Scene>,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Scene pregătite", style = MaterialTheme.typography.titleLarge)
                Text(
                    "${scenes.size} scene identificate",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(onClick = onContinue) { Text("Continuă ›") }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(scenes, key = { _, scene -> scene.index }) { _, scene ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors()
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text(
                            "SCENA ${scene.index}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(scene.sourceText.trim(), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Caractere ${scene.startOffset}–${scene.endOffsetExclusive}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaContent(
    imageUris: List<Uri>,
    scenes: List<Scene>,
    secondsPerImage: Int,
    exportStatus: String,
    isExporting: Boolean,
    isGeneratingImages: Boolean,
    imageGenerationStatus: String,
    imageGenerationProgress: SceneImageProgress?,
    onGenerateImages: () -> Unit,
    onStopImageGeneration: () -> Unit,
    onAddImages: () -> Unit,
    onRemoveImage: (Uri) -> Unit,
    onDurationChange: (Int) -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Montaj și export MP4", style = MaterialTheme.typography.titleLarge)
            Text(
                "Adaugă imagini și construiește un videoclip pe telefon.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("Generare automată din scene", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (scenes.isEmpty()) "Întoarce-te la Text și analizează scenariul pentru a pregăti scenele."
                    else "Generează automat câte o imagine AI pentru fiecare scenă, direct pe telefon.",
                    style = MaterialTheme.typography.bodySmall
                )
                if (scenes.size > ImageSequenceExporter.MAX_IMAGES) {
                    Text("Limita actuală este de ${ImageSequenceExporter.MAX_IMAGES} imagini; vor fi procesate primele ${ImageSequenceExporter.MAX_IMAGES} scene.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = onGenerateImages,
                    enabled = scenes.isNotEmpty() && !isGeneratingImages && !isExporting,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (isGeneratingImages) "Se generează imagini…" else "Generează imagini AI din scene") }
                val imageEngineLooksBusy = imageGenerationStatus.contains("MediaPipe", ignoreCase = true) ||
                    imageGenerationStatus.contains("Generez imaginile", ignoreCase = true) ||
                    imageGenerationStatus.contains("inițial", ignoreCase = true)
                if (isGeneratingImages || imageEngineLooksBusy) {
                    OutlinedButton(onClick = onStopImageGeneration, modifier = Modifier.fillMaxWidth()) {
                        Text("Oprește generarea imaginilor")
                    }
                }
                if (!ImageModelInstaller.isInstalled(LocalContext.current)) {
                    Text("Modelele AI se gestionează din Setări → Modele AI.", style = MaterialTheme.typography.bodySmall)
                }
                if (isGeneratingImages && imageGenerationProgress != null) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { imageGenerationProgress.completed.toFloat() / imageGenerationProgress.total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(imageGenerationStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(onClick = onAddImages, enabled = !isExporting, modifier = Modifier.weight(1f)) {
                Text("＋ Adaugă imagini")
            }
            Text(
                "${imageUris.size}/${ImageSequenceExporter.MAX_IMAGES}",
                style = MaterialTheme.typography.labelLarge
            )
        }

        if (imageUris.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Biblioteca proiectului este goală", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Selectează imagini din telefon. Le vom uni într-un singur fișier MP4.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                imageUris.forEachIndexed { index, uri ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "${index + 1}.",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                getDisplayName(LocalContext.current, uri),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            TextButton(onClick = { onRemoveImage(uri) }, enabled = !isExporting) {
                                Text("Elimină")
                            }
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Durata fiecărei imagini: $secondsPerImage secunde", style = MaterialTheme.typography.labelLarge)
            Slider(
                value = secondsPerImage.toFloat(),
                onValueChange = { onDurationChange(it.toInt().coerceIn(2, 15)) },
                valueRange = 2f..15f,
                steps = 12,
                enabled = !isExporting
            )
            Text(
                "Durată estimată: ${imageUris.size * secondsPerImage} secunde",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Button(
            onClick = onExport,
            enabled = imageUris.isNotEmpty() && !isExporting,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isExporting) "Se exportă…" else "Generează videoclip MP4")
        }

        Text(
            exportStatus,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
    }
}


@Composable
private fun AiVideoGenerationContent(
    scenes: List<Scene>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var generatingVideo by remember { mutableStateOf(false) }
    var checkingModels by remember { mutableStateOf(false) }
    var generationStatus by remember { mutableStateOf<String?>(null) }
    var generationLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    var missingModelNames by remember { mutableStateOf<List<String>>(emptyList()) }
    val generationPreferences = remember {
        context.getSharedPreferences(WanGenerationService.PREFS_NAME, Context.MODE_PRIVATE)
    }

    LaunchedEffect(Unit) {
        while (true) {
            val active = generationPreferences.getBoolean(WanGenerationService.KEY_ACTIVE, false)
            val updatedAt = generationPreferences.getLong(WanGenerationService.KEY_UPDATED_AT, 0L)
            val stale = active && updatedAt > 0L && System.currentTimeMillis() - updatedAt > 120_000L
            if (stale) {
                val diagnostic = "Serviciul Wan nu a mai raportat progres de peste 2 minute. Procesul poate să se fi oprit neașteptat; verifică jurnalul de diagnostic."
                generationPreferences.edit()
                    .putBoolean(WanGenerationService.KEY_ACTIVE, false)
                    .putString(WanGenerationService.KEY_STATUS, diagnostic)
                    .putString(WanGenerationService.KEY_LOGS, (generationPreferences.getString(WanGenerationService.KEY_LOGS, "").orEmpty() + "\\n" + diagnostic).takeLast(6000))
                    .putLong(WanGenerationService.KEY_UPDATED_AT, System.currentTimeMillis())
                    .apply()
                generatingVideo = false
                generationStatus = diagnostic
            } else {
                generatingVideo = active
                generationStatus = generationPreferences.getString(WanGenerationService.KEY_STATUS, null)
            }
            generationLogs = generationPreferences.getString(WanGenerationService.KEY_LOGS, "")
                .orEmpty().lineSequence().filter { it.isNotBlank() }.toList()
            delay(5_000)
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != WanGenerationService.ACTION_STATE_UPDATE) return
                generatingVideo = intent.getBooleanExtra(WanGenerationService.EXTRA_STATE_ACTIVE, false)
                generationStatus = intent.getStringExtra(WanGenerationService.EXTRA_STATE_STATUS)
                generationLogs = intent.getStringArrayListExtra(WanGenerationService.EXTRA_STATE_LOGS).orEmpty()
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(WanGenerationService.ACTION_STATE_UPDATE), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    LazyColumn(modifier = modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Generare video AI", style = MaterialTheme.typography.titleLarge)
                Text("Etapa următoare: transformă scenele proiectului în clipuri video.", style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Scenele proiectului", style = MaterialTheme.typography.titleMedium)
                    Text("Scene pregătite: ${scenes.size}", style = MaterialTheme.typography.labelLarge)
                    Text("Înainte de generare, aplicația verifică toate cele trei fișiere Wan instalate local.", style = MaterialTheme.typography.bodySmall)
                    Button(
                        onClick = {
                            if (!generatingVideo && !checkingModels && scenes.isNotEmpty()) {
                                checkingModels = true
                                generationStatus = "Se verifică modelele Wan instalate…"
                                missingModelNames = emptyList()
                                scope.launch {
                                    try {
                                        val states = withContext(Dispatchers.IO) {
                                            WanModelInstaller.inspect(context.applicationContext)
                                        }
                                        val missing = states.filterNot { it.installed }
                                        missingModelNames = missing.map { it.spec.title }
                                        if (missing.isNotEmpty()) {
                                            generationStatus = "Generarea nu a pornit. Lipsesc ${missing.size} componente Wan. Deschide Managerul modelelor AI din Setări și instalează-le."
                                        } else {
                                            generationLogs = emptyList()
                                            generationStatus = "Toate cele trei fișiere Wan sunt prezente. Se pornește serviciul…"
                                            val serviceIntent = Intent(context, WanGenerationService::class.java).apply {
                                                action = WanGenerationService.ACTION_START
                                                putStringArrayListExtra(
                                                    WanGenerationService.EXTRA_PROMPTS,
                                                    ArrayList(scenes.map { it.sourceText.trim() }.filter { it.isNotBlank() })
                                                )
                                            }
                                            ContextCompat.startForegroundService(context, serviceIntent)
                                            generatingVideo = true
                                        }
                                    } catch (error: Exception) {
                                        generatingVideo = false
                                        generationStatus = "Verificarea modelelor a eșuat: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                                    } finally {
                                        checkingModels = false
                                    }
                                }
                            }
                        },
                        enabled = !generatingVideo && !checkingModels && scenes.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            when {
                                checkingModels -> "Se verifică modelele…"
                                generatingVideo -> "Se generează clipurile…"
                                else -> "Verifică modelele și generează"
                            }
                        )
                    }
                    if (scenes.isEmpty()) Text("Nu există scene. Revino la scenariu și pregătește scenele înainte de generare.")
                    if (missingModelNames.isNotEmpty()) {
                        Text("Componente care lipsesc:", style = MaterialTheme.typography.labelLarge)
                        missingModelNames.forEach { name ->
                            Text("• $name", style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Generarea este blocată până când instalarea este completă.", style = MaterialTheme.typography.bodySmall)
                    }
                    if (generatingVideo) {
                        OutlinedButton(onClick = {
                            context.startService(Intent(context, WanGenerationService::class.java).setAction(WanGenerationService.ACTION_STOP))
                        }, modifier = Modifier.fillMaxWidth()) { Text("Oprește generarea") }
                    }
                    generationStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (generationLogs.isNotEmpty()) {
                        Text("Progresul generării", style = MaterialTheme.typography.labelLarge)
                        Text(generationLogs.takeLast(8).joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End
        )
    }
}

private fun getDisplayName(context: Context, uri: Uri): String {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            } else null
        } ?: uri.lastPathSegment ?: "Imagine"
    } catch (_: Exception) {
        uri.lastPathSegment ?: "Imagine"
    }
}
