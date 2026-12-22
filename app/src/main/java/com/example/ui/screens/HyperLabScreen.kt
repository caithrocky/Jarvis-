package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.example.assistant.BinauralPreset
import com.example.assistant.QrCodeForge
import com.example.ui.JarvisUiState
import com.example.ui.components.HudGlassCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LocalJarvisColors
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftTurquoise
import com.example.ui.theme.SoftViolet
import com.example.ui.theme.WarningAmber
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HyperLabScreen(
    uiState: JarvisUiState,
    initialTab: Int = 0,
    onRunCouncilDebate: (String) -> Unit,
    onRunDeepResearch: (String) -> Unit,
    onInterpretPhrase: (String, String) -> Unit,
    onStartBinaural: (BinauralPreset, Int) -> Unit,
    onStopBinaural: () -> Unit,
    onToggleAcousticMeter: () -> Unit,
    onRefreshGpsHud: () -> Unit,
    onAskZyrax: (String) -> Unit,
    onSaveFactToMemory: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val jc = LocalJarvisColors.current
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 4)) }
    val tabTitles = listOf("Council & Research", "Interpreter", "Binaural & dB", "GPS & QR Forge", "Quant & Crypto")

    // Multi-Locale Interpreter TTS
    var ttsReady by remember { mutableStateOf(false) }
    val tts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) ttsReady = true
        }
        instance
    }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { tts.stop() }
            runCatching { tts.shutdown() }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onToggleAcousticMeter()
        else onShowMessage("Microphone permission needed for real-time dBFS spectrum meter.")
    }

    val locationPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) onRefreshGpsHud()
        else onShowMessage("Location permission denied; showing compass & barometer telemetry.")
    }

    var pendingMarkdownExport by remember { mutableStateOf("") }
    val exportDocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri != null && pendingMarkdownExport.isNotBlank()) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(pendingMarkdownExport.toByteArray(Charsets.UTF_8))
                }
                onShowMessage("Exported Markdown Dossier successfully!")
            }.onFailure {
                onShowMessage("Could not save file: ${it.message}")
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ScrollableTabRow(
            selectedTabIndex = selectedTab,
            containerColor = Color.Transparent,
            contentColor = ArcCyan,
            edgePadding = 12.dp
        ) {
            tabTitles.forEachIndexed { idx, title ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(title, maxLines = 1) },
                    modifier = Modifier.testTag("hyperlab_tab_$idx")
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (selectedTab) {
                0 -> item {
                    CouncilAndResearchTab(
                        uiState = uiState,
                        onRunCouncilDebate = onRunCouncilDebate,
                        onRunDeepResearch = onRunDeepResearch,
                        onSaveToMemory = onSaveFactToMemory,
                        onExportMarkdown = { md ->
                            pendingMarkdownExport = md
                            exportDocLauncher.launch("zyrax_research_dossier.md")
                        }
                    )
                }

                1 -> item {
                    LiveInterpreterTab(
                        uiState = uiState,
                        ttsReady = ttsReady,
                        onTranslate = onInterpretPhrase,
                        onSpeakTarget = { text, locale ->
                            val app = context.applicationContext as? com.example.JarvisApplication
                            if (text.isNotBlank() && app != null) {
                                app.voiceEngine.speakInterpreterNeuralPhrase(text, locale.toLanguageTag())
                            } else {
                                onShowMessage("Nothing to speak yet.")
                            }
                        }
                    )
                }

                2 -> item {
                    BinauralAndAcousticTab(
                        uiState = uiState,
                        onStartBinaural = onStartBinaural,
                        onStopBinaural = onStopBinaural,
                        onRequestToggleMeter = {
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED
                            if (granted) onToggleAcousticMeter()
                            else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    )
                }

                3 -> item {
                    LaunchedEffect(Unit) { onRefreshGpsHud() }
                    GpsAndQrForgeTab(
                        uiState = uiState,
                        onRefreshOrRequestGps = {
                            val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                                PackageManager.PERMISSION_GRANTED
                            val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                                PackageManager.PERMISSION_GRANTED
                            if (fine || coarse) onRefreshGpsHud()
                            else locationPermLauncher.launch(
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                            )
                        },
                        onShareQrBitmap = { bmp ->
                            runCatching {
                                val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                                val outFile = File(dir, "zyrax_qr_${System.currentTimeMillis()}.png")
                                FileOutputStream(outFile).use { fos -> bmp.compress(Bitmap.CompressFormat.PNG, 100, fos) }
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/png"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Share ZYRAX QR Code"))
                            }.onFailure { onShowMessage("Share failed: ${it.message}") }
                        }
                    )
                }

                else -> item {
                    HyperLabQuantCryptoContent(
                        onAskZyrax = onAskZyrax,
                        onShowMessage = onShowMessage
                    )
                }
            }
            item { Spacer(Modifier.height(20.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CouncilAndResearchTab(
    uiState: JarvisUiState,
    onRunCouncilDebate: (String) -> Unit,
    onRunDeepResearch: (String) -> Unit,
    onSaveToMemory: (String) -> Unit,
    onExportMarkdown: (String) -> Unit
) {
    val jc = LocalJarvisColors.current
    var query by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HudGlassCard(borderColor = SoftViolet.copy(alpha = 0.5f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Groups, contentDescription = null, tint = SoftViolet, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("MULTI-AGENT COUNCIL & RESEARCH", style = MaterialTheme.typography.titleMedium, color = SoftViolet)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Deploy 4 specialist AI minds (Architect, Red-Team Critic, Quant Engineer, Synthesizer) or compile a live web-verified Markdown research dossier.",
                style = MaterialTheme.typography.bodySmall,
                color = jc.mutedSlate
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Enter strategy, technical, or research topic") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth().testTag("council_query_input")
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { if (query.isNotBlank()) onRunCouncilDebate(query) },
                    enabled = !uiState.isRunningCouncil && query.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = SoftViolet),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("run_council_btn")
                ) {
                    if (uiState.isRunningCouncil) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    else Icon(Icons.Filled.Groups, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("4-Agent Debate", maxLines = 1)
                }
                Button(
                    onClick = { if (query.isNotBlank()) onRunDeepResearch(query) },
                    enabled = !uiState.isRunningResearch && query.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("run_research_btn")
                ) {
                    if (uiState.isRunningResearch) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    else Icon(Icons.Filled.TravelExplore, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Deep Dossier", maxLines = 1)
                }
            }
        }

        uiState.councilResult?.let { council ->
            HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.5f)) {
                Text("SYNTHESIS VERDICT", style = MaterialTheme.typography.labelLarge, color = ProfitEmerald)
                Spacer(Modifier.height(4.dp))
                Text(council.synthesis, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                Spacer(Modifier.height(10.dp))
                council.agents.forEach { agent ->
                    Spacer(Modifier.height(8.dp))
                    StatusBadge("${agent.roleTitle} • ${agent.badge}", SoftViolet)
                    Spacer(Modifier.height(4.dp))
                    Text(agent.insight, style = MaterialTheme.typography.bodySmall, color = Color(0xFFD6E4FA))
                }
            }
        }

        uiState.researchDossier?.let { dossier ->
            HudGlassCard(borderColor = ProfitEmerald.copy(alpha = 0.48f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("DOSSIER: ${dossier.topic.take(28)}", style = MaterialTheme.typography.titleSmall, color = ArcCyan)
                    StatusBadge("${dossier.sources.size} Sources", ProfitEmerald)
                }
                Spacer(Modifier.height(8.dp))
                Text(dossier.markdownBody, style = MaterialTheme.typography.bodySmall, color = Color.White)
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onExportMarkdown(dossier.markdownBody) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export .md File")
                    }
                    OutlinedButton(
                        onClick = { onSaveToMemory("Research [${dossier.topic}]: ${dossier.markdownBody.take(220)}") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Commit to Memory")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveInterpreterTab(
    uiState: JarvisUiState,
    ttsReady: Boolean,
    onTranslate: (String, String) -> Unit,
    onSpeakTarget: (String, Locale) -> Unit
) {
    val jc = LocalJarvisColors.current
    val languages = listOf(
        "Spanish" to Locale("es", "ES"),
        "French" to Locale.FRENCH,
        "German" to Locale.GERMAN,
        "Swahili" to Locale("sw", "KE"),
        "Japanese" to Locale.JAPANESE,
        "Arabic" to Locale("ar"),
        "Hindi" to Locale("hi", "IN"),
        "Portuguese" to Locale("pt", "BR"),
        "Korean" to Locale.KOREAN,
        "Mandarin" to Locale.SIMPLIFIED_CHINESE
    )
    var sourceText by remember { mutableStateOf("") }
    var targetIndex by remember { mutableIntStateOf(0) }
    val targetLang = languages[targetIndex]

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HudGlassCard(borderColor = SoftTurquoise.copy(alpha = 0.5f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Translate, contentDescription = null, tint = SoftTurquoise, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("REAL-TIME BILINGUAL INTERPRETER", style = MaterialTheme.typography.titleMedium, color = SoftTurquoise)
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                languages.forEachIndexed { idx, (name, _) ->
                    FilterChip(selected = targetIndex == idx, onClick = { targetIndex = idx }, label = { Text(name) })
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = sourceText,
                onValueChange = { sourceText = it },
                label = { Text("Phrase to translate & speak in ${targetLang.first}") },
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().testTag("interpreter_input")
            )
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { if (sourceText.isNotBlank()) onTranslate(sourceText, targetLang.first) },
                enabled = sourceText.isNotBlank() && !uiState.isInterpreting,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("interpreter_translate_btn")
            ) {
                Text(if (uiState.isInterpreting) "Translating..." else "Translate to ${targetLang.first}")
            }
        }

        uiState.interpreterResult?.let { translated ->
            HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.55f)) {
                Text("${targetLang.first.uppercase(Locale.US)} OUTPUT", style = MaterialTheme.typography.labelLarge, color = ArcCyan)
                Spacer(Modifier.height(6.dp))
                Text(translated, style = MaterialTheme.typography.bodyLarge, color = Color.White)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onSpeakTarget(translated, targetLang.second) },
                    enabled = ttsReady,
                    colors = ButtonDefaults.buttonColors(containerColor = SoftTurquoise, contentColor = Color(0xFF04101C)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Speak Aloud in ${targetLang.first}")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BinauralAndAcousticTab(
    uiState: JarvisUiState,
    onStartBinaural: (BinauralPreset, Int) -> Unit,
    onStopBinaural: () -> Unit,
    onRequestToggleMeter: () -> Unit
) {
    val jc = LocalJarvisColors.current
    val synth = uiState.binauralState
    val meter = uiState.acousticState
    var selectedPreset by remember { mutableStateOf(BinauralPreset.GAMMA_40) }
    var minutes by remember { mutableIntStateOf(25) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HudGlassCard(borderColor = SoftViolet.copy(alpha = 0.5f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.GraphicEq, contentDescription = null, tint = SoftViolet, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("NEURAL BINAURAL SYNTH", style = MaterialTheme.typography.titleMedium, color = SoftViolet)
                }
                if (synth.isPlaying) {
                    val m = synth.remainingSeconds / 60
                    val s = synth.remainingSeconds % 60
                    StatusBadge(String.format(Locale.US, "%02d:%02d", m, s), ProfitEmerald)
                }
            }
            Spacer(Modifier.height(8.dp))
            BinauralWaveformCanvas(samples = synth.waveformSamples, isPlaying = synth.isPlaying)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BinauralPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = (if (synth.isPlaying) synth.activePreset else selectedPreset) == preset,
                        onClick = {
                            selectedPreset = preset
                            if (synth.isPlaying) onStartBinaural(preset, minutes)
                        },
                        label = { Text(preset.label) }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 25, 50).forEach { dur ->
                    FilterChip(selected = minutes == dur, onClick = { minutes = dur }, label = { Text("${dur}m") })
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { if (synth.isPlaying) onStopBinaural() else onStartBinaural(selectedPreset, minutes) },
                colors = ButtonDefaults.buttonColors(containerColor = if (synth.isPlaying) AlertCrimson else ElectricBlue),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("binaural_toggle_btn")
            ) {
                Icon(if (synth.isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (synth.isPlaying) "Stop Audio Reactor" else "Start ${selectedPreset.label}")
            }
        }

        HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.45f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Mic, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("ACOUSTIC dBFS & PITCH HUD", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                }
                StatusBadge(if (meter.isRunning) "${meter.dbfs.toInt()} dBFS" else "Standby", if (meter.isRunning) ProfitEmerald else jc.mutedSlate)
            }
            Spacer(Modifier.height(8.dp))
            AcousticSpectrumCanvas(bars = meter.bars, dbfs = meter.dbfs, isRunning = meter.isRunning)
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (meter.isRunning) "Peak Frequency: ${meter.peakHz} Hz • Floor: ${meter.noiseFloorLabel}" else "Tap Start to measure real-time acoustic volume & pitch peak.",
                style = MaterialTheme.typography.bodySmall,
                color = jc.mutedSlate
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onRequestToggleMeter,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("acoustic_meter_btn")
            ) {
                Text(if (meter.isRunning) "Stop Acoustic Analyzer" else "Start Acoustic Analyzer")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GpsAndQrForgeTab(
    uiState: JarvisUiState,
    onRefreshOrRequestGps: () -> Unit,
    onShareQrBitmap: (Bitmap) -> Unit
) {
    val jc = LocalJarvisColors.current
    val gps = uiState.gpsHudSnapshot
    val tel = uiState.hardwareTelemetry
    var qrInput by remember { mutableStateOf("https://zyrax.ai") }
    var wifiMode by remember { mutableStateOf(false) }
    var wifiSsid by remember { mutableStateOf("") }
    var wifiPass by remember { mutableStateOf("") }

    val qrPayload = if (wifiMode) QrCodeForge.generateWifiPayload(wifiSsid.ifBlank { "MyWiFi" }, wifiPass) else qrInput
    val qrMatrix = remember(qrPayload) { QrCodeForge.encode(qrPayload) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HudGlassCard(borderColor = ElectricBlue.copy(alpha = 0.5f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.LocationOn, contentDescription = null, tint = ElectricBlue, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("GPS, SOLAR & HORIZON HUD", style = MaterialTheme.typography.titleMedium, color = ElectricBlue)
                }
                OutlinedButton(onClick = onRefreshOrRequestGps, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (gps.hasLocationPermission) "Fix GPS" else "Allow GPS")
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                CompassHorizonDialCanvas(
                    azimuthDeg = tel.compassDegrees,
                    pitchDeg = gps.pitchDegrees,
                    rollDeg = gps.rollDegrees
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(gps.placeLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
                    if (gps.latitude != null && gps.longitude != null) {
                        Text(
                            text = String.format(Locale.US, "%.5f°, %.5f° (±%.0fm)", gps.latitude, gps.longitude, gps.accuracyMeters ?: 0f),
                            style = MaterialTheme.typography.bodySmall,
                            color = ArcCyan
                        )
                    }
                    gps.solar?.let { s ->
                        Text("Sunrise ${s.sunriseLocal} • Noon ${s.solarNoonLocal} • Sunset ${s.sunsetLocal}", style = MaterialTheme.typography.bodySmall, color = WarningAmber)
                    }
                    Text(
                        text = "Heading ${tel.compassDegrees ?: "--"}° ${tel.compassCardinal} • Tilt ${gps.pitchDegrees.toInt()}°/${gps.rollDegrees.toInt()}°" +
                            (gps.pressureHpa?.let { " • ${it.toInt()} hPa" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = jc.mutedSlate
                    )
                }
            }
        }

        HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.5f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.QrCode2, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("ISO-18004 QR CODE FORGE", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !wifiMode, onClick = { wifiMode = false }, label = { Text("URL / Text") })
                FilterChip(selected = wifiMode, onClick = { wifiMode = true }, label = { Text("Wi-Fi Share QR") })
            }
            Spacer(Modifier.height(8.dp))
            if (wifiMode) {
                OutlinedTextField(value = wifiSsid, onValueChange = { wifiSsid = it }, label = { Text("Wi-Fi Network Name (SSID)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(value = wifiPass, onValueChange = { wifiPass = it }, label = { Text("Wi-Fi Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            } else {
                OutlinedTextField(value = qrInput, onValueChange = { qrInput = it }, label = { Text("Text, Link, or Payload") }, maxLines = 2, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(12.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                QrMatrixCanvas(matrix = qrMatrix)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onShareQrBitmap(QrCodeForge.renderToBitmap(qrMatrix)) },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share Scannable QR PNG")
                }
            }
        }
    }
}
