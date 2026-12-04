package com.virtualtouch.studio.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.virtualtouch.studio.model.MacroRepo
import com.virtualtouch.studio.model.MacroStep
import com.virtualtouch.studio.service.ScriptParser
import com.virtualtouch.studio.service.TouchOverlayService

private val Fg = Color(0xFFF8FAFC)
private val Mute = Color(0xFF94A3B8)
private val Line = Color(0xFF334155)

@Composable
private fun Chip(label: String, on: Boolean = false, color: Color = Color(0xFF1E293B), modifier: Modifier = Modifier, click: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(7.dp)).background(if (on) Color(0xFF0369A1) else color).border(1.dp, if (on) Color(0xFF38BDF8) else Line, RoundedCornerShape(7.dp)).clickable { click() }.padding(horizontal = 9.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Fg, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun Stepper(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = Mute, fontSize = 11.sp, modifier = Modifier.weight(1f))
        Chip("−") { onMinus() }
        Text(value, color = Fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.size(width = 64.dp, height = 20.dp), maxLines = 1)
        Chip("+") { onPlus() }
    }
}

@Composable
private fun Field(value: String, hint: String, onChange: (String) -> Unit, mono: Boolean = false, modifier: Modifier = Modifier) {
    BasicTextField(
        value = value, onValueChange = onChange, cursorBrush = SolidColor(Color(0xFF38BDF8)),
        textStyle = TextStyle(color = Fg, fontSize = 12.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default),
        modifier = modifier.fillMaxWidth().background(Color(0xFF0B0F17), RoundedCornerShape(7.dp)).border(1.dp, Line, RoundedCornerShape(7.dp)).padding(8.dp),
        decorationBox = { inner -> if (value.isEmpty()) Text(hint, color = Mute, fontSize = 12.sp); inner() }
    )
}

private const val SCRIPT_HELP = "# Commands (x y = pixels or %)\n# TAP 50% 50%     HOLD 540 1200 1500ms\n# SWIPE 50% 80% 50% 20% 300ms\n# WAIT 2s    WAIT_FOR \"Accept\" 10s\n# TAP_FOUND \"Accept\"   LOG text\n# LOOP 5 ... END (LOOP alone = forever)   STOP"

@Composable
fun MacroTab(service: TouchOverlayService) {
    val mc = service.macro
    val project by MacroRepo.project
    val selId by MacroRepo.selectedId
    val watching by mc.watching
    val recording by mc.recording
    val scriptRunning by mc.scriptRunning
    val appOnly by mc.currentAppOnly
    val status by mc.status
    var sub by remember { mutableStateOf("STEPS") }
    val selected = project.steps.firstOrNull { it.id == selId }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(if (watching) "■ Stop watch" else "▶ Watch", color = if (watching) Color(0xFF991B1B) else Color(0xFF166534), modifier = Modifier.weight(1f)) { if (watching) mc.stopWatch() else mc.startWatch() }
            Chip(if (recording) "■ Stop rec" else "● Record", color = if (recording) Color(0xFF991B1B) else Color(0xFF7F1D1D), modifier = Modifier.weight(1f)) { if (recording) mc.stopRecording() else mc.startRecording() }
            Chip("⬚ Pick", modifier = Modifier.weight(1f)) { mc.beginPick() }
        }
        var opts by remember { mutableStateOf(false) }
        Chip(if (opts) "⚙ Options ▲" else "⚙ Options ▼", on = opts, modifier = Modifier.fillMaxWidth()) { opts = !opts }
        if (opts) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(if (appOnly) "This app" else "Fullscreen", on = appOnly, modifier = Modifier.weight(1f)) { mc.currentAppOnly.value = !appOnly }
            Chip(if (project.ordered) "In order" else "Any order", on = project.ordered, modifier = Modifier.weight(1f)) { MacroRepo.setProject(project.copy(ordered = !project.ordered)) }
            Chip(if (project.loop) "Loop" else "Once", on = project.loop, modifier = Modifier.weight(1f)) { MacroRepo.setProject(project.copy(loop = !project.loop)) }
        }
        Text(status, color = Color(0xFF38BDF8), fontSize = 11.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Steps (${project.steps.size})", on = sub == "STEPS", modifier = Modifier.weight(1f)) { sub = "STEPS" }
            Chip("Script", on = sub == "SCRIPT", modifier = Modifier.weight(1f)) { sub = "SCRIPT" }
        }
        if (sub == "SCRIPT") ScriptSection(service, project.script, scriptRunning) else StepsSection(service, project.steps, selected)
    }
}

@Composable
private fun ScriptSection(service: TouchOverlayService, script: String, running: Boolean) {
    val mc = service.macro
    var draft by remember(script) { mutableStateOf(script) }
    val (_, errors) = remember(draft) { ScriptParser.parse(draft) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip(if (running) "■ Stop script" else "▶ Run script", color = if (running) Color(0xFF991B1B) else Color(0xFF166534), modifier = Modifier.weight(1f)) {
            if (running) mc.stopScript() else { MacroRepo.setProject(MacroRepo.project.value.copy(script = draft)); mc.runScript(draft) }
        }
        Chip("Save", modifier = Modifier.weight(1f)) { MacroRepo.setProject(MacroRepo.project.value.copy(script = draft)) }
        Chip("Clear", modifier = Modifier.weight(1f)) { draft = ""; MacroRepo.setProject(MacroRepo.project.value.copy(script = "")) }
    }
    Field(draft, SCRIPT_HELP, { draft = it }, mono = true, modifier = Modifier.height(190.dp))
    Text(if (errors.isEmpty()) "Syntax OK" else errors.first(), color = if (errors.isEmpty()) Color(0xFF22C55E) else Color(0xFFEF4444), fontSize = 11.sp)
    Text("Recording appends exact HOLD/SWIPE lines with WAIT gaps here.", color = Mute, fontSize = 10.sp)
}

@Composable
private fun StepsSection(service: TouchOverlayService, steps: List<MacroStep>, selected: MacroStep?) {
    val mc = service.macro
    if (steps.isEmpty()) Text("No targets yet. Tap Pick to draw a box around a button on screen, or Record to capture your own presses.", color = Mute, fontSize = 11.sp)
    steps.forEachIndexed { i, st ->
        val on = st.id == selected?.id
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (on) Color(0xFF1E293B) else Color(0xFF0B0F17)).border(1.dp, if (on) Color(0xFF38BDF8) else Line, RoundedCornerShape(8.dp)).clickable { MacroRepo.selectedId.value = st.id }.padding(6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val bmp = remember(st.imageFile) { MacroRepo.loadImage(st.imageFile) }
            if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.size(34.dp)) else Box(Modifier.size(34.dp).background(Line, RoundedCornerShape(4.dp)))
            Column(Modifier.weight(1f)) {
                Text("${i + 1}. ${st.name}", color = Fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text("${st.action} ${if (st.action == "PRESS") "${st.holdMs}ms" else ""} · ${st.anchors.size} ctx", color = Mute, fontSize = 10.sp, maxLines = 1)
            }
            Chip(if (st.enabled) "ON" else "off", on = st.enabled) { MacroRepo.update(st.id) { it.copy(enabled = !it.enabled) } }
            Chip("▲") { MacroRepo.move(st.id, -1) }
            Chip("▼") { MacroRepo.move(st.id, 1) }
        }
    }
    if (selected != null) StepEditor(mc, selected)
}

@Composable
private fun StepEditor(mc: com.virtualtouch.studio.service.MacroController, st: MacroStep) {
    fun upd(f: (MacroStep) -> MacroStep) = MacroRepo.update(st.id, f)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B0F17)).border(1.dp, Line, RoundedCornerShape(8.dp)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Field(st.name, "Name", { v -> upd { it.copy(name = v) } })
        Field(st.text, "Text to look for (used when no image, or as hint)", { v -> upd { it.copy(text = v) } })
        var sec by remember { mutableStateOf("ACTION") }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("ACTION" to "Action", "MATCH" to "Match", "CTX" to "Context").forEach { (k, l) -> Chip(l, on = sec == k, modifier = Modifier.weight(1f)) { sec = k } }
        }
        if (sec == "ACTION") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("PRESS", "SWIPE", "NONE").forEach { a -> Chip(a, on = st.action.uppercase() == a, modifier = Modifier.weight(1f)) { upd { it.copy(action = a) } } }
        }
        if (sec == "ACTION") Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Stepper("Hold / duration", "${st.holdMs} ms", { upd { it.copy(holdMs = (it.holdMs - if (it.holdMs > 1000) 100 else 10).coerceAtLeast(20L)) } }, { upd { it.copy(holdMs = (it.holdMs + if (it.holdMs >= 1000) 100 else 10).coerceAtMost(60000L)) } })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(70L, 300L, 700L, 1000L, 2000L, 5000L).forEach { ms -> Chip(if (ms >= 1000) "${ms / 1000}s" else "$ms", on = st.holdMs == ms, modifier = Modifier.weight(1f)) { upd { it.copy(holdMs = ms) } } }
        }
        if (st.action.uppercase() == "SWIPE") {
            Stepper("Swipe X", "${st.swipeDx.toInt()} px", { upd { it.copy(swipeDx = it.swipeDx - 20) } }, { upd { it.copy(swipeDx = it.swipeDx + 20) } })
            Stepper("Swipe Y", "${st.swipeDy.toInt()} px", { upd { it.copy(swipeDy = it.swipeDy - 20) } }, { upd { it.copy(swipeDy = it.swipeDy + 20) } })
        }
        }
        if (sec == "MATCH") Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Stepper("Match strictness", "${(st.threshold * 100).toInt()}%", { upd { it.copy(threshold = (it.threshold - 0.01f).coerceAtLeast(0.5f)) } }, { upd { it.copy(threshold = (it.threshold + 0.01f).coerceAtMost(0.99f)) } })
        Stepper("Cooldown", "${st.cooldownMs} ms", { upd { it.copy(cooldownMs = (it.cooldownMs - 250).coerceAtLeast(0L)) } }, { upd { it.copy(cooldownMs = it.cooldownMs + 250) } })
        Stepper("Max presses (0=∞)", "${st.maxFires}", { upd { it.copy(maxFires = (it.maxFires - 1).coerceAtLeast(0)) } }, { upd { it.copy(maxFires = it.maxFires + 1) } })
        Stepper("Press offset X", "${st.offsetX.toInt()} px", { upd { it.copy(offsetX = it.offsetX - 5) } }, { upd { it.copy(offsetX = it.offsetX + 5) } })
        Stepper("Press offset Y", "${st.offsetY.toInt()} px", { upd { it.copy(offsetY = it.offsetY - 5) } }, { upd { it.copy(offsetY = it.offsetY + 5) } })
        val full = st.regionL == 0f && st.regionT == 0f && st.regionR == 1f && st.regionB == 1f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (full) "Search: whole screen" else "Search: limited area", color = Mute, fontSize = 11.sp, modifier = Modifier.weight(1f))
            if (!full) Chip("Reset") { upd { it.copy(regionL = 0f, regionT = 0f, regionR = 1f, regionB = 1f) } }
        }
        }
        if (sec == "CTX") Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("Context near target (${st.anchors.size})", color = Mute, fontSize = 11.sp)
        if (st.anchors.isNotEmpty()) Chip(if (st.requireAllAnchors) "Need ALL context" else "Need ANY context", on = st.requireAllAnchors) { upd { it.copy(requireAllAnchors = !it.requireAllAnchors) } }
        st.anchors.forEach { a ->
            Column(Modifier.fillMaxWidth().background(Color(0xFF141B29), RoundedCornerShape(6.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val bmp = remember(a.imageFile) { MacroRepo.loadImage(a.imageFile) }
                    if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.size(28.dp))
                    Text(if (a.text.isNotBlank()) "“${a.text}”" else "image", color = Fg, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1)
                    Chip("✕") { upd { s -> s.copy(anchors = s.anchors.filter { it.id != a.id }) } }
                }
                Stepper("Within", "${a.maxDistPx.toInt()} px", { upd { s -> s.copy(anchors = s.anchors.map { if (it.id == a.id) it.copy(maxDistPx = (it.maxDistPx - 25f).coerceAtLeast(40f)) else it }) } }, { upd { s -> s.copy(anchors = s.anchors.map { if (it.id == a.id) it.copy(maxDistPx = it.maxDistPx + 25f) else it }) } })
            }
        }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Test now", color = Color(0xFF166534), modifier = Modifier.weight(1f)) { mc.testStep(st) }
            Chip("Delete", color = Color(0xFF991B1B), modifier = Modifier.weight(1f)) { MacroRepo.remove(st.id) }
        }
        Text("Pick ▸ '+Context' adds a nearby image the target must be close to; 'Search area' limits where to look.", color = Mute, fontSize = 10.sp)
    }
}
