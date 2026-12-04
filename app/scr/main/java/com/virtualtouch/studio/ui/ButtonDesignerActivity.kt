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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val MIN_DP = 40f

@Serializable
private data class ShapeVertex(val x: Float, val y: Float)

@Serializable
private data class BorderSpec(val thicknessDp: Float = 1f, val argb: Int = 0xFF94A3B8.toInt())

/** Positions are stored as canvas ratios so layouts survive different screen sizes. */
@Serializable
private data class DesignedButton(
    val id: String,
    val label: String = "Button",
    val xr: Float = 0.05f,
    val yr: Float = 0.05f,
    val widthDp: Float = 112f,
    val heightDp: Float = 48f,
    val rotation: Float = 0f,
    val cornerDp: Float = 12f,
    val fillArgb: Int = 0xFF1E293B.toInt(),
    val borders: List<BorderSpec> = listOf(BorderSpec()),
    val labelArgb: Int = 0xFFFFFFFF.toInt(),
    val variable: String = "",
    val targetButtonId: String = "",
    val page: Int = 0,
    val kind: String = "BUTTON",
    val groupId: String = "",
    val layer: Int = 0,
    val locked: Boolean = false,
    val vertices: List<ShapeVertex> = emptyList()
)

@Serializable
private data class DesignerDocument(val buttons: List<DesignedButton> = emptyList(), val pageCount: Int = 1)

private val DesignedButton.wDp: Float get() = widthDp.coerceAtLeast(MIN_DP)
private val DesignedButton.hDp: Float get() = heightDp.coerceAtLeast(MIN_DP)

private val TextDim = Color(0xFF94A3B8)
private val TextSoft = Color(0xFFCBD5E1)
private val PanelBg = Color(0xFF141B29)
private val Line = Color(0xFF334155)

/** A visual, on-device layout designer. It edits runtime layout data, not compiled APK Kotlin. */
class ButtonDesignerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { ButtonDesignerScreen(File(filesDir, "button_designer.json")) } }
    }
}

private fun rotateVec(v: Offset, deg: Float): Offset {
    val r = Math.toRadians(deg.toDouble())
    val c = cos(r).toFloat()
    val s = sin(r).toFloat()
    return Offset(v.x * c - v.y * s, v.x * s + v.y * c)
}

private fun vertexToCanvas(b: DesignedButton, v: ShapeVertex, w: Float, h: Float, cw: Float, ch: Float): Offset {
    val r = rotateVec(Offset(v.x * w - w / 2f, v.y * h - h / 2f), b.rotation)
    return Offset(b.xr * cw + w / 2f + r.x, b.yr * ch + h / 2f + r.y)
}

private fun fmt(v: Float): String =
    if (v == v.roundToInt().toFloat()) v.roundToInt().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')

@Composable
private fun ButtonDesignerScreen(file: File) {
    val json = remember { Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true } }
    val initial = remember {
        runCatching { json.decodeFromString<DesignerDocument>(file.takeIf { it.exists() }?.readText().orEmpty()) }
            .getOrDefault(DesignerDocument())
    }
    val clipboard = LocalClipboardManager.current
    val density = LocalDensity.current.density
    val accent = Color(0xFF38BDF8)

    val buttons = remember { mutableStateListOf<DesignedButton>().apply { addAll(initial.buttons) } }
    val pressed = remember { mutableStateMapOf<String, Boolean>() }
    val variableValues = remember { mutableStateMapOf<String, Boolean>() }
    var selectedId by remember { mutableStateOf<String?>(buttons.firstOrNull()?.id) }
    var selVertex by remember { mutableStateOf(-1) }
    var page by remember { mutableStateOf(0) }
    var pageCount by remember { mutableStateOf(initial.pageCount.coerceAtLeast(1)) }
    var mode by remember { mutableStateOf("MOVE") }
    var moveGroup by remember { mutableStateOf(true) }
    var fine by remember { mutableStateOf(false) }
    var sensitivity by remember { mutableStateOf(0.25f) }
    var snap by remember { mutableStateOf(false) }
    var step by remember { mutableStateOf(5f) }
    var rotStep by remember { mutableStateOf(15f) }
    var panelOpen by remember { mutableStateOf(true) }
    var openSections by remember { mutableStateOf(setOf("Geometry")) }
    var status by remember { mutableStateOf("Drag to move, pinch in Size mode, tap a mode to switch. Changes autosave.") }
    var canvasW by remember { mutableStateOf(1f) }
    var canvasH by remember { mutableStateOf(1f) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDeletePage by remember { mutableStateOf(false) }

    val undoStack = remember { mutableStateListOf<List<DesignedButton>>() }
    val redoStack = remember { mutableStateListOf<List<DesignedButton>>() }
    var lastCommitted by remember { mutableStateOf(initial.buttons) }

    val selected = buttons.firstOrNull { it.id == selectedId }
    val pageButtons = buttons.filter { it.page == page }.sortedBy { it.layer }

    fun writeFile(): Boolean =
        runCatching { file.writeText(json.encodeToString(DesignerDocument(buttons.toList(), pageCount))) }.isSuccess

    LaunchedEffect(Unit) {
        snapshotFlow { buttons.toList() to pageCount }.collectLatest { (current, _) ->
            delay(400)
            if (current != lastCommitted) {
                undoStack.add(lastCommitted)
                if (undoStack.size > 60) undoStack.removeAt(0)
                redoStack.clear()
                lastCommitted = current
            }
            writeFile()
        }
    }
    DisposableEffect(Unit) { onDispose { writeFile() } }
    LaunchedEffect(selectedId) { confirmDelete = false; selVertex = -1 }
    LaunchedEffect(page) { confirmDeletePage = false }

    fun restore(list: List<DesignedButton>) {
        buttons.clear()
        buttons.addAll(list)
        if (buttons.none { it.id == selectedId }) selectedId = null
    }
    fun undo() {
        val current = buttons.toList()
        if (current != lastCommitted) { restore(lastCommitted); return }
        if (undoStack.isEmpty()) return
        redoStack.add(lastCommitted)
        val prev = undoStack.removeAt(undoStack.lastIndex)
        lastCommitted = prev
        restore(prev)
    }
    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(lastCommitted)
        val next = redoStack.removeAt(redoStack.lastIndex)
        lastCommitted = next
        restore(next)
    }

    fun updateSelected(transform: (DesignedButton) -> DesignedButton) {
        val index = buttons.indexOfFirst { it.id == selectedId }
        if (index >= 0) buttons[index] = transform(buttons[index])
    }

    fun moveBy(index: Int, dxPx: Float, dyPx: Float) {
        val base = buttons.getOrNull(index) ?: return
        if (base.locked) return
        val members = if (moveGroup && base.groupId.isNotBlank()) {
            buttons.indices.filter { buttons[it].groupId == base.groupId && buttons[it].page == base.page }
        } else listOf(index)
        var loX = -Float.MAX_VALUE
        var hiX = Float.MAX_VALUE
        var loY = -Float.MAX_VALUE
        var hiY = Float.MAX_VALUE
        members.forEach { i ->
            val m = buttons[i]
            loX = max(loX, -m.xr)
            hiX = min(hiX, 1f - m.wDp * density / canvasW - m.xr)
            loY = max(loY, -m.yr)
            hiY = min(hiY, 1f - m.hDp * density / canvasH - m.yr)
        }
        val dx = if (loX <= hiX) (dxPx / canvasW).coerceIn(loX, hiX) else 0f
        val dy = if (loY <= hiY) (dyPx / canvasH).coerceIn(loY, hiY) else 0f
        members.forEach { i -> buttons[i] = buttons[i].copy(xr = buttons[i].xr + dx, yr = buttons[i].yr + dy) }
    }

    fun setRotation(index: Int, degrees: Float) {
        if (index in buttons.indices) buttons[index] = buttons[index].copy(rotation = degrees % 360f)
    }

    fun nudge(dx: Int, dy: Int) {
        val idx = buttons.indexOfFirst { it.id == selectedId }
        if (idx < 0) { status = "Select an item first."; return }
        val b = buttons[idx]
        if (b.locked) { status = "Item is locked."; return }
        when (mode) {
            "MOVE" -> moveBy(idx, dx * step, dy * step)
            "SIZE" -> buttons[idx] = b.copy(
                widthDp = (b.widthDp + dx * step).coerceIn(MIN_DP, 500f),
                heightDp = (b.heightDp - dy * step).coerceIn(MIN_DP, 400f)
            )
            "SHAPE" -> if (selVertex in b.vertices.indices) {
                val d = rotateVec(Offset(dx * step, dy * step), -b.rotation)
                val v = b.vertices[selVertex]
                val nv = ShapeVertex(
                    (v.x + d.x / (b.wDp * density)).coerceIn(0f, 1f),
                    (v.y + d.y / (b.hDp * density)).coerceIn(0f, 1f)
                )
                buttons[idx] = b.copy(vertices = b.vertices.toMutableList().also { it[selVertex] = nv })
            } else status = "Tap a shape point first."
        }
    }

    fun spawn(kind: String) {
        val isPanel = kind == "PANEL"
        val id = "${if (isPanel) "panel" else "button"}-${UUID.randomUUID().toString().take(6)}"
        val w = if (isPanel) 140f else 112f
        val h = if (isPanel) 90f else 48f
        val item = DesignedButton(
            id = id,
            label = if (isPanel) "Panel" else "Button",
            xr = (0.5f - w * density / canvasW / 2f).coerceAtLeast(0f),
            yr = if (isPanel) 8f / canvasH else (0.5f - h * density / canvasH / 2f).coerceAtLeast(0f),
            widthDp = w,
            heightDp = h,
            cornerDp = 12f,
            fillArgb = if (isPanel) 0xFF334155.toInt() else 0xFF1E293B.toInt(),
            kind = kind,
            layer = if (isPanel) -1 else 0,
            page = page
        )
        buttons.add(item)
        selectedId = item.id
        status = if (isPanel) "Panel spawned ungrouped at top center. Use Attach mode to stick buttons on it." else "Button spawned at center."
    }

    fun duplicateSelected() {
        val b = selected ?: return
        val copy = b.copy(id = "${b.kind.lowercase()}-${UUID.randomUUID().toString().take(6)}", xr = (b.xr + 0.03f).coerceAtMost(0.95f), yr = (b.yr + 0.03f).coerceAtMost(0.95f), groupId = "")
        buttons.add(copy)
        selectedId = copy.id
        status = "Duplicated."
    }

    fun rename(old: String, new: String) {
        val n = new.trim()
        when {
            n.isEmpty() -> status = "ID can't be empty."
            n == old -> Unit
            buttons.any { it.id == n } -> status = "ID '$n' is already used."
            else -> {
                buttons.indices.forEach { i ->
                    val b = buttons[i]
                    buttons[i] = b.copy(id = if (b.id == old) n else b.id, targetButtonId = if (b.targetButtonId == old) n else b.targetButtonId)
                }
                selectedId = n
                status = "Renamed to $n."
            }
        }
    }

    fun deletePage() {
        if (pageCount <= 1) return
        val removed = page
        buttons.removeAll { it.page == removed }
        buttons.indices.forEach { i -> if (buttons[i].page > removed) buttons[i] = buttons[i].copy(page = buttons[i].page - 1) }
        pageCount -= 1
        page = page.coerceAtMost(pageCount - 1)
        selectedId = null
        confirmDeletePage = false
    }

    fun attachSelectedTo(targetId: String) {
        val ti = buttons.indexOfFirst { it.id == targetId }
        val si = buttons.indexOfFirst { it.id == selectedId }
        if (ti < 0 || si < 0) return
        val group = buttons[ti].groupId.ifBlank { "grp-${UUID.randomUUID().toString().take(6)}" }
        buttons[ti] = buttons[ti].copy(groupId = group)
        buttons[si] = buttons[si].copy(groupId = group)
        status = "Attached ${buttons[si].id} to ${buttons[ti].id}."
    }

    fun changeLayer(transform: (Int, Int, Int) -> Int) {
        val lo = buttons.minOfOrNull { it.layer } ?: 0
        val hi = buttons.maxOfOrNull { it.layer } ?: 0
        updateSelected { it.copy(layer = transform(it.layer, lo, hi)) }
    }

    fun exportJson() {
        clipboard.setText(AnnotatedString(json.encodeToString(DesignerDocument(buttons.toList(), pageCount))))
        status = "Layout JSON copied to clipboard."
    }
    fun importJson() {
        val text = clipboard.getText()?.text
        val doc = text?.let { runCatching { json.decodeFromString<DesignerDocument>(it) }.getOrNull() }
        if (doc == null) {
            status = "Clipboard doesn't contain designer JSON."
        } else {
            buttons.clear()
            buttons.addAll(doc.buttons)
            pageCount = doc.pageCount.coerceAtLeast(1)
            page = 0
            selectedId = null
            status = "Imported ${doc.buttons.size} items."
        }
    }

    fun toggleSection(name: String) { openSections = if (name in openSections) openSections - name else openSections + name }

    Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0F17)) {
        Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Designer", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Chip("Undo", enabled = undoStack.isNotEmpty() || buttons.toList() != lastCommitted) { undo() }
                Chip("Redo", enabled = redoStack.isNotEmpty()) { redo() }
                Chip("Save") { status = if (writeFile()) "Saved ${buttons.size} items." else "Save failed." }
                Chip("Export") { exportJson() }
                Chip("Import") { importJson() }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Chip("+ Button", Modifier.weight(1f)) { spawn("BUTTON") }
                Chip("+ Panel", Modifier.weight(1f)) { spawn("PANEL") }
                Chip("Duplicate", Modifier.weight(1f), enabled = selected != null) { duplicateSelected() }
                Chip(if (confirmDelete) "Sure?" else "Delete", Modifier.weight(1f), selected = confirmDelete, enabled = selected != null) {
                    if (confirmDelete) {
                        buttons.removeAll { it.id == selectedId }
                        selectedId = null
                        confirmDelete = false
                    } else confirmDelete = true
                }
                Chip(if (panelOpen) "Hide ▼" else "Show ▲", Modifier.weight(1f)) { panelOpen = !panelOpen }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf("MOVE" to "Position", "SIZE" to "Size", "SHAPE" to "Shape", "ATTACH" to "Attach", "LAYER" to "Layer", "PREVIEW" to "Preview").forEach { (id, label) ->
                    Chip(label, Modifier.weight(1f), selected = mode == id) { mode = id }
                }
            }
            if (mode == "MOVE" || mode == "SIZE" || mode == "SHAPE") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Step", color = TextSoft, fontSize = 11.sp)
                    NumberField("", step, Modifier.width(56.dp)) { step = it.coerceAtLeast(0.01f) }
                    listOf(0.5f, 1f, 5f, 10f, 25f).forEach { v -> Chip(fmt(v), selected = step == v) { step = v } }
                    if (mode == "MOVE") {
                        Text("Rot", color = TextSoft, fontSize = 11.sp)
                        NumberField("", rotStep, Modifier.width(44.dp)) { rotStep = it.coerceAtLeast(0.1f) }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Chip("◀") { nudge(-1, 0) }
                    Chip("▲") { nudge(0, -1) }
                    Chip("▼") { nudge(0, 1) }
                    Chip("▶") { nudge(1, 0) }
                    if (mode == "MOVE") {
                        Chip("⟲") { updateSelected { it.copy(rotation = (it.rotation - rotStep) % 360f) } }
                        Chip("⟳") { updateSelected { it.copy(rotation = (it.rotation + rotStep) % 360f) } }
                    }
                    Chip(if (fine) "Fine ON" else "Fine OFF", selected = fine) { fine = !fine }
                    Chip(if (snap) "Snap ON" else "Snap OFF", selected = snap) { snap = !snap }
                }
                if (fine) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Sensitivity", color = TextSoft, fontSize = 11.sp)
                    Slider(value = sensitivity, onValueChange = { sensitivity = it }, valueRange = 0.02f..1f, modifier = Modifier.weight(1f))
                    NumberField("", sensitivity, Modifier.width(56.dp)) { sensitivity = it.coerceIn(0.01f, 1f) }
                }
            }
            if (mode == "MOVE" || mode == "ATTACH") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Chip(if (moveGroup) "Moves: whole group" else "Moves: one part", Modifier.weight(1f), selected = moveGroup) { moveGroup = !moveGroup }
                Chip("Ungroup", Modifier.weight(1f), enabled = selected?.groupId?.isNotBlank() == true) {
                    updateSelected { it.copy(groupId = "") }
                    status = "Selected item is now ungrouped."
                }
            }
            if (mode == "LAYER") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                val enabled = selected != null
                Chip("Back", enabled = enabled) { changeLayer { _, lo, _ -> lo - 1 } }
                Chip("−1", enabled = enabled) { changeLayer { l, _, _ -> l - 1 } }
                Text("Layer ${selected?.layer ?: "-"}", color = Color.White, fontSize = 12.sp)
                Chip("+1", enabled = enabled) { changeLayer { l, _, _ -> l + 1 } }
                Chip("Front", enabled = enabled) { changeLayer { _, _, hi -> hi + 1 } }
            }
            Text(
                when (mode) {
                    "MOVE" -> "Position: drag (one finger), rotate (two fingers), or use the arrows."
                    "SIZE" -> "Size: pinch on an item, or use arrows (▶ wider, ▲ taller)."
                    "SHAPE" -> "Shape: tap to add a point, drag dots, or nudge the selected dot."
                    "LAYER" -> "Layer: higher numbers sit in front."
                    "PREVIEW" -> "Preview: hold buttons to see output states; editing is off."
                    else -> "Attach: select an item, then tap another item/panel to join its group."
                },
                color = accent, fontSize = 10.sp
            )

            BoxWithConstraints(
                Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF111827)).border(1.dp, Line, RoundedCornerShape(8.dp))
            ) {
                val wPx = maxWidth.value * density
                val hPx = maxHeight.value * density
                SideEffect {
                    canvasW = wPx.coerceAtLeast(1f)
                    canvasH = hPx.coerceAtLeast(1f)
                }
                Canvas(Modifier.fillMaxSize()) {
                    val grid = if (step >= 8f) step else 40.dp.toPx()
                    var gx = 0f
                    while (gx < size.width) { drawLine(Color(0xFF1E293B), Offset(gx, 0f), Offset(gx, size.height), 1f); gx += grid }
                    var gy = 0f
                    while (gy < size.height) { drawLine(Color(0xFF1E293B), Offset(0f, gy), Offset(size.width, gy), 1f); gy += grid }
                }
                pageButtons.forEach { item ->
                    val interaction = remember(item.id) { MutableInteractionSource() }
                    LaunchedEffect(interaction, item.id, item.variable, item.targetButtonId) {
                        interaction.interactions.collect { event ->
                            val down = event is PressInteraction.Press
                            val up = event is PressInteraction.Release || event is PressInteraction.Cancel
                            if (down || up) {
                                pressed[item.id] = down
                                if (item.variable.isNotBlank()) variableValues[item.variable] = down
                                if (item.targetButtonId.isNotBlank()) pressed[item.targetButtonId] = down
                            }
                        }
                    }
                    val shape: Shape = if (item.vertices.size >= 3) GenericShape { size, _ ->
                        moveTo(item.vertices.first().x * size.width, item.vertices.first().y * size.height)
                        item.vertices.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) }
                        close()
                    } else RoundedCornerShape(item.cornerDp.dp)
                    val isSelected = item.id == selectedId && mode != "PREVIEW"

                    var m: Modifier = Modifier
                        .offset { IntOffset((item.xr * canvasW).roundToInt(), (item.yr * canvasH).roundToInt()) }
                        .width(item.wDp.dp)
                        .height(item.hDp.dp)
                        .graphicsLayer { rotationZ = item.rotation }
                        .drawWithContent {
                            drawContent()
                            if (isSelected) drawRect(accent, style = Stroke(2.dp.toPx()))
                        }
                        .clickable(interactionSource = interaction, indication = null) {
                            if (mode == "PREVIEW") return@clickable
                            if (mode == "ATTACH" && selectedId != null && selectedId != item.id) attachSelectedTo(item.id) else selectedId = item.id
                        }
                        .pointerInput(item.id, mode, moveGroup, snap, step, rotStep, fine, sensitivity, canvasW, canvasH) {
                            if (mode != "MOVE" && mode != "SIZE") return@pointerInput
                            var accX = 0f
                            var accY = 0f
                            var accR = 0f
                            detectTransformGestures { _, pan, zoom, rotation ->
                                val idx = buttons.indexOfFirst { it.id == item.id }
                                if (idx < 0 || buttons[idx].locked) return@detectTransformGestures
                                selectedId = item.id
                                val k = if (fine) sensitivity else 1f
                                val cur = buttons[idx]
                                if (mode == "SIZE") {
                                    val z = 1f + (zoom - 1f) * k
                                    buttons[idx] = cur.copy(
                                        widthDp = (cur.widthDp * z).coerceIn(MIN_DP, 500f),
                                        heightDp = (cur.heightDp * z).coerceIn(MIN_DP, 400f)
                                    )
                                } else {
                                    // Pan is reported in the rotated layer's frame; convert it back to canvas space.
                                    val world = rotateVec(pan * k, cur.rotation)
                                    if (snap && step > 0f) {
                                        accX += world.x
                                        accY += world.y
                                        val nx = (accX / step).toInt()
                                        val ny = (accY / step).toInt()
                                        if (nx != 0 || ny != 0) {
                                            moveBy(idx, nx * step, ny * step)
                                            accX -= nx * step
                                            accY -= ny * step
                                        }
                                    } else moveBy(idx, world.x, world.y)
                                    if (rotation != 0f) {
                                        if (snap && rotStep > 0f) {
                                            accR += rotation * k
                                            val n = (accR / rotStep).toInt()
                                            if (n != 0) {
                                                accR -= n * rotStep
                                                setRotation(idx, buttons[idx].rotation + n * rotStep)
                                            }
                                        } else setRotation(idx, buttons[idx].rotation + rotation * k)
                                    }
                                }
                            }
                        }
                        .clip(shape)
                        .background(Color(item.fillArgb))
                    item.borders.forEach { b ->
                        if (b.thicknessDp > 0f) m = m.border(b.thicknessDp.dp, Color(b.argb), shape).padding(b.thicknessDp.dp)
                    }
                    Box(m, contentAlignment = Alignment.Center) {
                        Text(item.label, color = Color(item.labelArgb), fontSize = 12.sp, maxLines = 2, textAlign = TextAlign.Center)
                    }
                }

                if (mode == "SHAPE" && selected != null && selected.page == page) {
                    val b = selected
                    Canvas(
                        Modifier.fillMaxSize()
                            .pointerInput(b.id, canvasW, canvasH) {
                                detectTapGestures { point ->
                                    val cur = buttons.firstOrNull { it.id == b.id } ?: return@detectTapGestures
                                    if (cur.locked) return@detectTapGestures
                                    val w = cur.wDp * density
                                    val h = cur.hDp * density
                                    val pts = cur.vertices.map { vertexToCanvas(cur, it, w, h, canvasW, canvasH) }
                                    val near = pts.withIndex().minByOrNull { (_, p) -> (p - point).getDistance() }
                                    if (near != null && (near.value - point).getDistance() < 24.dp.toPx()) {
                                        selVertex = near.index
                                    } else {
                                        val d = rotateVec(Offset(point.x - (cur.xr * canvasW + w / 2f), point.y - (cur.yr * canvasH + h / 2f)), -cur.rotation)
                                        val nv = ShapeVertex(((d.x + w / 2f) / w).coerceIn(0f, 1f), ((d.y + h / 2f) / h).coerceIn(0f, 1f))
                                        val idx = buttons.indexOfFirst { it.id == cur.id }
                                        buttons[idx] = cur.copy(vertices = cur.vertices + nv)
                                        selVertex = cur.vertices.size
                                    }
                                }
                            }
                            .pointerInput(b.id, fine, sensitivity, canvasW, canvasH) {
                                var dragging = -1
                                detectDragGestures(
                                    onDragStart = { point ->
                                        val cur = buttons.firstOrNull { it.id == b.id } ?: return@detectDragGestures
                                        val w = cur.wDp * density
                                        val h = cur.hDp * density
                                        val pts = cur.vertices.map { vertexToCanvas(cur, it, w, h, canvasW, canvasH) }
                                        val near = pts.withIndex().minByOrNull { (_, p) -> (p - point).getDistance() }
                                        dragging = if (near != null && (near.value - point).getDistance() < 32.dp.toPx()) near.index else -1
                                        if (dragging >= 0) selVertex = dragging
                                    },
                                    onDragEnd = { dragging = -1 },
                                    onDragCancel = { dragging = -1 }
                                ) { change, drag ->
                                    if (dragging < 0) return@detectDragGestures
                                    change.consume()
                                    val index = buttons.indexOfFirst { it.id == b.id }
                                    if (index < 0 || buttons[index].locked) return@detectDragGestures
                                    val cur = buttons[index]
                                    if (dragging >= cur.vertices.size) return@detectDragGestures
                                    val k = if (fine) sensitivity else 1f
                                    val d = rotateVec(drag * k, -cur.rotation)
                                    val v = cur.vertices[dragging]
                                    val moved = ShapeVertex(
                                        (v.x + d.x / (cur.wDp * density)).coerceIn(0f, 1f),
                                        (v.y + d.y / (cur.hDp * density)).coerceIn(0f, 1f)
                                    )
                                    buttons[index] = cur.copy(vertices = cur.vertices.toMutableList().also { it[dragging] = moved })
                                }
                            }
                    ) {
                        val w = b.wDp * density
                        val h = b.hDp * density
                        val pts = b.vertices.map { vertexToCanvas(b, it, w, h, canvasW, canvasH) }
                        pts.zipWithNext().forEach { (p, q) -> drawLine(accent, p, q, 2.dp.toPx()) }
                        if (pts.size >= 3) drawLine(accent.copy(alpha = 0.5f), pts.last(), pts.first(), 2.dp.toPx())
                        pts.forEachIndexed { i, p ->
                            val active = i == selVertex
                            drawCircle(Color.White, (if (active) 11 else 9).dp.toPx(), p)
                            drawCircle(if (active) Color(0xFFF59E0B) else accent, (if (active) 8 else 6).dp.toPx(), p)
                        }
                    }
                }
                Text(
                    "Page ${page + 1} · ${canvasW.roundToInt()}×${canvasH.roundToInt()} px",
                    color = TextSoft, fontSize = 10.sp, modifier = Modifier.align(Alignment.TopStart).padding(5.dp)
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Chip("← Prev", enabled = page > 0) { page = (page - 1).coerceAtLeast(0) }
                Text("Page ${page + 1} / $pageCount", color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                Chip("Next →", enabled = page < pageCount - 1) { page = (page + 1).coerceAtMost(pageCount - 1) }
                Chip("+ Page") { pageCount += 1; page = pageCount - 1 }
                Chip(if (confirmDeletePage) "Sure?" else "Del page", selected = confirmDeletePage, enabled = pageCount > 1) {
                    if (confirmDeletePage) deletePage() else confirmDeletePage = true
                }
            }

            if (panelOpen) Column(
                Modifier.fillMaxWidth().weight(0.9f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("Properties · ${selected?.id ?: "none selected"}", color = accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                if (selected != null) {
                    Section("Geometry", "Geometry" in openSections, { toggleSection("Geometry") }) {
                        EditorField("Label", selected.label) { v -> updateSelected { it.copy(label = v) } }
                        var renameText by remember(selected.id) { mutableStateOf(selected.id) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            EditorField("ID", renameText, Modifier.weight(1f)) { renameText = it }
                            Chip("Rename", enabled = renameText.trim() != selected.id) { rename(selected.id, renameText) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NumberField("X px · ${"%.3f".format(selected.xr)}", selected.xr * canvasW, Modifier.weight(1f)) { v -> updateSelected { it.copy(xr = (v / canvasW).coerceIn(0f, 1f)) } }
                            NumberField("Y px · ${"%.3f".format(selected.yr)}", selected.yr * canvasH, Modifier.weight(1f)) { v -> updateSelected { it.copy(yr = (v / canvasH).coerceIn(0f, 1f)) } }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NumberField("Width dp", selected.widthDp, Modifier.weight(1f)) { v -> updateSelected { it.copy(widthDp = v.coerceIn(MIN_DP, 500f)) } }
                            NumberField("Height dp", selected.heightDp, Modifier.weight(1f)) { v -> updateSelected { it.copy(heightDp = v.coerceIn(MIN_DP, 400f)) } }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NumberField("Rotation °", selected.rotation, Modifier.weight(1f)) { v -> updateSelected { it.copy(rotation = v % 360f) } }
                            NumberField("Corner dp", selected.cornerDp, Modifier.weight(1f)) { v -> updateSelected { it.copy(cornerDp = v.coerceIn(0f, 200f)) } }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            NumberField("Layer", selected.layer.toFloat(), Modifier.weight(1f), decimals = false) { v -> updateSelected { it.copy(layer = v.roundToInt().coerceIn(-99, 99)) } }
                            NumberField("Page (1-$pageCount)", (selected.page + 1).toFloat(), Modifier.weight(1f), decimals = false) { v ->
                                updateSelected { it.copy(page = (v.roundToInt() - 1).coerceIn(0, pageCount - 1)) }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip(if (selected.locked) "🔒 Locked" else "Unlocked", selected = selected.locked) { updateSelected { it.copy(locked = !it.locked) } }
                            Text(if (selected.groupId.isBlank()) "Ungrouped" else "Group ${selected.groupId}", color = TextDim, fontSize = 10.sp)
                        }
                    }
                    Section("Fill & label colour", "Fill" in openSections, { toggleSection("Fill") }) {
                        ColorEditor("Inner fill", selected.fillArgb) { c -> updateSelected { it.copy(fillArgb = c) } }
                        ColorEditor("Label colour", selected.labelArgb) { c -> updateSelected { it.copy(labelArgb = c) } }
                    }
                    Section("Borders (${selected.borders.size})", "Borders" in openSections, { toggleSection("Borders") }) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Amount", color = TextSoft, fontSize = 11.sp)
                            Chip("−", enabled = selected.borders.isNotEmpty()) { updateSelected { it.copy(borders = it.borders.dropLast(1)) } }
                            Text("${selected.borders.size}", color = Color.White, fontSize = 12.sp)
                            Chip("+", enabled = selected.borders.size < 6) { updateSelected { it.copy(borders = it.borders + BorderSpec()) } }
                            Text("Outermost first", color = TextDim, fontSize = 10.sp)
                        }
                        selected.borders.forEachIndexed { i, border ->
                            Column(Modifier.fillMaxWidth().border(1.dp, Line, RoundedCornerShape(6.dp)).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                NumberField("Border ${i + 1} thickness dp", border.thicknessDp) { v ->
                                    updateSelected { s -> s.copy(borders = s.borders.toMutableList().also { it[i] = border.copy(thicknessDp = v.coerceIn(0f, 40f)) }) }
                                }
                                ColorEditor("Border ${i + 1} colour", border.argb) { c ->
                                    updateSelected { s -> s.copy(borders = s.borders.toMutableList().also { it[i] = border.copy(argb = c) }) }
                                }
                            }
                        }
                    }
                    Section("Shape & behaviour", "Behaviour" in openSections, { toggleSection("Behaviour") }) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip("Edit points") {
                                if (selected.vertices.isEmpty()) updateSelected { it.copy(vertices = listOf(ShapeVertex(0f, 0f), ShapeVertex(1f, 0f), ShapeVertex(1f, 1f), ShapeVertex(0f, 1f))) }
                                mode = "SHAPE"
                            }
                            Chip("Undo point", enabled = selected.vertices.isNotEmpty()) { updateSelected { it.copy(vertices = it.vertices.dropLast(1)) } }
                            Chip("Delete point", enabled = selVertex in selected.vertices.indices) {
                                updateSelected { it.copy(vertices = it.vertices.filterIndexed { i, _ -> i != selVertex }) }
                                selVertex = -1
                            }
                            Chip("Reset shape") { updateSelected { it.copy(vertices = emptyList()) } }
                        }
                        EditorField("Output variable", selected.variable) { v -> updateSelected { it.copy(variable = v) } }
                        EditorField("Target button ID", selected.targetButtonId) { v -> updateSelected { it.copy(targetButtonId = v) } }
                    }
                }
                Section("Output states", "States" in openSections, { toggleSection("States") }) {
                    Text("1 = pressed/held, 0 = released", color = TextDim, fontSize = 10.sp)
                    buttons.forEach { b ->
                        Text(
                            "${b.id}=${if (pressed[b.id] == true) 1 else 0}  ${b.variable.ifBlank { "(no variable)" }}=${if (variableValues[b.variable] == true) 1 else 0}",
                            color = TextSoft, fontSize = 11.sp
                        )
                    }
                }
            }
            Text(status, color = TextDim, fontSize = 10.sp)
        }
    }
}

@Composable
private fun Section(title: String, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(PanelBg, RoundedCornerShape(8.dp)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            (if (open) "▼ " else "▶ ") + title,
            color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().clickable { onToggle() }
        )
        if (open) content()
    }
}

@Composable
private fun Chip(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) Color(0xFF38BDF8) else Color(0xFF1E293B))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (selected) Color(0xFF0B0F17) else Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun NumberField(label: String, value: Float, modifier: Modifier = Modifier, decimals: Boolean = true, onValue: (Float) -> Unit) {
    var text by remember { mutableStateOf(fmt(value)) }
    LaunchedEffect(value) { if (text.toFloatOrNull() != value) text = fmt(value) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (label.isNotBlank()) Text(label, color = TextSoft, fontSize = 10.sp, maxLines = 1)
        BasicTextField(
            value = text,
            onValueChange = { t ->
                text = t
                t.toFloatOrNull()?.let(onValue)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number),
            textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier.fillMaxWidth().background(Color(0xFF1E293B), RoundedCornerShape(4.dp)).padding(6.dp)
        )
    }
}

@Composable
private fun EditorField(label: String, value: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = TextSoft, fontSize = 10.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier.fillMaxWidth().background(Color(0xFF1E293B), RoundedCornerShape(4.dp)).padding(6.dp)
        )
    }
}

@Composable
private fun ColorEditor(title: String, argb: Int, onChange: (Int) -> Unit) {
    val a = (argb ushr 24) and 0xFF
    val r = (argb shr 16) and 0xFF
    val g = (argb shr 8) and 0xFF
    val b = argb and 0xFF
    fun pack(na: Int, nr: Int, ng: Int, nb: Int): Int = (na shl 24) or (nr shl 16) or (ng shl 8) or nb
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(4.dp)).background(Color(argb)).border(1.dp, Color.White, RoundedCornerShape(4.dp)))
            Text(title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            HexField(argb, Modifier.width(110.dp), onChange)
        }
        ChannelRow("R", r) { onChange(pack(a, it, g, b)) }
        ChannelRow("G", g) { onChange(pack(a, r, it, b)) }
        ChannelRow("B", b) { onChange(pack(a, r, g, it)) }
        ChannelRow("A", a) { onChange(pack(it, r, g, b)) }
    }
}

@Composable
private fun ChannelRow(label: String, value: Int, onValue: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextSoft, fontSize = 11.sp, modifier = Modifier.width(12.dp))
        Slider(value = value.toFloat(), onValueChange = { onValue(it.roundToInt().coerceIn(0, 255)) }, valueRange = 0f..255f, modifier = Modifier.weight(1f))
        NumberField("", value.toFloat(), Modifier.width(54.dp), decimals = false) { onValue(it.roundToInt().coerceIn(0, 255)) }
    }
}

@Composable
private fun HexField(argb: Int, modifier: Modifier = Modifier, onChange: (Int) -> Unit) {
    var text by remember { mutableStateOf("%08X".format(argb)) }
    LaunchedEffect(argb) {
        val parsed = parseArgb(text)
        if (parsed != argb) text = "%08X".format(argb)
    }
    BasicTextField(
        value = text,
        onValueChange = { t ->
            val clean = t.removePrefix("#").take(8).uppercase()
            text = clean
            parseArgb(clean)?.let(onChange)
        },
        singleLine = true,
        textStyle = TextStyle(color = Color.White, fontSize = 11.sp),
        cursorBrush = SolidColor(Color.White),
        modifier = modifier.background(Color(0xFF1E293B), RoundedCornerShape(4.dp)).padding(6.dp)
    )
}

/** Accepts AARRGGBB or RRGGBB (opaque). */
private fun parseArgb(raw: String): Int? {
    val clean = raw.removePrefix("#")
    val value = clean.toLongOrNull(16) ?: return null
    return when (clean.length) {
        6 -> (0xFF000000L or value).toInt()
        8 -> value.toInt()
        else -> null
    }
}
