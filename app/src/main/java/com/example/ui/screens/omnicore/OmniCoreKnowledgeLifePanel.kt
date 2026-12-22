package com.example.ui.screens.omnicore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.MemoryFactEntity
import com.example.omnicore.OmniCoreRepository
import com.example.omnicore.OmniCoreState
import com.example.omnicore.OmniFlashcard
import com.example.omnicore.OmniKnowledgeEdge
import com.example.omnicore.OmniProdHardwareHealthSecurityEngines
import com.example.omnicore.OmniTaskEntry
import com.example.omnicore.OmniTradingMemoryEngines
import com.example.omnicore.OmniVoiceVisionAutomationEngines
import com.example.omnicore.OmniWorkoutLog
import com.example.omnicore.TimeSlot
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftTurquoise
import com.example.ui.theme.WarningAmber
import java.util.Calendar

@Composable
fun OmniCoreKnowledgeLifePanel(
    repo: OmniCoreRepository,
    state: OmniCoreState,
    memories: List<MemoryFactEntity>,
    onOpenVisionEyes: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    // Voice Memos (#1–#12)
    var memoTitle by remember { mutableStateOf("") }
    var memoBody by remember { mutableStateOf("") }

    // Vision Parsers (#14–#17)
    var visionText by remember { mutableStateOf("Coffee Shop\nSubtotal 10.00\nTax 0.80\nTotal 10.80") }
    var visionOut by remember { mutableStateOf("") }

    // RAG Search (#65) & Contradiction (#68)
    var ragQuery by remember { mutableStateOf("") }
    var ragOut by remember { mutableStateOf("") }

    // Knowledge Graph (#67)
    var nodeFrom by remember { mutableStateOf("") }
    var nodeRel by remember { mutableStateOf("relates_to") }
    var nodeTo by remember { mutableStateOf("") }

    // SM-2 Flashcards (#71)
    var fcFront by remember { mutableStateOf("") }
    var fcBack by remember { mutableStateOf("") }
    var fcReveal by remember { mutableStateOf(false) }

    // Tasks / Packing / Grocery / Contract (#75–#83)
    var taskIn by remember { mutableStateOf("") }
    var packingDays by remember { mutableStateOf("4") }
    var packingClimate by remember { mutableStateOf("warm") }
    var contractText by remember { mutableStateOf("") }
    var contractOut by remember { mutableStateOf("") }

    // Health (#94–#99)
    var exName by remember { mutableStateOf("Squat") }
    var exWeight by remember { mutableStateOf("80") }
    var exReps by remember { mutableStateOf("8") }
    var sleepOut by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // #1–#12 Voice Profiles & Voice Memos
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#1–#12 Voice Tuning & Memos (${state.voiceMemos.size})", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text("Adaptive Speech Speed (#6)", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = state.adaptiveSpeechEnabled, onCheckedChange = { v -> repo.update { it.copy(adaptiveSpeechEnabled = v) } })
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text("Noise-Gate Clarity (#11)", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = state.noiseGateEnabled, onCheckedChange = { v -> repo.update { it.copy(noiseGateEnabled = v) } })
                    }
                    OutlinedTextField(memoTitle, { memoTitle = it }, Modifier.fillMaxWidth(), label = { Text("Memo title") }, singleLine = true)
                    OutlinedTextField(memoBody, { memoBody = it }, Modifier.fillMaxWidth(), label = { Text("Transcript / note") }, singleLine = true)
                    Button(
                        onClick = {
                            if (memoTitle.isNotBlank() || memoBody.isNotBlank()) {
                                repo.addVoiceMemo(memoTitle.ifBlank { "Voice Memo" }, memoBody)
                                memoTitle = ""; memoBody = ""
                                onShowMessage("Saved voice memo locally.")
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("memo_save_btn")
                    ) { Text("Save Voice Memo") }
                }
            }
        }

        // #14–#22 Vision Parsers (Receipt, Math, vCard, Allergens)
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#14–#22 Vision Document Tools", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(visionText, { visionText = it }, Modifier.fillMaxWidth().testTag("vision_tool_input"), label = { Text("Paste receipt, equation, card, or ingredients") }, minLines = 3)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val r = OmniVoiceVisionAutomationEngines.parseReceipt(visionText)
                            visionOut = "Vendor: ${r.vendor} | Total: ${r.currency} ${r.total ?: "?"} | Tax: ${r.tax ?: "?"}"
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("receipt_parse_btn")) { Text("Receipt") }
                        OutlinedButton(onClick = {
                            val eq = OmniVoiceVisionAutomationEngines.evaluateArithmeticExpression(visionText.trim())
                            visionOut = eq.fold({ "Result: $it" }, { it.message ?: "Invalid math" })
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("math_solve_btn")) { Text("Solve") }
                        OutlinedButton(onClick = {
                            val a = OmniVoiceVisionAutomationEngines.scanAllergensAndCautions(visionText)
                            visionOut = "${a.summary} ${a.flaggedAllergens.joinToString()}"
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("allergen_btn")) { Text("Allergens") }
                    }
                    OutlinedButton(onClick = onOpenVisionEyes, modifier = Modifier.heightIn(min = 48.dp)) { Text("Open Live Camera Vision Eyes") }
                    if (visionOut.isNotBlank()) Text(visionOut, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                }
            }
        }

        // #65–#74 Local Semantic RAG, Knowledge Graph, Contradictions, Personas
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#65–#74 Memory RAG, Graph & Personas", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(ragQuery, { ragQuery = it }, Modifier.fillMaxWidth().testTag("rag_search_input"), label = { Text("Semantic search across memories & memos") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val docs = memories.map { it.category to it.summary } + state.voiceMemos.map { it.title to it.transcript }
                            val hits = OmniTradingMemoryEngines.semanticSearch(ragQuery, docs)
                            ragOut = if (hits.isEmpty()) "No matching memories found." else hits.joinToString("\n") { "• [${"%.2f".format(it.score)}] ${it.title}: ${it.snippet}" }
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("rag_search_btn")) { Text("RAG Search") }
                        OutlinedButton(onClick = {
                            val c = OmniTradingMemoryEngines.detectContradictions(memories.map { it.summary })
                            ragOut = if (c.isEmpty()) "No time/budget contradictions detected." else c.joinToString("\n") { "⚠ $it" }
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("contradiction_btn")) { Text("Contradictions") }
                    }
                    if (ragOut.isNotBlank()) Text(ragOut, style = MaterialTheme.typography.bodySmall, color = SoftTurquoise)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(nodeFrom, { nodeFrom = it }, Modifier.weight(1f), label = { Text("From") }, singleLine = true)
                        OutlinedTextField(nodeRel, { nodeRel = it }, Modifier.weight(1f), label = { Text("Relation") }, singleLine = true)
                        OutlinedTextField(nodeTo, { nodeTo = it }, Modifier.weight(1f), label = { Text("To") }, singleLine = true)
                    }
                    OutlinedButton(onClick = {
                        if (nodeFrom.isNotBlank() && nodeTo.isNotBlank()) {
                            repo.addKnowledgeEdge(OmniKnowledgeEdge(fromNode = nodeFrom.trim(), relation = nodeRel.trim(), toNode = nodeTo.trim()))
                            nodeFrom = ""; nodeTo = ""
                        }
                    }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Link Knowledge Node (${state.knowledgeEdges.size})") }
                    Text("Active persona (#73): ${state.customPersonas.firstOrNull { it.id == state.activePersonaId }?.name ?: "Executive Aide"}", style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                }
            }
        }

        // #71 SM-2 Flashcards
        item {
            val dueCard = remember(state.flashcards) {
                state.flashcards.minByOrNull { it.nextReviewMs }
            }
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#71–#72 SM-2 Flashcards (${state.flashcards.size})", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(fcFront, { fcFront = it }, Modifier.weight(1f), label = { Text("Question") }, singleLine = true)
                        OutlinedTextField(fcBack, { fcBack = it }, Modifier.weight(1f), label = { Text("Answer") }, singleLine = true)
                    }
                    Button(onClick = {
                        if (fcFront.isNotBlank() && fcBack.isNotBlank()) {
                            repo.addFlashcard(OmniFlashcard(deck = "General", front = fcFront.trim(), back = fcBack.trim()))
                            fcFront = ""; fcBack = ""
                        }
                    }, modifier = Modifier.heightIn(min = 48.dp).testTag("fc_add_btn")) { Text("Add Flashcard") }
                    if (dueCard != null) {
                        Text("Review: ${dueCard.front}", fontWeight = FontWeight.SemiBold)
                        if (fcReveal) {
                            Text("Answer: ${dueCard.back}", color = ProfitEmerald)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { repo.updateFlashcard(OmniTradingMemoryEngines.reviewFlashcardSm2(dueCard, 2)); fcReveal = false }, Modifier.heightIn(min = 48.dp)) { Text("Again") }
                                Button(onClick = { repo.updateFlashcard(OmniTradingMemoryEngines.reviewFlashcardSm2(dueCard, 4)); fcReveal = false }, Modifier.heightIn(min = 48.dp)) { Text("Good") }
                                OutlinedButton(onClick = { repo.updateFlashcard(OmniTradingMemoryEngines.reviewFlashcardSm2(dueCard, 5)); fcReveal = false }, Modifier.heightIn(min = 48.dp)) { Text("Easy") }
                            }
                        } else {
                            OutlinedButton(onClick = { fcReveal = true }, Modifier.heightIn(min = 48.dp)) { Text("Reveal Answer") }
                        }
                    }
                }
            }
        }

        // #75–#83 Productivity, Packing, Grocery & Contract Risk
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#75–#83 Tasks, Packing, Grocery & Contracts", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(taskIn, { taskIn = it }, Modifier.weight(1f), label = { Text("Add grocery / shared task") }, singleLine = true)
                        Button(onClick = {
                            if (taskIn.isNotBlank()) {
                                val aisle = OmniProdHardwareHealthSecurityEngines.categorizeGroceryItem(taskIn)
                                repo.addTask(OmniTaskEntry(title = taskIn.trim(), listType = "GROCERY", category = aisle))
                                taskIn = ""
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("task_add_btn")) { Text("Add") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(packingDays, { packingDays = it }, Modifier.weight(1f), label = { Text("Days") }, singleLine = true)
                        OutlinedTextField(packingClimate, { packingClimate = it }, Modifier.weight(1f), label = { Text("warm/cold/rain") }, singleLine = true)
                        OutlinedButton(onClick = {
                            val list = OmniProdHardwareHealthSecurityEngines.generatePackingList(packingDays.toIntOrNull() ?: 3, packingClimate, true)
                            list.forEach { repo.addTask(it) }
                            onShowMessage("Added ${list.size} packing items.")
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("packing_gen_btn")) { Text("Pack List") }
                    }
                    state.tasks.take(5).forEach { t ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = t.done, onCheckedChange = { repo.toggleTaskDone(t.id) })
                            Text("${t.title} [${t.category}]", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    OutlinedTextField(contractText, { contractText = it }, Modifier.fillMaxWidth(), label = { Text("#82 Paste contract clause to scan") }, minLines = 2)
                    OutlinedButton(onClick = {
                        val risks = OmniProdHardwareHealthSecurityEngines.highlightContractRisks(contractText)
                        contractOut = if (risks.isEmpty()) "No major risk clauses spotted." else risks.joinToString("\n") { "[${it.severity}] ${it.clauseType}: ${it.excerpt}" }
                        val sampleFree = OmniProdHardwareHealthSecurityEngines.findFreeSlots(listOf(TimeSlot(600, 660), TimeSlot(780, 840)))
                        contractOut += "\nSample free slots: ${sampleFree.joinToString { it.format() }}"
                    }, modifier = Modifier.heightIn(min = 48.dp).testTag("contract_scan_btn")) { Text("Scan Contract Risks") }
                    if (contractOut.isNotBlank()) Text(contractOut, style = MaterialTheme.typography.bodySmall, color = WarningAmber)
                }
            }
        }

        // #94–#99 Health, Hydration, Sleep-Cycle & Workout Tracker
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#94–#99 Health, Sleep & Workout", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    Text("Hydration today: ${state.hydrationMlToday} / ${state.hydrationGoalMl} mL", color = ProfitEmerald, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { repo.logWater(250) }, Modifier.heightIn(min = 48.dp).testTag("water_250_btn")) { Text("+250 mL") }
                        OutlinedButton(onClick = { repo.logWater(500) }, Modifier.heightIn(min = 48.dp).testTag("water_500_btn")) { Text("+500 mL") }
                        OutlinedButton(onClick = {
                            val cal = Calendar.getInstance()
                            sleepOut = "Wake windows: " + OmniProdHardwareHealthSecurityEngines.calculateSleepCycleWakeTimes(
                                cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)
                            ).joinToString(" | ")
                        }, Modifier.heightIn(min = 48.dp).testTag("sleep_calc_btn")) { Text("Sleep Alarm") }
                    }
                    if (sleepOut.isNotBlank()) Text(sleepOut, style = MaterialTheme.typography.bodySmall, color = SoftTurquoise)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(exName, { exName = it }, Modifier.weight(1.4f), label = { Text("Exercise") }, singleLine = true)
                        OutlinedTextField(exWeight, { exWeight = it }, Modifier.weight(1f), label = { Text("kg") }, singleLine = true)
                        OutlinedTextField(exReps, { exReps = it }, Modifier.weight(0.8f), label = { Text("Reps") }, singleLine = true)
                    }
                    Button(onClick = {
                        val w = exWeight.toDoubleOrNull() ?: return@Button
                        val r = exReps.toIntOrNull() ?: return@Button
                        repo.addWorkout(OmniWorkoutLog(exercise = exName.trim(), sets = 1, reps = r, weightKg = w))
                        val e1rm = OmniProdHardwareHealthSecurityEngines.estimateOneRepMaxKg(w, r)
                        onShowMessage("Logged $exName! Est. 1RM: ${"%.1f".format(e1rm)} kg (rest ${OmniProdHardwareHealthSecurityEngines.recommendedRestSeconds(r)}s)")
                    }, modifier = Modifier.heightIn(min = 48.dp).testTag("workout_log_btn")) { Text("Log Set (${state.workouts.size})") }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
