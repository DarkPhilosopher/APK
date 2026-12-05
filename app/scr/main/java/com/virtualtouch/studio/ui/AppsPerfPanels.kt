package com.virtualtouch.studio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.virtualtouch.studio.mini.MiniAppDef
import com.virtualtouch.studio.mini.MiniCheck
import com.virtualtouch.studio.mini.MiniRepo
import com.virtualtouch.studio.service.TouchOverlayService

private val Fg = Color(0xFFF8FAFC)
private val Mute = Color(0xFF94A3B8)
private val Edge = Color(0xFF334155)

@Composable
private fun Btn(label: String, color: Color = Color(0xFF1E293B), modifier: Modifier = Modifier, click: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(7.dp)).background(color).border(1.dp, Edge, RoundedCornerShape(7.dp)).clickable { click() }.padding(horizontal = 9.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Fg, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
fun AppsTab(service: TouchOverlayService) {
    val apps by MiniRepo.apps
    val sessions = service.minis.sessions
    var openId by remember { mutableStateOf<String?>(null) }
    val open = apps.firstOrNull { it.id == openId }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (open == null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Btn("+ New app", Color(0xFF166534), Modifier.weight(1f)) { openId = MiniRepo.newApp().id }
                Btn("■ Stop all", Color(0xFF991B1B), Modifier.weight(1f)) { service.minis.stopAll() }
            }
            Text("Mini-apps are small programs written in a Kotlin-like language. Several can run at the same time. They are interpreted live, not compiled.", color = Mute, fontSize = 11.sp)
            apps.forEach { a ->
                val on = sessions.containsKey(a.id)
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B0F17)).border(1.dp, if (on) Color(0xFF22C55E) else Edge, RoundedCornerShape(8.dp)).padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(a.name, color = Fg, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), maxLines = 1)
                    Switch(checked = on, onCheckedChange = { if (it) service.minis.start(a.id) else service.minis.stop(a.id) })
                    Btn("Open") { openId = a.id }
                }
            }
        } else AppDetail(service, open, sessions.containsKey(open.id)) { openId = null }
    }
}

@Composable
private fun AppDetail(service: TouchOverlayService, app: MiniAppDef, running: Boolean, back: () -> Unit) {
    var name by remember(app.id) { mutableStateOf(app.name) }
    var code by remember(app.id) { mutableStateOf(app.code) }
    var tab by remember { mutableStateOf("RUN") }
    var confirmDel by remember { mutableStateOf(false) }
    val session = service.minis.sessions[app.id]
    val err = remember(code) { MiniCheck.check(code) }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Btn("◀ Back") { back() }
        Btn(if (running) "■ Stop" else "▶ Run", if (running) Color(0xFF991B1B) else Color(0xFF166534), Modifier.weight(1f)) {
            if (running) service.minis.stop(app.id) else { MiniRepo.upsert(app.copy(name = name, code = code)); service.minis.start(app.id) }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Btn("Run view", if (tab == "RUN") Color(0xFF0369A1) else Color(0xFF1E293B), Modifier.weight(1f)) { tab = "RUN" }
        Btn("Code", if (tab == "CODE") Color(0xFF0369A1) else Color(0xFF1E293B), Modifier.weight(1f)) { tab = "CODE" }
        Btn("Settings", if (tab == "SET") Color(0xFF0369A1) else Color(0xFF1E293B), Modifier.weight(1f)) { tab = "SET" }
    }
    when (tab) {
        "RUN" -> {
            if (session == null) Text("Not running. Press Run.", color = Mute, fontSize = 11.sp)
            else {
                session.ui.value.forEach { item ->
                    if (item.kind == "text") Text(item.text, color = Fg, fontSize = 12.sp)
                    else Btn(item.text, Color(0xFF0369A1), Modifier.fillMaxWidth()) { item.fn?.let { service.minis.click(app.id, it) } }
                }
                Text("Output", color = Mute, fontSize = 10.sp)
                session.log.take(12).forEach { Text(it, color = Color(0xFFCBD5E1), fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
            }
        }
        "CODE" -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MiniRepo.EXAMPLES.forEach { (n, c) -> Btn(n, modifier = Modifier.weight(1f)) { code = c } }
            }
            Box(Modifier.fillMaxWidth().height(230.dp).background(Color(0xFF0B0F17), RoundedCornerShape(8.dp)).border(1.dp, if (err == null) Edge else Color(0xFFEF4444), RoundedCornerShape(8.dp)).padding(8.dp)) {
                BasicTextField(value = code, onValueChange = { code = it }, cursorBrush = SolidColor(Color(0xFF38BDF8)),
                    textStyle = TextStyle(color = Fg, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp),
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()))
            }
            Text(err ?: "Syntax OK", color = if (err == null) Color(0xFF22C55E) else Color(0xFFEF4444), fontSize = 11.sp)
            Btn("Save", Color(0xFF166534), Modifier.fillMaxWidth()) { MiniRepo.upsert(app.copy(name = name, code = code)) }
            Text("Commands: text(\"x\")  button(\"x\") { }  println  sleep(ms)  repeat(n) { }  while/if/for/fun/val/var\nDevice: tap(x,y)  hold(x,y,ms)  swipe(x1,y1,x2,y2,ms)  found(\"text\")  tapFound(\"text\")  cpu() gpu() mem() temp() battery()  overloaded()  module(\"ocr\", false)\nx,y may be pixels or \"50%\".", color = Mute, fontSize = 10.sp)
        }
        else -> {
            BasicTextField(value = name, onValueChange = { name = it; MiniRepo.upsert(app.copy(name = it, code = code)) }, textStyle = TextStyle(color = Fg, fontSize = 12.sp), cursorBrush = SolidColor(Color(0xFF38BDF8)),
                modifier = Modifier.fillMaxWidth().background(Color(0xFF0B0F17), RoundedCornerShape(7.dp)).border(1.dp, Edge, RoundedCornerShape(7.dp)).padding(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-start with overlay", color = Fg, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Switch(checked = app.autoStart, onCheckedChange = { MiniRepo.upsert(app.copy(autoStart = it)) })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Importance when overloaded (high = paused last)", color = Mute, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Btn("−") { MiniRepo.upsert(app.copy(priority = (app.priority - 1).coerceAtLeast(1))) }
                Text("${app.priority}", color = Fg, fontSize = 13.sp)
                Btn("+") { MiniRepo.upsert(app.copy(priority = (app.priority + 1).coerceAtMost(5))) }
            }
            Btn(if (confirmDel) "Tap again to delete" else "Delete app", Color(0xFF991B1B), Modifier.fillMaxWidth()) {
                if (confirmDel) { service.minis.stop(app.id); MiniRepo.remove(app.id); back() } else confirmDel = true
            }
        }
    }
}

@Composable
private fun Meter(label: String, value: Float, text: String, warn: Float, bad: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, color = Mute, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text(text, color = Fg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        val c = if (value >= bad) Color(0xFFEF4444) else if (value >= warn) Color(0xFFF59E0B) else Color(0xFF22C55E)
        Box(Modifier.fillMaxWidth().height(6.dp).background(Color(0xFF1E293B), RoundedCornerShape(3.dp))) {
            Box(Modifier.fillMaxWidth((value / 100f).coerceIn(0f, 1f)).fillMaxHeight().background(c, RoundedCornerShape(3.dp)))
        }
    }
}

@Composable
fun PerfTab(service: TouchOverlayService) {
    val s by service.perf.snap
    val auto by service.hub.autoShed
    val shed by service.hub.shed
    val thr by service.hub.throttle
    val apps by MiniRepo.apps
    val mods = remember(apps) { service.hub.modules() }
    val lvlColor = when (s.level) { 0 -> Color(0xFF22C55E); 1 -> Color(0xFFF59E0B); else -> Color(0xFFEF4444) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(lvlColor.copy(alpha = 0.18f)).border(1.dp, lvlColor, RoundedCornerShape(8.dp)).padding(8.dp)) {
            Text(when (s.level) { 0 -> "● Phone load: OK"; 1 -> "● Phone load: HIGH"; else -> "● OVERLOAD" }, color = lvlColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(if (s.reason.isEmpty()) "All readings normal." else s.reason, color = Fg, fontSize = 11.sp)
            if (thr > 1f) Text("Scanning slowed ×$thr to protect the phone", color = Mute, fontSize = 10.sp)
        }
        Meter("This app CPU", s.appCpu, "${s.appCpu.toInt()}%", 20f, 35f)
        Meter("Whole-phone CPU", s.sysCpu.coerceAtLeast(0f), if (s.sysCpu < 0) "n/a (Android blocks it)" else "${s.sysCpu.toInt()}%", 80f, 92f)
        Meter("GPU", s.gpu.coerceAtLeast(0f), if (s.gpu < 0) "n/a (not readable)" else "${s.gpu.toInt()}%", 75f, 92f)
        Meter("Memory used", 100f - s.memFreePct, "${(100f - s.memFreePct).toInt()}% (app ${s.appMemMb.toInt()} MB)", 85f, 92f)
        Meter("Battery temp", (s.tempC / 50f * 100f), "${s.tempC}°C  thermal ${s.thermal}", 82f, 88f)
        Meter("UI lag", (s.lagMs / 2f), "${s.lagMs} ms", 30f, 75f)
        Text("Battery ${s.battery}%", color = Mute, fontSize = 11.sp)

        val cpu = service.perf.cpuHist
        Canvas(Modifier.fillMaxWidth().height(48.dp).background(Color(0xFF0B0F17), RoundedCornerShape(6.dp))) {
            if (cpu.size > 1) {
                val max = 50f
                val step = size.width / 59f
                for (i in 1 until cpu.size) {
                    drawLine(Color(0xFF38BDF8), Offset((i - 1) * step, size.height * (1 - (cpu[i - 1] / max).coerceIn(0f, 1f))), Offset(i * step, size.height * (1 - (cpu[i] / max).coerceIn(0f, 1f))), 3f)
                }
            }
        }
        Text("App CPU history (last 60 s)", color = Mute, fontSize = 10.sp)

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Auto-pause least important when overloaded", color = Fg, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Switch(checked = auto, onCheckedChange = { service.hub.autoShed.value = it })
        }
        Text("Modules (turn on/off on demand)", color = Mute, fontSize = 11.sp)
        mods.forEach { m ->
            var on by remember(m.id, s.level, shed.size) { mutableStateOf(m.isOn()) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.name, color = Fg, fontSize = 12.sp)
                    Text(if (m.id in shed) "paused by governor" else "importance ${m.priority}", color = if (m.id in shed) Color(0xFFF59E0B) else Mute, fontSize = 10.sp)
                }
                Switch(checked = on, onCheckedChange = { on = it; m.setOn(it); service.hub.shed.value = service.hub.shed.value - m.id })
            }
        }
    }
}
