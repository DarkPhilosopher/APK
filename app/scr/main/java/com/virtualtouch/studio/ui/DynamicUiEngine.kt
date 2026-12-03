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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

data class CompileOutcome(
    val config: LiveAppConfig?,
    val errors: List<String>
)

/**
 * Compiles human-editable GUI + OCR code into a live widget tree.
 * Pressing "Save" immediately updates Compose state and rebuilds the GUI on screen.
 */
object DynamicUiEngine {

    val DEFAULT_LIVE_CODE = """
        # LIVE APP & GUI CODE (Edit on your phone & press Save to rebuild GUI immediately)
        TITLE Virtual Touch OCR
        BUBBLE OCR Touch
        ACCENT #38BDF8
        PANEL_SIZE 92% 54%

        # Auto-Tap OCR Rules: RULE <MatchText> | <CooldownMs> | <exact|contains>
        RULE Collect | 1500 | contains
        RULE Claim | 1500 | contains
        RULE Continue | 2000 | contains

        # Live GUI Layout Definition (Add, reorder, or restyle rows/buttons/switches)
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
        val rootWidgets = mutableListOf<UiWidgetNode>()
        var activeRowChildren: MutableList<UiWidgetNode>? = null
        val errors = mutableListOf<String>()

        source.lines().forEachIndexed { idx, raw ->
            val lineNum = idx + 1
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed

            val tokens = line.split(Regex("\\s+"))
            val cmd = tokens[0].uppercase()

            fun emitWidget(node: UiWidgetNode) {
                val rowList = activeRowChildren
                if (rowList != null) rowList += node.copy(weight = 1f)
                else rootWidgets += node
            }

            when (cmd) {
                "TITLE" -> {
                    val v = line.removePrefix(tokens[0]).trim()
                    if (v.isEmpty()) errors += "Line $lineNum: TITLE needs text"
                    else title = v
                }
                "BUBBLE" -> {
                    val v = line.removePrefix(tokens[0]).trim()
                    if (v.isEmpty()) errors += "Line $lineNum: BUBBLE needs text"
                    else bubble = v
                }
                "ACCENT" -> {
                    val hex = parseHexColor(tokens.getOrNull(1))
                    if (hex == null) errors += "Line $lineNum: ACCENT expects #RRGGBB"
                    else accent = hex
                }
                "PANEL_SIZE" -> {
                    val w = tokens.getOrNull(1)?.removeSuffix("%")?.toFloatOrNull()
                    val h = tokens.getOrNull(2)?.removeSuffix("%")?.toFloatOrNull()
                    if (w == null || h == null) {
                        errors += "Line $lineNum: PANEL_SIZE expects <width%> <height%>"
                    } else {
                        widthPct = (w / 100f).coerceIn(0.55f, 0.98f)
                        heightPct = (h / 100f).coerceIn(0.30f, 0.88f)
                    }
                }
                "RULE" -> {
                    val parts = line.removePrefix(tokens[0]).split("|").map { it.trim() }
                    val matchText = parts.getOrNull(0).orEmpty()
                    val cd = parts.getOrNull(1)?.toLongOrNull() ?: 1500L
                    val exact = parts.getOrNull(2)?.equals("exact", ignoreCase = true) == true
                    if (matchText.isEmpty()) {
                        errors += "Line $lineNum: RULE expects RULE <text> | <cooldownMs> | <contains|exact>"
                    } else {
                        rules += OcrAutoTapRule(
                            id = "rule-$lineNum",
                            matchText = matchText,
                            exactMatch = exact,
                            enabled = true,
                            cooldownMs = cd.coerceAtLeast(200L)
                        )
                    }
                }
                "ROW_START" -> {
                    if (activeRowChildren != null) {
                        errors += "Line $lineNum: Nested ROW_START is not supported"
                    } else {
                        activeRowChildren = mutableListOf()
                    }
                }
                "ROW_END" -> {
                    val children = activeRowChildren
                    if (children == null) {
                        errors += "Line $lineNum: ROW_END without matching ROW_START"
                    } else {
                        rootWidgets += UiWidgetNode(
                            id = "row-$lineNum",
                            type = "ROW",
                            children = children.toList()
                        )
                        activeRowChildren = null
                    }
                }
                "TEXT" -> {
                    val parts = line.removePrefix(tokens[0]).split("|").map { it.trim() }
                    val content = parts.getOrNull(0).orEmpty()
                    val size = parts.getOrNull(1)?.toIntOrNull() ?: 12
                    val isBold = parts.getOrNull(2)?.equals("bold", ignoreCase = true) == true
                    val color = parseHexColor(parts.getOrNull(3)) ?: 0xFFF8FAFC
                    emitWidget(
                        UiWidgetNode(
                            id = "txt-$lineNum",
                            type = "TEXT",
                            text = content,
                            fontSizeSp = size.coerceIn(9, 24),
                            bold = isBold,
                            textHex = color
                        )
                    )
                }
                "BUTTON" -> {
                    val parts = line.removePrefix(tokens[0]).split("|").map { it.trim() }
                    val label = parts.getOrNull(0).orEmpty()
                    val actionSpec = parts.getOrNull(1).orEmpty()
                    val bg = parseHexColor(parts.getOrNull(2)) ?: 0xFF1E293B
                    if (label.isEmpty() || actionSpec.isEmpty()) {
                        errors += "Line $lineNum: BUTTON expects BUTTON <Label> | <ACTION> | [#Color]"
                    } else {
                        val actTokens = actionSpec.split(Regex("\\s+"))
                        emitWidget(
                            UiWidgetNode(
                                id = "btn-$lineNum",
                                type = "BUTTON",
                                text = label,
                                action = actTokens[0].uppercase(),
                                arg1 = actTokens.getOrNull(1).orEmpty(),
                                arg2 = actTokens.getOrNull(2).orEmpty(),
                                bgHex = bg
                            )
                        )
                    }
                }
                "SWITCH" -> {
                    val parts = line.removePrefix(tokens[0]).split("|").map { it.trim() }
                    val label = parts.getOrNull(0).orEmpty()
                    val actionName = parts.getOrNull(1).orEmpty().uppercase()
                    val acc = parseHexColor(parts.getOrNull(2)) ?: accent
                    if (label.isEmpty() || actionName.isEmpty()) {
                        errors += "Line $lineNum: SWITCH expects SWITCH <Label> | <TOGGLE_BOXES|TOGGLE_AUTOTAP|TOGGLE_OCR> | [#Color]"
                    } else {
                        emitWidget(
                            UiWidgetNode(
                                id = "sw-$lineNum",
                                type = "SWITCH",
                                text = label,
                                action = actionName,
                                accentHex = acc
                            )
                        )
                    }
                }
                else -> errors += "Line $lineNum: Unknown GUI directive '$cmd'"
            }
        }

        if (activeRowChildren != null) {
            errors += "Unclosed ROW_START (missing ROW_END)"
        }

        if (errors.isNotEmpty()) {
            return CompileOutcome(null, errors)
        }

        return CompileOutcome(
            config = LiveAppConfig(
                appTitle = title,
                bubbleLabel = bubble,
                accentHex = accent,
                panelWidthPercent = widthPct,
                panelHeightPercent = heightPct,
                rules = rules,
                customWidgets = rootWidgets
            ),
            errors = emptyList()
        )
    }

    private fun parseHexColor(token: String?): Long? {
        if (token.isNullOrBlank()) return null
        val clean = token.trim().removePrefix("#")
        val value = clean.toLongOrNull(16) ?: return null
        return when (clean.length) {
            6 -> 0xFF000000L or value
            8 -> value
            else -> null
        }
    }
}

@Composable
fun RenderDynamicWidgets(
    nodes: List<UiWidgetNode>,
    settings: StudioSettings,
    onAction: (action: String, arg1: String, arg2: String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        nodes.forEach { node ->
            DynamicNodeItem(node = node, settings = settings, onAction = onAction)
        }
    }
}

@Composable
private fun DynamicNodeItem(
    node: UiWidgetNode,
    settings: StudioSettings,
    modifier: Modifier = Modifier,
    onAction: (action: String, arg1: String, arg2: String) -> Unit
) {
    when (node.type) {
        "ROW" -> {
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                node.children.forEach { child ->
                    DynamicNodeItem(
                        node = child,
                        settings = settings,
                        modifier = if (child.weight > 0f) Modifier.weight(child.weight) else Modifier,
                        onAction = onAction
                    )
                }
            }
        }
        "TEXT" -> {
            Text(
                text = node.text,
                color = Color(node.textHex),
                fontSize = node.fontSizeSp.sp,
                fontWeight = if (node.bold) FontWeight.Bold else FontWeight.Normal,
                modifier = modifier
            )
        }
        "BUTTON" -> {
            Box(
                modifier = modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(node.bgHex))
                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp))
                    .clickable { onAction(node.action, node.arg1, node.arg2) }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = node.text,
                    color = Color(node.textHex),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.SansSerif
                )
            }
        }
        "SWITCH" -> {
            val checked = when (node.action) {
                "TOGGLE_BOXES" -> settings.showBoundingBoxes
                "TOGGLE_AUTOTAP" -> settings.autoTapEnabled
                "TOGGLE_OCR" -> settings.ocrEnabled
                else -> false
            }
            Row(
                modifier = modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0B0F17))
                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = node.text,
                    color = Color(node.textHex),
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = checked,
                    onCheckedChange = { onAction(node.action, it.toString(), "") }
                )
            }
        }
    }
}
