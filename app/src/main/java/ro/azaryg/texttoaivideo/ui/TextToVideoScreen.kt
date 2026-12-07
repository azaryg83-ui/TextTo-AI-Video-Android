package ro.azaryg.texttoaivideo.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ro.azaryg.texttoaivideo.core.scene.Scene
import ro.azaryg.texttoaivideo.core.scene.SceneSegmenter

private const val PREFS_NAME = "text_to_video_draft"
private const val DRAFT_KEY = "source_text"

private enum class EditorTab { TEXT, SCENES }

@Composable
fun TextToVideoScreen() {
    val context = LocalContext.current
    val preferences = remember {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    var sourceText by remember { mutableStateOf(preferences.getString(DRAFT_KEY, "") ?: "") }
    var scenes by remember { mutableStateOf<List<Scene>>(emptyList()) }
    var selectedTab by remember { mutableStateOf(EditorTab.TEXT) }
    var showClearConfirmation by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Introdu textul pentru a pregăti scenele.") }
    val segmenter = remember { SceneSegmenter() }

    // Gestul și butonul Back revin din lista scenelor la editor, fără pierderea textului.
    BackHandler(enabled = selectedTab == EditorTab.SCENES) {
        selectedTab = EditorTab.TEXT
        message = "Te-ai întors la text. Conținutul a fost păstrat."
    }

    Scaffold(
        topBar = {
            Surface(tonalElevation = 2.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Text("Text to AI Video", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Studio de creare video",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == EditorTab.TEXT,
                    onClick = { selectedTab = EditorTab.TEXT },
                    icon = { Text("T", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("Text") }
                )
                NavigationBarItem(
                    selected = selectedTab == EditorTab.SCENES,
                    onClick = { if (scenes.isNotEmpty()) selectedTab = EditorTab.SCENES },
                    enabled = scenes.isNotEmpty(),
                    icon = { Text("S", style = MaterialTheme.typography.titleMedium) },
                    label = { Text("Scene") }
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
                    selectedTab = if (scenes.isNotEmpty()) EditorTab.SCENES else EditorTab.TEXT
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
                onBackToText = {
                    selectedTab = EditorTab.TEXT
                    message = "Te-ai întors la text. Conținutul a fost păstrat."
                },
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            )
        }
    }

    if (showClearConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearConfirmation = false },
            title = { Text("Ștergi textul?") },
            text = { Text("Textul și scenele pregătite vor fi șterse. Această acțiune nu poate fi anulată.") },
            confirmButton = {
                TextButton(onClick = {
                    sourceText = ""
                    scenes = emptyList()
                    selectedTab = EditorTab.TEXT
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
    onBackToText: () -> Unit,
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
            OutlinedButton(onClick = onBackToText) { Text("← Text") }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(scenes, key = { it.index }) { scene ->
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
