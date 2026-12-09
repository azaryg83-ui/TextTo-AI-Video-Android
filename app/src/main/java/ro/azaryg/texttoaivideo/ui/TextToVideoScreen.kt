package ro.azaryg.texttoaivideo.ui

import android.content.Context
import android.content.Intent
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
import ro.azaryg.texttoaivideo.core.engine.ImageModelInstaller
import ro.azaryg.texttoaivideo.core.engine.LocalSceneImageGenerator
import ro.azaryg.texttoaivideo.core.engine.SceneImageProgress
import ro.azaryg.texttoaivideo.core.engine.WanEngineRunner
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

private enum class EditorTab { TEXT, SCENES, MEDIA, AI_VIDEO, MODELS }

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
    var deviceProfile by remember { mutableStateOf<VideoAiDeviceProfile?>(null) }
    var checkingDevice by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val segmenter = remember { SceneSegmenter() }

    LaunchedEffect(selectedTab) {
        if (selectedTab == EditorTab.AI_VIDEO && deviceProfile == null && !checkingDevice) {
            checkingDevice = true
            deviceProfile = runCatching { VideoAiDeviceProfile.inspect(context) }.getOrNull()
            checkingDevice = false
        }
    }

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
                )
                NavigationBarItem(
                    selected = selectedTab == EditorTab.MODELS,
                    onClick = { navigateToTab(EditorTab.MODELS) },
                    icon = { Text("↓", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("Modele") }
                )
            }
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
                onGenerateImages = {
                    if (!isGeneratingImages && scenes.isNotEmpty()) {
                        isGeneratingImages = true
                        imageGenerationStatus = "Se pregătește generatorul local…"
                        scope.launch {
                            try {
                                val generated = LocalSceneImageGenerator.generateAll(context, scenes.take(ImageSequenceExporter.MAX_IMAGES)) { progress ->
                                    withContext(Dispatchers.Main.immediate) {
                                        imageGenerationProgress = progress
                                        imageGenerationStatus = "Imagine ${progress.completed}/${progress.total}: ${progress.sceneText}"
                                    }
                                }
                                imageUris = generated
                                preferences.edit().putString(IMAGE_URIS_KEY, generated.joinToString("\\n")).apply()
                                imageGenerationStatus = "Au fost generate ${generated.size} imagini reprezentative. Videoclipul poate fi exportat."
                                exportStatus = "Imaginile au fost generate local pentru ${generated.size} scene."
                            } catch (error: Exception) {
                                imageGenerationStatus = error.message ?: "Generarea imaginilor a eșuat."
                            } finally {
                                isGeneratingImages = false
                            }
                        }
                    }
                },
                onOpenModels = { navigateToTab(EditorTab.MODELS) },
                onAddImages = { imagePicker.launch(arrayOf("image/*")) },
                onRemoveImage = { uri ->
                    imageUris = imageUris.filterNot { it == uri }
                    preferences.edit().putString(IMAGE_URIS_KEY, imageUris.joinToString("\n")).apply()
                    exportStatus = "Imagine eliminată din proiect."
                },
                onDurationChange = { secondsPerImage = it },
                onExport = {
                    if (!isExporting && imageUris.isNotEmpty()) {
                        isExporting = true
                        ImageSequenceExporter.export(
                            context = context,
                            imageUris = imageUris,
                            secondsPerImage = secondsPerImage,
                            onStatus = { exportStatus = it },
                            onSuccess = { _ ->
                                isExporting = false
                                exportStatus = "Videoclip salvat în Galerie → Movies/TextToAIVideo."
                                Toast.makeText(context, "Videoclip MP4 salvat în telefon.", Toast.LENGTH_LONG).show()
                            },
                            onError = { error ->
                                isExporting = false
                                exportStatus = error
                            }
                        )
                    }
                },
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            )
            EditorTab.AI_VIDEO -> AiVideoReadinessContent(
                scenes = scenes,
                profile = deviceProfile,
                isChecking = checkingDevice,
                onRefresh = {
                    scope.launch {
                        checkingDevice = true
                        deviceProfile = runCatching { VideoAiDeviceProfile.inspect(context) }.getOrNull()
                        checkingDevice = false
                    }
                },
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            )
            EditorTab.MODELS -> AiModelManagerScreen(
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
    onOpenModels: () -> Unit,
    onAddImages: () -> Unit,
    onRemoveImage: (Uri) -> Unit,
    onDurationChange: (Int) -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(16.dp),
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
                if (!ImageModelInstaller.isInstalled(LocalContext.current)) {
                    OutlinedButton(onClick = onOpenModels, enabled = !isGeneratingImages, modifier = Modifier.fillMaxWidth()) {
                        Text("Instalează modelul de imagini")
                    }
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
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                itemsIndexed(imageUris, key = { _, uri -> uri.toString() }) { index, uri ->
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
private fun AiVideoReadinessContent(
    scenes: List<Scene>,
    profile: VideoAiDeviceProfile?,
    isChecking: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var checkingWan by remember { mutableStateOf(false) }
    var wanResult by remember { mutableStateOf<String?>(null) }
    var wanPassed by remember { mutableStateOf(false) }
    var checkingModelPack by remember { mutableStateOf(false) }
    var modelPackStatus by remember { mutableStateOf<WanModelPackStatus?>(null) }
    var runningNativeProbe by remember { mutableStateOf(false) }
    var nativeProbeResult by remember { mutableStateOf<NativeMemoryProbeResult?>(null) }
    var generationPrompt by remember { mutableStateOf("") }
    var generatingVideo by remember { mutableStateOf(false) }
    var generationStatus by remember { mutableStateOf<String?>(null) }
    var generationLogs by remember { mutableStateOf<List<String>>(emptyList()) }
    val generationPreferences = remember {
        context.getSharedPreferences(WanGenerationService.PREFS_NAME, Context.MODE_PRIVATE)
    }

    LaunchedEffect(Unit) {
        generatingVideo = generationPreferences.getBoolean(WanGenerationService.KEY_ACTIVE, false)
        generationStatus = generationPreferences.getString(WanGenerationService.KEY_STATUS, null)
        generationLogs = generationPreferences.getString(WanGenerationService.KEY_LOGS, "")
            .orEmpty().lineSequence().filter { it.isNotBlank() }.toList()
    }

    LaunchedEffect(generatingVideo) {
        while (generatingVideo) {
            val active = generationPreferences.getBoolean(WanGenerationService.KEY_ACTIVE, false)
            generationStatus = generationPreferences.getString(WanGenerationService.KEY_STATUS, generationStatus)
            generationLogs = generationPreferences.getString(WanGenerationService.KEY_LOGS, "")
                .orEmpty().lineSequence().filter { it.isNotBlank() }.toList()
            if (!active) generatingVideo = false
            else delay(1000)
        }
    }

    LazyColumn(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Motor de generare video AI", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Motorul Wan este inclus în aplicație. Verificăm dacă Android îl poate porni pe telefon.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Generare video din scenele proiectului", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Trimite automat textele scenelor către Wan 2.1, pe rând. Motorul T2V creează câte un clip AVI pentru fiecare scenă; imaginile generate anterior nu sunt încă folosite ca imagini de intrare (modelul instalat este text-to-video).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text("Scene pregătite: ${scenes.size}", style = MaterialTheme.typography.labelLarge)
                    Button(
                        onClick = {
                            if (!generatingVideo && scenes.isNotEmpty()) {
                                generationLogs = emptyList()
                                generationStatus = "Se pornește producția pentru ${scenes.size} scene…"
                                generatingVideo = true
                                val serviceIntent = Intent(context, WanGenerationService::class.java).apply {
                                    action = WanGenerationService.ACTION_START
                                    putStringArrayListExtra(
                                        WanGenerationService.EXTRA_PROMPTS,
                                        ArrayList(scenes.map { it.sourceText.trim() }.filter { it.isNotBlank() })
                                    )
                                }
                                try {
                                    ContextCompat.startForegroundService(context, serviceIntent)
                                } catch (error: Exception) {
                                    generatingVideo = false
                                    generationStatus = "Serviciul nu a putut porni: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                                }
                            }
                        },
                        enabled = !generatingVideo && scenes.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (generatingVideo) "Se generează clipurile scenelor…" else "Generează clipuri pentru toate scenele")
                    }
                    if (scenes.isEmpty()) {
                        Text("Întoarce-te la Text, analizează scenariul și pregătește scenele înainte de generare.", style = MaterialTheme.typography.bodySmall)
                    }
                    androidx.compose.material3.HorizontalDivider()
                    Text("Test manual / diagnostic", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Introdu promptul. Generatorul folosește modelul Wan 2.1 T2V 1.3B instalat local și produce un fișier AVI. Nu descarcă modele automat.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = generationPrompt,
                        onValueChange = { generationPrompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Descrie videoclipul") },
                        placeholder = { Text("Ex.: Un lup aleargă printr-o pădure înzăpezită, cinematic…") },
                        minLines = 3,
                        maxLines = 5,
                        enabled = !generatingVideo
                    )
                    Button(
                        onClick = {
                            if (!generatingVideo && generationPrompt.isNotBlank()) {
                                generationLogs = emptyList()
                                generationStatus = "Se pornește serviciul de generare în fundal…"
                                generatingVideo = true
                                val serviceIntent = Intent(context, WanGenerationService::class.java).apply {
                                    action = WanGenerationService.ACTION_START
                                    putExtra(WanGenerationService.EXTRA_PROMPT, generationPrompt.trim())
                                }
                                try {
                                    ContextCompat.startForegroundService(context, serviceIntent)
                                } catch (error: Exception) {
                                    generatingVideo = false
                                    generationStatus = "Serviciul nu a putut porni: ${error.javaClass.simpleName}: ${error.message.orEmpty()}"
                                }
                            }
                        },
                        enabled = !generatingVideo && generationPrompt.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (generatingVideo) "Se generează în fundal…" else "Generează videoclip AI")
                    }
                    if (generatingVideo) {
                        OutlinedButton(
                            onClick = {
                                context.startService(
                                    Intent(context, WanGenerationService::class.java).setAction(WanGenerationService.ACTION_STOP)
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Oprește generarea") }
                    }
                    generationStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (generationLogs.isNotEmpty()) {
                        Text("Jurnalul generării", style = MaterialTheme.typography.labelLarge)
                        Text(
                            generationLogs.takeLast(8).joinToString("\\n"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Diagnostic hardware", style = MaterialTheme.typography.titleMedium)
                    if (profile == null) {
                        Text(
                            if (isChecking) "Se verifică procesorul grafic, Vulkan și memoria…" else "Diagnosticul nu este disponibil. Reîncearcă.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        ProfileLine("Telefon", "${profile.manufacturer} ${profile.model}")
                        ProfileLine("Android", profile.androidVersion)
                        ProfileLine("GPU", profile.glRenderer)
                        ProfileLine("OpenGL ES", profile.glVersion)
                        ProfileLine("Vulkan", profile.vulkanVersion)
                        ProfileLine("Nivel Vulkan", profile.vulkanLevel)
                        ProfileLine("Dispozitiv Vulkan detectat", profile.nativeVulkan.deviceName)
                        ProfileLine("Vulkan nativ", if (profile.nativeVulkan.available) "Disponibil" else "Indisponibil")
                        ProfileLine("Vulkan Compute", if (profile.nativeVulkan.computeQueue) "Suportat" else "Nedetectat")
                        ProfileLine("Memorie GPU locală", "${profile.nativeVulkan.deviceLocalMemoryMb} MB")
                        ProfileLine("Buffer GPU maxim", "${profile.nativeVulkan.maxStorageBufferMb} MB")
                        ProfileLine("Test Vulkan", profile.nativeVulkan.diagnostic)
                        ProfileLine("Test execuție GPU", profile.nativeVulkan.queueExecutionTest)
                        ProfileLine("Test shader compute", profile.nativeVulkan.computeShaderTest)
                        ProfileLine("RAM totală", "${String.format("%.1f", profile.totalRamMb / 1024.0)} GB")
                        ProfileLine("RAM disponibilă acum", "${profile.availableRamMb} MB")
                        ProfileLine("Clasa memorie aplicație", "${profile.appMemoryClassMb} MB")
                        ProfileLine("Heap maxim JVM", "${profile.appMaxHeapMb} MB")
                        ProfileLine("Stocare internă liberă", "${profile.internalStorageAvailableMb} MB")
                        ProfileLine("Procesoare logice", profile.cpuCores.toString())
                        ProfileLine("Arhitectură", profile.abi)
                    }
                    OutlinedButton(onClick = onRefresh, enabled = !isChecking, modifier = Modifier.fillMaxWidth()) {
                        Text(if (isChecking) "Se verifică…" else "Verifică din nou")
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Motor Wan 2.1 / Vulkan", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Executabil ARM64 inclus în APK. Testul pornește motorul cu parametrul --help; nu încarcă modelul și nu consumă memoria necesară generării."
                    )
                    Button(
                        onClick = {
                            if (!checkingWan) {
                                checkingWan = true
                                wanResult = null
                                scope.launch {
                                    val result = WanEngineRunner.check(context)
                                    wanPassed = result.available
                                    wanResult = result.details
                                    checkingWan = false
                                }
                            }
                        },
                        enabled = !checkingWan,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (checkingWan) "Se pornește motorul…" else "Testează motorul Wan")
                    }
                    wanResult?.let { result ->
                        Text(
                            if (wanPassed) "Motorul a pornit cu succes." else "Pornirea motorului nu a fost confirmată.",
                            color = if (wanPassed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(result, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(
                        onClick = {
                            if (!checkingModelPack) {
                                checkingModelPack = true
                                scope.launch {
                                    modelPackStatus = WanModelPackPreflight.inspect(context)
                                    checkingModelPack = false
                                }
                            }
                        },
                        enabled = !checkingModelPack,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (checkingModelPack) "Se verifică fișierele…" else "Verifică pachetul modelului")
                    }
                    modelPackStatus?.let { status ->
                        Text(status.summary, style = MaterialTheme.typography.bodySmall)
                        status.components.forEach { component ->
                            val state = when {
                                component.ambiguous -> "Ambiguu – mai multe fișiere"
                                component.present -> "Găsit · " + component.sizeMb + " MB"
                                else -> "Lipsește"
                            }
                            ProfileLine(component.label, component.fileName?.let { it + " · " + state } ?: state)
                        }
                        ProfileLine("RAM disponibilă acum", status.availableRamMb.toString() + " MB")
                        ProfileLine("RAM totală", status.totalRamMb.toString() + " MB")
                        ProfileLine("Prag RAM preliminar", status.memoryThresholdMb.toString() + " MB")
                        ProfileLine("Sistem în stare low-memory", if (status.lowMemory) "Da" else "Nu")
                        ProfileLine("Heap maxim JVM", status.appMaxHeapMb.toString() + " MB")
                        ProfileLine("Heap nativ alocat", status.nativeHeapAllocatedMb.toString() + " MB")
                        ProfileLine("Heap nativ liber", status.nativeHeapFreeMb.toString() + " MB")
                        ProfileLine("Memorie proces RSS", status.processRssMb?.let { "$it MB" } ?: "Indisponibil")
                        ProfileLine("Vârf memorie proces", status.processPeakRssMb?.let { "$it MB" } ?: "Indisponibil")
                        ProfileLine("Stocare liberă", status.storageAvailableMb.toString() + " MB")
                        Text(
                            "Director verificat: " + status.modelDirectory,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Verificarea nu descarcă și nu încarcă modelul. Inferența rămâne blocată până la validarea memoriei native.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Test controlat de memorie nativă", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Alocă temporar maximum 16 MB în blocuri de 4 MB, atinge paginile și păstrează o rezervă de cel puțin 1,5 GB RAM. Nu încarcă modelul și nu alocă memorie Vulkan."
                    )
                    Button(
                        onClick = {
                            if (!runningNativeProbe) {
                                runningNativeProbe = true
                                nativeProbeResult = null
                                scope.launch {
                                    nativeProbeResult = NativeMemoryProbe.run(context)
                                    runningNativeProbe = false
                                }
                            }
                        },
                        enabled = !runningNativeProbe,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (runningNativeProbe) "Se testează memoria…" else "Testează memoria nativă")
                    }
                    nativeProbeResult?.let { result ->
                        Text(
                            if (result.passed) "Alocarea nativă controlată a reușit." else "Testul nu a trecut complet.",
                            color = if (result.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelLarge
                        )
                        ProfileLine("Alocat temporar", "${result.allocatedMb} MB")
                        ProfileLine("RAM disponibilă la început", "${result.baselineAvailableMb} MB")
                        ProfileLine("Cel mai mic nivel RAM observat", "${result.lowestAvailableMb} MB")
                        ProfileLine("RSS înainte / după", "${result.rssBeforeMb?.toString() ?: "—"} / ${result.rssAfterMb?.toString() ?: "—"} MB")
                        ProfileLine("Heap nativ înainte / după", "${result.nativeHeapBeforeMb} / ${result.nativeHeapAfterMb} MB")
                        Text(result.message, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Rezultatul validează doar alocări RAM native/directe limitate. Nu dovedește că Vulkan sau Wan pot încărca modelul.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Model candidat: Wan 2.1 T2V 1.3B", style = MaterialTheme.typography.titleMedium)
                    Text("Pachet candidat: aproximativ 4,73 GB. Modelul nu este inclus în APK și nu se descarcă automat.")
                    if (profile != null) {
                        Text(
                            "Profilul telefonului: heap JVM ${profile.appMaxHeapMb} MB; RAM disponibilă la ultima verificare ${profile.availableRamMb} MB. Generarea folosește offload CPU, încărcare pe straturi și memory mapping pentru a reduce presiunea pe GPU/RAM. Reușita inferenței trebuie confirmată prin primul videoclip real.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        "Pachetul de modele se descarcă separat din fila Modele. După instalare, butonul Generează videoclip AI pornește testul real. Rezultatul curent al motorului este AVI; compatibilitatea și consumul de memorie se confirmă pe telefon.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        item {
            Text(
                "Testul --help confirmă doar pornirea executabilului. Nu este încă un test de generare video AI.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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
