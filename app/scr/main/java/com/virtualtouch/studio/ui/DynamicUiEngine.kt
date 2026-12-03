package com.virtualtouch.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.virtualtouch.studio.model.LiveAppConfig
import com.virtualtouch.studio.model.OcrAutoTapRule
import com.virtualtouch.studio.model.StudioSettings
import com.virtualtouch.studio.model.UiWidgetNode

data class CompileOutcome(val config: LiveAppConfig?, val errors: List<String>)

object DynamicUiEngine {
    val DEFAULT_LIVE_CODE = """
        # LIVE APP & GUI CODE
        TITLE Virtual Touch OCR
        BUBBLE OCR Touch
        ACCENT #38BDF8
        PANEL_SIZE 92% 54%
        RULE Collect | 1500 | contains
        RULE Claim | 1500 | contains
        RULE Continue | 2000 | contains
        TEXT Live OCR & Auto-Touch Controls | 13 | bold | #F8FAFC
        ROW_START
          SWITCH Bounding Boxes | TOGGLE_BOXES | #22C55E
          SWITCH Auto-Tap Match | TOGGLE_AUTOTAP | #38BDF8
        ROW_END
        ROW_START
          BUTTON Scan Screen Now | SCAN_ONCE | #0284C7
          BUTTON Tap Center (50%,50%) | TAP_XY 50% 50% | #1E293B
        ROW_END
        ROW_START
          BUTTON Swipe Up | SWIPE_UP | #1E293B
          BUTTON Clear Logs | CLEAR_LOGS | #334155
        ROW_END
    """.trimIndent()

    fun compile(source: String): CompileOutcome {
        var title = "Virtual Touch OCR"
        var bubble = "OCR Touch"
        var accent = 0xFF38BDF8L
        var widthPct = 0.92f
        var heightPct = 0.54f
        val rules = mutableListOf<OcrAutoTapRule>()
        val root = mutableListOf<UiWidgetNode>()
        var row: MutableList<UiWidgetNode>? = null
        val errors = mutableListOf<String>()

        source.lines().forEachIndexed { index, raw ->
            val lineNo = index + 1
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val tokens = line.split(Regex("\\s+"))
            val command = tokens[0].uppercase()
            fun emit(node: UiWidgetNode) {
                val active = row
                if (active == null) root += node else active += node.copy(weight = 1f)
            }
            when (command) {
                "TITLE" -> line.removePrefix(tokens[0]).trim().also { if (it.isEmpty()) errors += "Line $lineNo: TITLE needs text" else title = it }
                "BUBBLE" -> line.removePrefix(tokens[0]).trim().also { if (it.isEmpty()) errors += "Line $lineNo: BUBBLE needs text" else bubble = it }
                "ACCENT" -> parseHexColor(tokens.getOrNull(1)).let { if (it == null) errors += "Line $lineNo: ACCENT expects #RRGGBB" else accent = it }
                "PANEL_SIZE" -> {
                    val w = tokens.getOrNull(1)?.removeSuffix("%")?.toFloatOrNull()
                    val h = tokens.getOrNull(2)?.removeSuffix("%")?.toFloatOrNull()
                    if (w == null || h == null) errors += "Line $lineNo: PANEL_SIZE expects <width%> <height%>"
                    else { widthPct = (w / 100f).coerceIn(0.55f, 0.98f); heightPct = (h / 100f).coerceIn(0.30f, 0.88f) }
                }
                "RULE" -> {
                    val parts = line.removePrefix(tokens[0]).split("|").map(String::trim)
                    val match = parts.getOrNull(0).orEmpty()
                    if (match.isEmpty()) errors += "Line $lineNo: RULE expects RULE <text> | <cooldownMs> | <contains|exact>"
                    else rules += OcrAutoTapRule("rule-$lineNo", match, parts.getOrNull(2)?.equals("exact", true) == true, true, (parts.getOrNull(1)?.toLongOrNull() ?: 1500L).coerceAtLeast(200L))
                }
                "ROW_START" -> if (row != null) errors += "Line $lineNo: Nested ROW_START is not supported" else row = mutableListOf()
                "ROW_END" -> {
                    val children = row
                    if (children == null) errors += "Line $lineNo: ROW_END without matching ROW_START"
                    else { root += UiWidgetNode("row-$lineNo", "ROW", children = children.toList()); row = null }
                }
                "TEXT" -> {
                    val p = line.removePrefix(tokens[0]).split("|").map(String::trim)
                    emit(UiWidgetNode("txt-$lineNo", "TEXT", p.getOrNull(0).orEmpty(), fontSizeSp = (p.getOrNull(1)?.toIntOrNull() ?: 12).coerceIn(9, 24), bold = p.getOrNull(2)?.equals("bold", true) == true, textHex = parseHexColor(p.getOrNull(3)) ?: 0xFFF8FAFC))
                }
                "BUTTON" -> {
                    val p = line.removePrefix(tokens[0]).split("|").map(String::trim)
                    val label = p.getOrNull(0).orEmpty()
                    val action = p.getOrNull(1).orEmpty()
                    if (label.isEmpty() || action.isEmpty()) errors += "Line $lineNo: BUTTON expects BUTTON <Label> | <ACTION> | [#Color]"
                    else {
                        val a = action.split(Regex("\\s+"))
                        emit(UiWidgetNode("btn-$lineNo", "BUTTON", label, action = a[0].uppercase(), arg1 = a.getOrNull(1).orEmpty(), arg2 = a.getOrNull(2).orEmpty(), bgHex = parseHexColor(p.getOrNull(2)) ?: 0xFF1E293B))
                    }
                }
                "SWITCH" -> {
                    val p = line.removePrefix(tokens[0]).split("|").map(String::trim)
                    val label = p.getOrNull(0).orEmpty()
                    val action = p.getOrNull(1).orEmpty().uppercase()
                    if (label.isEmpty() || action.isEmpty()) errors += "Line $lineNo: SWITCH expects SWITCH <Label> | <TOGGLE_BOXES|TOGGLE_AUTOTAP|TOGGLE_OCR> | [#Color]"
                    else emit(UiWidgetNode("sw-$lineNo", "SWITCH", label, action = action, accentHex = parseHexColor(p.getOrNull(2)) ?: accent))
                }
                else -> errors += "Line $lineNo: Unknown GUI directive '$command'"
            }
        }
        if (row != null) errors += "Unclosed ROW_START (missing ROW_END)"
        if (errors.isNotEmpty()) return CompileOutcome(null, errors)
        return CompileOutcome(LiveAppConfig(title, bubble, accent, widthPct, heightPct, rules, root), emptyList())
    }

    private fun parseHexColor(token: String?): Long? {
        if (token.isNullOrBlank()) return null
        val clean = token.trim().removePrefix("#")
        val value = clean.toLongOrNull(16) ?: return null
        return when (clean.length) { 6 -> 0xFF000000L or value; 8 -> value; else -> null }
    }
}

@Composable
fun RenderDynamicWidgets(nodes: List<UiWidgetNode>, settings: StudioSettings, onAction: (String, String, String) -> Unit) {
    val pageSize = 2
    val pages = nodes.chunked(pageSize).ifEmpty { listOf(emptyList()) }
    var page by remember(nodes) { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    val current = page.coerceIn(0, pages.lastIndex)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        pages[current].forEach { DynamicNodeItem(it, settings, onAction = onAction) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Box {
                Text("Page ${current + 1} / ${pages.size} ▾", color = Color(0xFFCBD5E1), fontSize = 11.sp, modifier = Modifier.clickable { menuOpen = true }.padding(6.dp))
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    pages.indices.forEach { index -> DropdownMenuItem(text = { Text("Page ${index + 1}") }, onClick = { page = index; menuOpen = false }) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("← Previous", color = if (current > 0) Color.White else Color.Gray, modifier = Modifier.clickable(enabled = current > 0) { page = (current - 1).coerceAtLeast(0) }.padding(6.dp))
                Text("Next →", color = if (current < pages.lastIndex) Color.White else Color.Gray, modifier = Modifier.clickable(enabled = current < pages.lastIndex) { page = (current + 1).coerceAtMost(pages.lastIndex) }.padding(6.dp))
            }
        }
    }
}

@Composable
private fun DynamicNodeItem(node: UiWidgetNode, settings: StudioSettings, modifier: Modifier = Modifier, onAction: (String, String, String) -> Unit) {
    when (node.type) {
        "ROW" -> Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            node.children.forEach { child -> DynamicNodeItem(child, settings, if (child.weight > 0f) Modifier.weight(child.weight) else Modifier, onAction) }
        }
        "TEXT" -> Text(node.text, color = Color(node.textHex), fontSize = node.fontSizeSp.sp, fontWeight = if (node.bold) FontWeight.Bold else FontWeight.Normal, modifier = modifier)
        "BUTTON" -> Box(modifier.clip(RoundedCornerShape(8.dp)).background(Color(node.bgHex)).border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp)).clickable { onAction(node.action, node.arg1, node.arg2) }.padding(horizontal = 6.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(node.text, color = Color(node.textHex), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.SansSerif, maxLines = 2)
        }
        "SWITCH" -> {
            val checked = when (node.action) { "TOGGLE_BOXES" -> settings.showBoundingBoxes; "TOGGLE_AUTOTAP" -> settings.autoTapEnabled; "TOGGLE_OCR" -> settings.ocrEnabled; else -> false }
            Row(modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B0F17)).border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(node.text, color = Color(node.textHex), fontSize = 9.sp, modifier = Modifier.weight(1f))
                Switch(checked = checked, onCheckedChange = { onAction(node.action, it.toString(), "") })
            }
        }
    }
}
