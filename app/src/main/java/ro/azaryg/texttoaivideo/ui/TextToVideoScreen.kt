package ro.azaryg.texttoaivideo.ui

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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ro.azaryg.texttoaivideo.core.scene.Scene
import ro.azaryg.texttoaivideo.core.scene.SceneSegmenter

private const val PREFS_NAME = "text_to_video_draft"
private const val DRAFT_KEY = "source_text"

@Composable
fun TextToVideoScreen() {
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE) }
    var sourceText by remember { mutableStateOf(preferences.getString(DRAFT_KEY, "") ?: "") }
    var scenes by remember { mutableStateOf<List<Scene>>(emptyList()) }
    var showScenes by remember { mutableStateOf(false) }
    var showClearConfirmation by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Introdu textul pentru a pregăti scenele.") }
    val segmenter = remember { SceneSegmenter() }

    // Butonul Back al telefonului și gestul Android de revenire întorc din scene la editor.
    BackHandler(enabled = showScenes) {
        showScenes = false
        message = "Te-ai întors la text. Conținutul a fost păstrat."
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (showScenes) {
                OutlinedButton(onClick = {
                    showScenes = false
                    message = "Te-ai întors la text. Conținutul a fost păstrat."
                }) { Text("← Înapoi") }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Text to AI Video", style = MaterialTheme.typography.headlineMedium)
                Text("Transformă un text într-un videoclip, pas cu pas.", style = MaterialTheme.typography.bodyMedium)
            }
        }

        OutlinedTextField(
            value = sourceText,
            onValueChange = { sourceText = it },
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            label = { Text("Textul videoclipului") },
            placeholder = { Text("Lipește aici textul poveștii sau documentarului…") },
            minLines = 7,
            maxLines = 14
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    scenes = segmenter.segment(sourceText)
                    showScenes = scenes.isNotEmpty()
                    message = if (scenes.isEmpty()) {
                        "Adaugă text înainte de generare."
                    } else {
                        "Au fost pregătite ${scenes.size} scene. Segmentarea păstrează pasajele originale."
                    }
                },
                enabled = sourceText.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text("Analizează scena") }

            OutlinedButton(
                onClick = {
                    preferences.edit().putString(DRAFT_KEY, sourceText).apply()
                    Toast.makeText(context, "Text salvat pe telefon.", Toast.LENGTH_SHORT).show()
                    message = "Text salvat pe telefon."
                },
                enabled = sourceText.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text("Salvează") }
        }

        OutlinedButton(
            onClick = { showClearConfirmation = true },
            enabled = sourceText.isNotEmpty() || scenes.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Șterge textul") }

        Text(message, style = MaterialTheme.typography.bodySmall)

        if (showScenes && scenes.isNotEmpty()) {
            Text("Scene pregătite", style = MaterialTheme.typography.titleLarge)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(scenes, key = { it.index }) { scene ->
                    Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors()) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            Text("SCENA ${scene.index}", style = MaterialTheme.typography.labelLarge)
                            Spacer(Modifier.height(6.dp))
                            Text(scene.sourceText.trim(), style = MaterialTheme.typography.bodyMedium)
                            Spacer(Modifier.height(6.dp))
                            Text("Caractere ${scene.startOffset}–${scene.endOffsetExclusive}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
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
                    showScenes = false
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
