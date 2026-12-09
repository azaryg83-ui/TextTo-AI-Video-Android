package ro.azaryg.texttoaivideo.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.UUID

private enum class Page { HOME, NEW_PROJECT, TEXT, AUDIO, DETAILS, STYLE, REVIEW, SAVED, SETTINGS, MODELS, VIDEO, PERFORMANCE, STORAGE, AUDIO_SETTINGS, SUBTITLES, APPEARANCE, ABOUT, EDITOR }
private data class SettingItem(val page: Page, val title: String, val description: String, val symbol: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppHomeScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("text_to_video_draft", Context.MODE_PRIVATE) }
    var page by remember { mutableStateOf(Page.HOME) }
    var projectName by remember { mutableStateOf("Proiect nou") }
    var script by remember { mutableStateOf("") }
    var voiceUri by remember { mutableStateOf("") }
    var duration by remember { mutableIntStateOf(30) }
    var aspect by remember { mutableStateOf("16:9") }
    var visualStyle by remember { mutableStateOf("Cinematic") }
    var tone by remember { mutableStateOf("Documentary") }
    var savedProjects by remember { mutableStateOf(prefs.all.keys.filter { it.startsWith("project_name_") }) }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            voiceUri = uri.toString()
        }
    }
    fun saveProject() {
        val id = UUID.randomUUID().toString()
        prefs.edit()
            .putString("project_name_$id", projectName.ifBlank { "Proiect fără titlu" })
            .putString("project_text_$id", script)
            .putString("project_audio_$id", voiceUri)
            .putInt("project_duration_$id", duration)
            .putString("project_aspect_$id", aspect)
            .putString("project_style_$id", visualStyle)
            .putString("project_tone_$id", tone)
            .apply()
        savedProjects = prefs.all.keys.filter { it.startsWith("project_name_") }
    }
    fun openEditor() {
        prefs.edit().putString("source_text", script).putString("voiceover_uri", voiceUri).apply()
        page = Page.EDITOR
    }
    val settings = listOf(
        SettingItem(Page.MODELS, "AI Models", "Instalare, verificare și administrare modele AI", "◈"),
        SettingItem(Page.VIDEO, "Video Generation", "Format, durată și preferințe de generare", "▣"),
        SettingItem(Page.PERFORMANCE, "Performance & Memory", "Diagnostic dispozitiv și protecție memorie", "▤"),
        SettingItem(Page.STORAGE, "Storage", "Spațiu disponibil și gestionarea proiectelor", "▱"),
        SettingItem(Page.AUDIO_SETTINGS, "Audio & Voiceover", "Preferințe pentru sunet și voce", "♫"),
        SettingItem(Page.SUBTITLES, "Subtitles", "Limbă și aspectul subtitrărilor", "▤"),
        SettingItem(Page.APPEARANCE, "Appearance", "Temă și aspect vizual", "◐"),
        SettingItem(Page.ABOUT, "About", "Versiune și informații aplicație", "ⓘ")
    )
    BackHandler(enabled = page != Page.HOME) {
        page = when (page) {
            Page.TEXT, Page.AUDIO -> Page.NEW_PROJECT
            Page.DETAILS -> Page.TEXT
            Page.STYLE -> Page.DETAILS
            Page.REVIEW -> Page.STYLE
            Page.MODELS, Page.VIDEO, Page.PERFORMANCE, Page.STORAGE, Page.AUDIO_SETTINGS, Page.SUBTITLES, Page.APPEARANCE, Page.ABOUT -> Page.SETTINGS
            Page.SETTINGS, Page.SAVED, Page.NEW_PROJECT, Page.EDITOR -> Page.HOME
            else -> Page.HOME
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(when (page) {
                    Page.HOME -> "Text to AI Video"
                    Page.SETTINGS -> "Settings"
                    Page.SAVED -> "Saved Projects"
                    Page.MODELS -> "AI Models"
                    else -> page.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
                }) },
                navigationIcon = {
                    if (page != Page.HOME && page != Page.EDITOR) TextButton(onClick = {
                        page = when (page) {
                            Page.MODELS, Page.VIDEO, Page.PERFORMANCE, Page.STORAGE, Page.AUDIO_SETTINGS, Page.SUBTITLES, Page.APPEARANCE, Page.ABOUT -> Page.SETTINGS
                            Page.SETTINGS, Page.SAVED, Page.NEW_PROJECT, Page.EDITOR -> Page.HOME
                            Page.TEXT, Page.AUDIO -> Page.NEW_PROJECT
                            Page.DETAILS -> Page.TEXT
                            Page.STYLE -> Page.DETAILS
                            Page.REVIEW -> Page.STYLE
                            else -> Page.HOME
                        }
                    }) { Text("‹") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (page) {
                Page.HOME -> {
                    Spacer(Modifier.height(20.dp))
                    Text("Studio de creare video AI", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Creează, organizează și continuă proiectele tale.")
                    HomeCard("＋", "New Project", "Începe un videoclip nou") { projectName = "Proiect nou"; script = ""; voiceUri = ""; page = Page.NEW_PROJECT }
                    HomeCard("▣", "Saved Projects", "Redeschide și continuă proiectele salvate · ${savedProjects.size}") { savedProjects = prefs.all.keys.filter { it.startsWith("project_name_") }; page = Page.SAVED }
                    HomeCard("⚙", "Settings", "Modele AI și configurarea aplicației") { page = Page.SETTINGS }
                }
                Page.NEW_PROJECT -> {
                    Text("Alege materialul de pornire", style = MaterialTheme.typography.titleLarge)
                    Text("Poți folosi doar text, doar voiceover sau ambele.")
                    HomeCard("T", "Add Text", if (script.isBlank()) "Adaugă scenariul sau ideea" else "Text adăugat · ${script.length} caractere") { page = Page.TEXT }
                    HomeCard("♫", "Add Sound / Voiceover", if (voiceUri.isBlank()) "Importă un fișier audio" else "Fișier audio selectat") { page = Page.AUDIO }
                    Button(onClick = { page = Page.DETAILS }, enabled = script.isNotBlank() || voiceUri.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Continuă") }
                }
                Page.TEXT -> {
                    Text("Textul proiectului", style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(script, { script = it }, Modifier.fillMaxWidth().weight(1f), label = { Text("Scenariu / idee") }, minLines = 8)
                    Button(onClick = { page = Page.NEW_PROJECT }, modifier = Modifier.fillMaxWidth()) { Text("Salvează textul și revino") }
                }
                Page.AUDIO -> {
                    Text("Voiceover / sunet", style = MaterialTheme.typography.titleLarge)
                    Text("Selectează un fișier audio din telefon. Fișierul va fi asociat proiectului.")
                    OutlinedButton(onClick = { audioPicker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) { Text("Alege fișier audio") }
                    Text(if (voiceUri.isBlank()) "Nu a fost selectat niciun fișier." else Uri.parse(voiceUri).lastPathSegment ?: "Audio selectat")
                    Button(onClick = { page = Page.NEW_PROJECT }, modifier = Modifier.fillMaxWidth()) { Text("Salvează și revino") }
                }
                Page.DETAILS -> {
                    Text("Detalii proiect", style = MaterialTheme.typography.titleLarge)
                    OutlinedTextField(projectName, { projectName = it }, Modifier.fillMaxWidth(), label = { Text("Numele proiectului") }, singleLine = true)
                    Text("Durată țintă: ${duration} secunde")
                    Slider(value = duration.toFloat(), onValueChange = { duration = it.toInt() }, valueRange = 10f..180f, steps = 16)
                    Text("Format video")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = aspect == "16:9", onClick = { aspect = "16:9" }, label = { Text("16:9") })
                        FilterChip(selected = aspect == "9:16", onClick = { aspect = "9:16" }, label = { Text("9:16") })
                    }
                    Button(onClick = { page = Page.STYLE }, modifier = Modifier.fillMaxWidth()) { Text("Continuă") }
                }
                Page.STYLE -> {
                    Text("Stilul videoclipului", style = MaterialTheme.typography.titleLarge)
                    Text("Stil vizual")
                    listOf("Cinematic", "Realistic", "Documentary", "Anime").forEach { FilterChip(visualStyle == it, { visualStyle = it }, label = { Text(it) }) }
                    Text("Ton")
                    listOf("Documentary", "Dramatic", "Neutral", "Mystery").forEach { FilterChip(tone == it, { tone = it }, label = { Text(it) }) }
                    Button(onClick = { page = Page.REVIEW }, modifier = Modifier.fillMaxWidth()) { Text("Verifică proiectul") }
                }
                Page.REVIEW -> {
                    Text("Verificare proiect", style = MaterialTheme.typography.titleLarge)
                    Text("Nume: $projectName")
                    Text("Text: ${if (script.isBlank()) "Nu" else "Da"}")
                    Text("Voiceover: ${if (voiceUri.isBlank()) "Nu" else "Da"}")
                    Text("Durată: $duration secunde · Format: $aspect")
                    Text("Stil: $visualStyle · Ton: $tone")
                    Button(onClick = { saveProject(); openEditor() }, modifier = Modifier.fillMaxWidth()) { Text("Salvează proiectul și deschide editorul") }
                    Text("Notă: generarea Wan locală rămâne disponibilă în editor după instalarea modelelor compatibile.", style = MaterialTheme.typography.bodySmall)
                }
                Page.SAVED -> {
                    if (savedProjects.isEmpty()) Text("Nu există încă proiecte salvate.")
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(savedProjects) { key ->
                            val id = key.removePrefix("project_name_")
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(prefs.getString(key, "Proiect") ?: "Proiect", style = MaterialTheme.typography.titleMedium)
                                    Text("Text: ${if (prefs.getString("project_text_$id", "").isNullOrBlank()) "Nu" else "Da"} · Audio: ${if (prefs.getString("project_audio_$id", "").isNullOrBlank()) "Nu" else "Da"}")
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(onClick = {
                                            projectName = prefs.getString(key, "Proiect") ?: "Proiect"
                                            script = prefs.getString("project_text_$id", "") ?: ""
                                            voiceUri = prefs.getString("project_audio_$id", "") ?: ""
                                            duration = prefs.getInt("project_duration_$id", 30)
                                            aspect = prefs.getString("project_aspect_$id", "16:9") ?: "16:9"
                                            visualStyle = prefs.getString("project_style_$id", "Cinematic") ?: "Cinematic"
                                            tone = prefs.getString("project_tone_$id", "Documentary") ?: "Documentary"
                                            openEditor()
                                        }) { Text("Deschide") }
                                        OutlinedButton(onClick = {
                                            prefs.edit().remove(key).remove("project_text_$id").remove("project_audio_$id").remove("project_duration_$id").remove("project_aspect_$id").remove("project_style_$id").remove("project_tone_$id").apply()
                                            savedProjects = prefs.all.keys.filter { it.startsWith("project_name_") }
                                        }) { Text("Șterge") }
                                    }
                                }
                            }
                        }
                    }
                }
                Page.SETTINGS -> {
                    Text("Configurarea aplicației", style = MaterialTheme.typography.titleLarge)
                    Text("Alege o categorie pentru a deschide pagina dedicată.")
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(settings) { item ->
                            Card(Modifier.fillMaxWidth().clickable { page = item.page }, shape = RoundedCornerShape(14.dp)) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(item.symbol, style = MaterialTheme.typography.headlineSmall)
                                    Column(Modifier.weight(1f)) {
                                        Text(item.title, style = MaterialTheme.typography.titleMedium)
                                        Text(item.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text("›", style = MaterialTheme.typography.titleLarge)
                                }
                            }
                        }
                    }
                }
                Page.MODELS -> AiModelManagerScreen(Modifier.fillMaxSize())
                Page.VIDEO -> {
                    Text("Video Generation", style = MaterialTheme.typography.titleLarge)
                    Text("Preferințe implicite pentru proiectele noi.")
                    Text("Durată implicită: ${prefs.getInt("default_duration", 30)} secunde")
                    Slider(prefs.getInt("default_duration", 30).toFloat(), { prefs.edit().putInt("default_duration", it.toInt()).apply() }, valueRange = 10f..180f, steps = 16)
                    Text("Format implicit")
                    listOf("16:9", "9:16").forEach { FilterChip(prefs.getString("default_aspect", "16:9") == it, { prefs.edit().putString("default_aspect", it).apply() }, label = { Text(it) }) }
                    SettingNote("Aceste valori sunt folosite ca preferințe implicite; fiecare proiect le poate modifica.")
                }
                Page.PERFORMANCE -> {
                    Text("Performance & Memory", style = MaterialTheme.typography.titleLarge)
                    Text("Setări de protecție pentru generarea locală.")
                    var safeMode by remember { mutableStateOf(prefs.getBoolean("safe_generation", true)) }
                    var backgroundAllowed by remember { mutableStateOf(prefs.getBoolean("background_generation", false)) }
                    SettingSwitch("Mod de generare prudent", "Păstrează protecțiile pentru memoria telefonului.", safeMode) { safeMode = it; prefs.edit().putBoolean("safe_generation", it).apply() }
                    SettingSwitch("Permite generarea în fundal", "Lasă serviciul de generare să continue după minimizarea aplicației.", backgroundAllowed) { backgroundAllowed = it; prefs.edit().putBoolean("background_generation", it).apply() }
                    SettingNote("Monitorizarea RAM/temperaturii și oprirea preventivă trebuie validate pe dispozitiv înainte de a promite protecție completă.")
                }
                Page.STORAGE -> {
                    Text("Storage", style = MaterialTheme.typography.titleLarge)
                    val stat = context.filesDir.usableSpace
                    Text("Spațiu liber în stocarea internă a aplicației: ${stat / 1_000_000_000.0} GB")
                    Text("Proiecte salvate: ${savedProjects.size}")
                    OutlinedButton(onClick = { savedProjects = prefs.all.keys.filter { it.startsWith("project_name_") } }) { Text("Reîmprospătează") }
                }
                Page.AUDIO_SETTINGS -> {
                    Text("Audio & Voiceover", style = MaterialTheme.typography.titleLarge)
                    var keepOriginal by remember { mutableStateOf(prefs.getBoolean("keep_voiceover", true)) }
                    var music by remember { mutableStateOf(prefs.getBoolean("background_music", false)) }
                    SettingSwitch("Păstrează voiceover-ul original", "Preferă înregistrarea importată ca pistă principală.", keepOriginal) { keepOriginal = it; prefs.edit().putBoolean("keep_voiceover", it).apply() }
                    SettingSwitch("Muzică de fundal", "Activează opțiunea implicită pentru muzică în proiecte noi.", music) { music = it; prefs.edit().putBoolean("background_music", it).apply() }
                }
                Page.SUBTITLES -> {
                    Text("Subtitles", style = MaterialTheme.typography.titleLarge)
                    var enabled by remember { mutableStateOf(prefs.getBoolean("subtitles_enabled", true)) }
                    SettingSwitch("Subtitrări activate implicit", "Preferință pentru proiectele noi.", enabled) { enabled = it; prefs.edit().putBoolean("subtitles_enabled", it).apply() }
                    var language by remember { mutableStateOf(prefs.getString("subtitle_language", "Română") ?: "Română") }
                    Text("Limba subtitrărilor")
                    listOf("Română", "English", "Auto").forEach { FilterChip(language == it, { language = it; prefs.edit().putString("subtitle_language", it).apply() }, label = { Text(it) }) }
                }
                Page.APPEARANCE -> {
                    Text("Appearance", style = MaterialTheme.typography.titleLarge)
                    var dark by remember { mutableStateOf(prefs.getBoolean("dark_theme", false)) }
                    SettingSwitch("Temă întunecată", "Preferință salvată pentru interfață.", dark) { dark = it; prefs.edit().putBoolean("dark_theme", it).apply() }
                    SettingNote("Tema va fi aplicată global într-o etapă separată de integrare a temei Compose.")
                }
                Page.ABOUT -> {
                    Text("Text to AI Video", style = MaterialTheme.typography.titleLarge)
                    Text("Versiune 0.1.0-alpha26")
                    Text("Aplicație Android pentru proiecte video și generare AI locală.")
                    Text("Pachet: ro.azaryg.texttoaivideo", style = MaterialTheme.typography.bodySmall)
                }
                Page.EDITOR -> TextToVideoScreen(onExitEditor = { page = Page.HOME })
            }
        }
    }
}

@Composable
private fun HomeCard(symbol: String, title: String, subtitle: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), shape = RoundedCornerShape(18.dp), elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(symbol, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", style = MaterialTheme.typography.headlineMedium)
        }
    }
}

@Composable
private fun SettingSwitch(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(description, style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked, onChange)
        }
    }
}

@Composable
private fun SettingNote(message: String) {
    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
