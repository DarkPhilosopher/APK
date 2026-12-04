package com.virtualtouch.studio.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

@Serializable
private data class ShapeVertex(val x: Float, val y: Float)

@Serializable
private data class DesignedButton(
    val id: String,
    val label: String = "Button",
    val x: Float = 0f,
    val y: Float = 0f,
    val widthDp: Float = 112f,
    val heightDp: Float = 48f,
    val rotation: Float = 0f,
    val cornerDp: Float = 12f,
    val borderDp: Float = 1f,
    val colorHex: String = "1E293B",
    val variable: String = "",
    val targetButtonId: String = "",
    val page: Int = 0,
    val kind: String = "BUTTON",
    val groupId: String = "",
    val layer: Int = 0,
    val vertices: List<ShapeVertex> = emptyList()
)

@Serializable
private data class DesignerDocument(val buttons: List<DesignedButton> = emptyList(), val pageCount: Int = 1)

/** A visual, on-device layout designer. It edits runtime layout data, not compiled APK Kotlin. */
class ButtonDesignerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { ButtonDesignerScreen(File(filesDir, "button_designer.json")) } }
    }
}

@Composable
private fun ButtonDesignerScreen(file: File) {
    val json = remember { Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true } }
    val initial = remember { runCatching { json.decodeFromString<DesignerDocument>(file.takeIf { it.exists() }?.readText().orEmpty()) }.getOrDefault(DesignerDocument()) }
    val buttons = remember { mutableStateListOf<DesignedButton>().apply { addAll(initial.buttons) } }
    val pressed = remember { mutableStateMapOf<String, Boolean>() }
    val variableValues = remember { mutableStateMapOf<String, Boolean>() }
    var selectedId by remember { mutableStateOf(buttons.firstOrNull()?.id) }
    var page by remember { mutableStateOf(0) }
    var pageCount by remember { mutableStateOf(initial.pageCount.coerceAtLeast(1)) }
    var mode by remember { mutableStateOf("MOVE") }
    var moveGroup by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Drag to position; use two fingers to move, pinch to resize, and rotate. Save stores the layout locally.") }
    var rotationStep by remember { mutableStateOf("15") }
    val selected = buttons.firstOrNull { it.id == selectedId }
    val pageButtons = buttons.filter { it.page == page }.sortedBy { it.layer }
    val selectedIndex = buttons.indexOfFirst { it.id == selectedId }
    val accent = Color(0xFF38BDF8)
    var canvasWidthPx by remember { mutableStateOf(1f) }
    var canvasHeightPx by remember { mutableStateOf(1f) }

    fun updateSelected(transform: (DesignedButton) -> DesignedButton) {
        val index = buttons.indexOfFirst { it.id == selectedId }
        if (index >= 0) buttons[index] = transform(buttons[index])
    }
    fun save() {
        runCatching { file.writeText(json.encodeToString(DesignerDocument(buttons.toList(), pageCount))) }
            .onSuccess { status = "Saved ${buttons.size} buttons to app storage." }
            .onFailure { status = "Save failed: ${it.message}" }
    }
    fun addButton() {
        val item = DesignedButton(id = "button-${UUID.randomUUID().toString().take(8)}", x = 20f, y = 20f, page = page)
        buttons.add(item)
        selectedId = item.id
        status = "Button spawned. Drag it into place, then edit its properties below."
    }

    val dens = LocalDensity.current.density
    fun changeLayer(transform: (Int, Int, Int) -> Int) {
        val lo = buttons.minOfOrNull { it.layer } ?: 0
        val hi = buttons.maxOfOrNull { it.layer } ?: 0
        updateSelected { it.copy(layer = transform(it.layer, lo, hi)) }
    }
    fun addPanel() {
        val id = "panel-${UUID.randomUUID().toString().take(8)}"
        val item = DesignedButton(id = id, label = "Panel", x = ((canvasWidthPx - 140f * dens) / 2f).coerceAtLeast(0f), y = 8f, widthDp = 140f, heightDp = 90f, cornerDp = 12f, colorHex = "334155", kind = "PANEL", layer = -1, page = page)
        buttons.add(item)
        selectedId = item.id
        mode = "ATTACH"
        status = "Panel spawned ungrouped at top center. In Attach mode, select a button then tap the panel to stick it on."
    }
    fun attachSelectedTo(targetId: String) {
        val target = buttons.firstOrNull { it.id == targetId } ?: return
        val group = target.groupId.ifBlank { "grp-${UUID.randomUUID().toString().take(6)}" }
        val si = buttons.indexOfFirst { it.id == selectedId }
        val ti = buttons.indexOfFirst { it.id == targetId }
        if (si < 0 || ti < 0) return
        buttons[ti] = buttons[ti].copy(groupId = group)
        buttons[si] = buttons[si].copy(groupId = group)
        status = "Attached ${buttons[si].id} to group of ${target.id}."
    }

    Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0F17)) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Visual Button Designer", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Positions are preview-canvas pixels; ratios are relative to its width and height.", color = Color(0xFF94A3B8), fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = ::addButton) { Text("+ Spawn at center") }
                Button(onClick = ::addPanel) { Text("+ Panel") }
                Button(onClick = ::save) { Text("Save") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("MOVE" to "Position", "SIZE" to "Size", "SHAPE" to "Shape", "ATTACH" to "Attach", "LAYER" to "Layer").forEach { (id, label) ->
                    Button(
                        onClick = { mode = id },
                        modifier = Modifier.weight(1f),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = if (mode == id) accent else Color(0xFF1E293B))
                    ) { Text(label, fontSize = 11.sp, color = if (mode == id) Color(0xFF0B0F17) else Color.White) }
                }
            }
            if (mode == "MOVE" || mode == "ATTACH") Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { moveGroup = !moveGroup }) { Text(if (moveGroup) "Moves: whole group" else "Moves: one part") }
                Button(onClick = { updateSelected { it.copy(groupId = "") }; status = "Selected button is now ungrouped." }, enabled = selected?.groupId?.isNotBlank() == true) { Text("Ungroup") }
            }
            if (mode == "LAYER") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                val enabled = selected != null
                Button(onClick = { changeLayer { _, lo, _ -> lo - 1 } }, enabled = enabled, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) { Text("Back", fontSize = 11.sp) }
                Button(onClick = { changeLayer { l, _, _ -> l - 1 } }, enabled = enabled, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) { Text("−1", fontSize = 11.sp) }
                Text("Layer ${selected?.layer ?: "-"}", color = Color.White, fontSize = 12.sp)
                Button(onClick = { changeLayer { l, _, _ -> l + 1 } }, enabled = enabled, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) { Text("+1", fontSize = 11.sp) }
                Button(onClick = { changeLayer { _, _, hi -> hi + 1 } }, enabled = enabled, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) { Text("Front", fontSize = 11.sp) }
            }
            Text(
                when (mode) {
                    "MOVE" -> "Position: drag with one finger; two fingers rotate."
                    "SIZE" -> "Size: pinch with two fingers on a button."
                    "SHAPE" -> "Shape: tap to add a point, drag dots to reshape the selected button or panel."
                    "LAYER" -> "Layer: select an item, then send it behind or bring it in front. Higher numbers are in front."
                    else -> "Attach: select a button, then tap another button/panel to join its group."
                },
                color = accent, fontSize = 11.sp
            )
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF111827)).border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp))) {
                val density = LocalDensity.current
                canvasWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                canvasHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                Canvas(Modifier.fillMaxSize()) {
                    val grid = 40.dp.toPx()
                    var gx = 0f
                    while (gx < size.width) { drawLine(Color(0xFF1E293B), Offset(gx, 0f), Offset(gx, size.height), 1f); gx += grid }
                    var gy = 0f
                    while (gy < size.height) { drawLine(Color(0xFF1E293B), Offset(0f, gy), Offset(size.width, gy), 1f); gy += grid }
                }
                pageButtons.forEach { item ->
                    val interaction = remember(item.id) { MutableInteractionSource() }
                    LaunchedEffect(interaction, item.id) {
                        interaction.interactions.collect { event ->
                            when (event) {
                                is PressInteraction.Press -> { pressed[item.id] = true; if (item.variable.isNotBlank()) variableValues[item.variable] = true }
                                is PressInteraction.Release, is PressInteraction.Cancel -> { pressed[item.id] = false; if (item.variable.isNotBlank()) variableValues[item.variable] = false }
                            }
                        }
                    }
                    val shape = if (item.vertices.size >= 3) GenericShape { size, _ ->
                        moveTo(item.vertices.first().x * size.width, item.vertices.first().y * size.height)
                        item.vertices.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) }
                        close()
                    } else RoundedCornerShape(item.cornerDp.dp)
                    Box(
                        Modifier.offset { IntOffset(item.x.roundToInt(), item.y.roundToInt()) }
                            .width(item.widthDp.dp).height(item.heightDp.dp)
                            .graphicsLayer { rotationZ = item.rotation }
                            .clip(shape)
                            .background(parseColor(item.colorHex))
                            .border(item.borderDp.dp, if (item.id == selectedId) accent else Color(0xFF94A3B8), shape)
                            .clickable(interactionSource = interaction, indication = null) {
                                if (mode == "ATTACH" && selectedId != null && selectedId != item.id) attachSelectedTo(item.id) else selectedId = item.id
                                val target = item.targetButtonId
                                if (target.isNotBlank()) pressed[target] = true
                                if (item.variable.isNotBlank()) variableValues[item.variable] = true
                            }
                            .pointerInput(item.id, rotationStep, canvasWidthPx, canvasHeightPx, mode, moveGroup) {
                                if (mode != "MOVE" && mode != "SIZE") return@pointerInput
                                detectTransformGestures { _, pan, zoom, rotation ->
                                    val index = buttons.indexOfFirst { it.id == item.id }
                                    if (index < 0) return@detectTransformGestures
                                    val current = buttons[index]
                                    if (mode == "SIZE") {
                                        buttons[index] = current.copy(
                                            widthDp = (current.widthDp * zoom).coerceIn(24f, 500f),
                                            heightDp = (current.heightDp * zoom).coerceIn(20f, 300f)
                                        )
                                    } else {
                                        val step = rotationStep.toFloatOrNull()?.coerceIn(1f, 180f) ?: 15f
                                        val snapped = ((current.rotation + rotation) / step).roundToInt() * step
                                        val members = if (moveGroup && current.groupId.isNotBlank()) buttons.indices.filter { buttons[it].groupId == current.groupId } else listOf(index)
                                        members.forEach { i ->
                                            val m = buttons[i]
                                            buttons[i] = m.copy(
                                                x = (m.x + pan.x).coerceIn(0f, (canvasWidthPx - size.width).coerceAtLeast(0f)),
                                                y = (m.y + pan.y).coerceIn(0f, (canvasHeightPx - size.height).coerceAtLeast(0f)),
                                                rotation = if (i == index) snapped else m.rotation
                                            )
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(item.label, color = Color.White, fontSize = 12.sp, maxLines = 2)
                    }
                }
                if (mode == "SHAPE" && selected != null) {
                    Canvas(
                        Modifier.fillMaxSize()
                            .pointerInput(selected.id) {
                                detectTapGestures { point ->
                                    val index = buttons.indexOfFirst { it.id == selected.id }
                                    if (index < 0) return@detectTapGestures
                                    val b = buttons[index]
                                    val w = b.widthDp.dp.toPx()
                                    val h = b.heightDp.dp.toPx()
                                    val nearExisting = b.vertices.any { v -> (Offset(b.x + v.x * w, b.y + v.y * h) - point).getDistance() < 24.dp.toPx() }
                                    if (!nearExisting) {
                                        val vx = ((point.x - b.x) / w).coerceIn(0f, 1f)
                                        val vy = ((point.y - b.y) / h).coerceIn(0f, 1f)
                                        buttons[index] = b.copy(vertices = b.vertices + ShapeVertex(vx, vy))
                                    }
                                }
                            }
                            .pointerInput(selected.id) {
                                var dragging = -1
                                detectDragGestures(
                                    onDragStart = { point ->
                                        val b = buttons.firstOrNull { it.id == selected.id } ?: return@detectDragGestures
                                        val w = b.widthDp.dp.toPx()
                                        val h = b.heightDp.dp.toPx()
                                        val nearest = b.vertices.withIndex().minByOrNull { (_, v) -> (Offset(b.x + v.x * w, b.y + v.y * h) - point).getDistance() }
                                        dragging = if (nearest != null && (Offset(b.x + nearest.value.x * w, b.y + nearest.value.y * h) - point).getDistance() < 32.dp.toPx()) nearest.index else -1
                                    },
                                    onDragEnd = { dragging = -1 },
                                    onDragCancel = { dragging = -1 }
                                ) { change, drag ->
                                    if (dragging < 0) return@detectDragGestures
                                    change.consume()
                                    val index = buttons.indexOfFirst { it.id == selected.id }
                                    if (index < 0) return@detectDragGestures
                                    val b = buttons[index]
                                    if (dragging >= b.vertices.size) return@detectDragGestures
                                    val v = b.vertices[dragging]
                                    val moved = ShapeVertex(
                                        (v.x + drag.x / b.widthDp.dp.toPx()).coerceIn(0f, 1f),
                                        (v.y + drag.y / b.heightDp.dp.toPx()).coerceIn(0f, 1f)
                                    )
                                    buttons[index] = b.copy(vertices = b.vertices.toMutableList().also { it[dragging] = moved })
                                }
                            }
                    ) {
                        val w = selected.widthDp.dp.toPx()
                        val h = selected.heightDp.dp.toPx()
                        val pts = selected.vertices.map { Offset(selected.x + it.x * w, selected.y + it.y * h) }
                        pts.zipWithNext().forEach { (a, b) -> drawLine(accent, a, b, 2.dp.toPx()) }
                        if (pts.size >= 3) drawLine(accent.copy(alpha = 0.5f), pts.last(), pts.first(), 2.dp.toPx())
                        pts.forEach { drawCircle(Color.White, 9.dp.toPx(), it); drawCircle(accent, 6.dp.toPx(), it) }
                    }
                }
                Text(
                    "Page ${page + 1} · ${canvasWidthPx.roundToInt()}×${canvasHeightPx.roundToInt()} px",
                    color = Color(0xFFCBD5E1), fontSize = 10.sp, modifier = Modifier.align(Alignment.TopStart).padding(5.dp)
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { page = (page - 1).coerceAtLeast(0) }, enabled = page > 0) { Text("← Previous") }
                Text("Page ${page + 1} / $pageCount", color = Color.White)
                Button(onClick = { page = (page + 1).coerceAtMost(pageCount - 1) }, enabled = page < pageCount - 1) { Text("Next →") }
                Button(onClick = { pageCount += 1; page = pageCount - 1 }) { Text("+ Page") }
            }
            Column(Modifier.fillMaxWidth().weight(0.82f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Button properties · ${selected?.id ?: "none selected"}", color = accent, fontWeight = FontWeight.Bold)
                if (selected != null) {
                    EditorField("Label", selected.label) { v -> updateSelected { it.copy(label = v) } }
                    EditorField("Identity (readable ID)", selected.id) { v -> updateSelected { it.copy(id = v) }; selectedId = v }
                    EditorField("X px / ratio ${ratio(selected.x, canvasWidthPx)}", selected.x.toString()) { v -> v.toFloatOrNull()?.let { updateSelected { b -> b.copy(x = it.coerceIn(0f, canvasWidthPx)) } } }
                    EditorField("Y px / ratio ${ratio(selected.y, canvasHeightPx)}", selected.y.toString()) { v -> v.toFloatOrNull()?.let { updateSelected { b -> b.copy(y = it.coerceIn(0f, canvasHeightPx)) } } }
                    EditorField("Rotation ${selected.rotation}° · increment", rotationStep) { rotationStep = it; it.toFloatOrNull()?.let { step -> updateSelected { b -> b.copy(rotation = (b.rotation / step.coerceAtLeast(1f)).roundToInt() * step.coerceAtLeast(1f)) } } }
                    EditorField("Layer number (higher = front)", selected.layer.toString()) { v -> v.toIntOrNull()?.let { n -> updateSelected { it.copy(layer = n.coerceIn(-99, 99)) } } }
                    EditorField("Width dp", selected.widthDp.toString()) { v -> v.toFloatOrNull()?.let { n -> updateSelected { it.copy(widthDp = n.coerceIn(24f, 500f)) } } }
                    EditorField("Height dp", selected.heightDp.toString()) { v -> v.toFloatOrNull()?.let { n -> updateSelected { it.copy(heightDp = n.coerceIn(20f, 300f)) } } }
                    EditorField("Corner radius dp (0 = sharp)", selected.cornerDp.toString()) { v -> v.toFloatOrNull()?.let { n -> updateSelected { it.copy(cornerDp = n.coerceIn(0f, 80f), vertices = if (n == 0f) it.vertices else emptyList()) } } }
                    EditorField("Border thickness dp", selected.borderDp.toString()) { v -> v.toFloatOrNull()?.let { n -> updateSelected { it.copy(borderDp = n.coerceIn(0f, 20f)) } } }
                    EditorField("RGB hex, e.g. 38BDF8", selected.colorHex) { v -> updateSelected { it.copy(colorHex = v.removePrefix("#").take(8)) } }
                    EditorField("Output variable", selected.variable) { v -> updateSelected { it.copy(variable = v) } }
                    EditorField("Target button ID", selected.targetButtonId) { v -> updateSelected { it.copy(targetButtonId = v) } }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { updateSelected { it.copy(vertices = it.vertices.dropLast(1)) } }, enabled = selected.vertices.isNotEmpty()) { Text("Undo vertex") }
                        Button(onClick = { updateSelected { it.copy(vertices = listOf(ShapeVertex(0f, 0f), ShapeVertex(1f, 0f), ShapeVertex(1f, 1f), ShapeVertex(0f, 1f))) }; mode = "SHAPE" }) { Text("Edit points") }
                        Button(onClick = { updateSelected { it.copy(vertices = emptyList()) } }) { Text("Reset shape") }
                        Button(onClick = { updateSelected { it.copy(page = page) } }) { Text("Stick to page") }
                        Button(onClick = { if (selectedIndex >= 0) buttons.removeAt(selectedIndex); selectedId = buttons.firstOrNull()?.id }) { Text("Delete") }
                    }
                }
                Text("Output states (1 = pressed/held, 0 = released)", color = Color.White, fontWeight = FontWeight.SemiBold)
                buttons.forEach { b -> Text("${b.id}=${if (pressed[b.id] == true) 1 else 0}  ${b.variable.ifBlank { "(no variable)" }}=${if (variableValues[b.variable] == true) 1 else 0}", color = Color(0xFFCBD5E1), fontSize = 11.sp) }
                Text(status, color = Color(0xFF94A3B8), fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun EditorField(label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = Color(0xFFCBD5E1), fontSize = 10.sp, modifier = Modifier.weight(1f))
        BasicTextField(value, onChange, singleLine = true, textStyle = TextStyle(color = Color.White, fontSize = 11.sp), modifier = Modifier.weight(1f).background(Color(0xFF1E293B), RoundedCornerShape(4.dp)).padding(6.dp))
    }
}

private fun parseColor(raw: String): Color {
    val value = raw.removePrefix("#").toLongOrNull(16) ?: 0xFF1E293B
    return Color(if (raw.length <= 6) (0xFF000000L or value) else value)
}

private fun ratio(value: Float, extent: Float): String = if (extent <= 0f) "0.000" else "%.3f".format(value / extent)
