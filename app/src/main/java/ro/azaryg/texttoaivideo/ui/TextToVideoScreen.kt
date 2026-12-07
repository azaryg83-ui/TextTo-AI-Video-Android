package ro.azaryg.texttoaivideo.ui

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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ro.azaryg.texttoaivideo.core.scene.Scene
import ro.azaryg.texttoaivideo.core.scene.SceneSegmenter

@Composable
fun TextToVideoScreen() {
    var sourceText by remember { mutableStateOf("") }
    var scenes by remember { mutableStateOf<List<Scene>>(emptyList()) }
    var message by remember { mutableStateOf("Introdu textul pentru a pregăti scenele.") }
    val segmenter = remember { SceneSegmenter() }

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Text to AI Video", style = MaterialTheme.typography.headlineMedium)
        Text("Transformă un text într-un videoclip, pas cu pas.", style = MaterialTheme.typography.bodyMedium)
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
                    message = if (scenes.isEmpty()) "Adaugă text înainte de generare." else "Au fost pregătite ${scenes.size} scene. Segmentarea păstrează pasajele originale."
                },
                enabled = sourceText.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text("Analizează textul") }
        }
        Text(message, style = MaterialTheme.typography.bodySmall)
        if (scenes.isNotEmpty()) {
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
}
