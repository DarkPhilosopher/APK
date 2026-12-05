package com.virtualtouch.studio.service

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.virtualtouch.studio.model.MacroRepo
import com.virtualtouch.studio.model.MacroStep
import com.virtualtouch.studio.model.OcrDetectedBox
import com.virtualtouch.studio.model.VisionAnchor
import com.virtualtouch.studio.vision.FrameData
import com.virtualtouch.studio.vision.MacroMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Watches the screen for recognised targets, records exact touches, picks regions and runs scripts. */
class MacroController(private val service: TouchOverlayService) {

    val watching = mutableStateOf(false)
    val recording = mutableStateOf(false)
    val scriptRunning = mutableStateOf(false)
    val currentAppOnly = mutableStateOf(false)
    val status = mutableStateOf("Idle")
    val highlights = mutableStateOf<List<OcrDetectedBox>>(emptyList())

    private val main = Handler(Looper.getMainLooper())
    private val lastFire = ConcurrentHashMap<String, Long>()
    private val fires = ConcurrentHashMap<String, Int>()
    private val acting = AtomicBoolean(false)
    @Volatile private var orderIdx = 0
    @Volatile private var scopePkg: String? = null
    private var scriptJob: Job? = null
    private var pickerView: View? = null
    private var recordView: RecordLayerView? = null
    private var recordParams: WindowManager.LayoutParams? = null
    private var picking = false

    val wantsFrames: Boolean get() = watching.value || recording.value || scriptRunning.value || picking

    private fun overlayType() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    // ---------- gestures ----------

    private suspend fun press(x: Float, y: Float, ms: Long): Boolean = suspendCancellableCoroutine { c ->
        val a = VirtualTouchAccessibilityService.instance
        if (a == null) c.resume(false) else a.dispatchTap(x, y, ms) { if (c.isActive) c.resume(it) }
    }

    private suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean = suspendCancellableCoroutine { c ->
        val a = VirtualTouchAccessibilityService.instance
        if (a == null) c.resume(false) else a.dispatchSwipe(x1, y1, x2, y2, ms) { if (c.isActive) c.resume(it) }
    }

    private suspend fun perform(step: MacroStep, x: Float, y: Float) {
        val sx = x + step.offsetX
        val sy = y + step.offsetY
        val (sw, sh, _) = service.metrics()
        val d = 0.3f * min(sw, sh)
        when (step.action.uppercase()) {
            "PRESS", "TAP" -> press(sx, sy, step.holdMs)
            "LONG_PRESS" -> press(sx, sy, max(step.holdMs, 700L))
            "SWIPE" -> swipe(sx, sy, sx + step.swipeDx, sy + step.swipeDy, max(step.holdMs, 40L))
            "SWIPE_UP" -> swipe(sx, sy, sx, sy - d, 280L)
            "SWIPE_DOWN" -> swipe(sx, sy, sx, sy + d, 280L)
            "SWIPE_LEFT" -> swipe(sx, sy, sx - d, sy, 280L)
            "SWIPE_RIGHT" -> swipe(sx, sy, sx + d, sy, 280L)
        }
    }

    private fun flash(boxes: List<OcrDetectedBox>) {
        highlights.value = boxes
        main.postDelayed({ if (highlights.value === boxes) highlights.value = emptyList() }, 2200L)
    }

    // ---------- watcher ----------

    fun startWatch() {
        if (watching.value) return
        if (MacroRepo.project.value.steps.none { it.enabled }) { status.value = "No enabled steps to watch"; return }
        scopePkg = if (currentAppOnly.value) VirtualTouchAccessibilityService.foregroundPackage.value else null
        orderIdx = 0
        lastFire.clear(); fires.clear()
        watching.value = true
        service.ocrEngineRef().frameListener = { onFrame(it) }
        status.value = "Watching ${scopePkg ?: "whole screen"}"
        service.log("Watch started (${scopePkg ?: "fullscreen"}).")
    }

    fun stopWatch() {
        watching.value = false
        service.ocrEngineRef().frameListener = null
        status.value = "Idle"
        service.log("Watch stopped.")
    }

    private fun onFrame(bitmap: Bitmap) {
        if (!watching.value || acting.get()) return
        val pkg = scopePkg
        if (pkg != null && VirtualTouchAccessibilityService.foregroundPackage.value != pkg) return
        val proj = MacroRepo.project.value
        val steps = proj.steps.filter { it.enabled }
        if (steps.isEmpty()) return
        val frame = FrameData(bitmap)
        val ocr = service.detectedBoxes.value
        val active = if (proj.ordered) listOfNotNull(steps.getOrNull(orderIdx % steps.size)) else steps
        val now = System.currentTimeMillis()
        for (st in active) {
            if (now - (lastFire[st.id] ?: 0L) < st.cooldownMs) continue
            if (st.maxFires > 0 && (fires[st.id] ?: 0) >= st.maxFires) continue
            val m = MacroMatcher.evaluate(st, frame, ocr) ?: continue
            lastFire[st.id] = now
            fires[st.id] = (fires[st.id] ?: 0) + 1
            acting.set(true)
            main.post { onMatched(m, proj.ordered, proj.loop, steps.size) }
            break
        }
    }

    private fun onMatched(m: MacroMatcher.Match, ordered: Boolean, loop: Boolean, count: Int) {
        flash(listOf(OcrDetectedBox("▶ ${m.step.name} ${(m.score * 100).toInt()}%", m.box.left.toFloat(), m.box.top.toFloat(), m.box.right.toFloat(), m.box.bottom.toFloat(), "hl")))
        service.log("MATCH '${m.step.name}' ${(m.score * 100).toInt()}% -> ${m.step.action} at (${m.x.toInt()}, ${m.y.toInt()})")
        service.lifecycleScope.launch {
            try { perform(m.step, m.x, m.y) } finally { delay(150); acting.set(false) }
        }
        if (ordered) {
            orderIdx++
            if (orderIdx >= count && !loop) { stopWatch(); status.value = "Sequence finished" }
        }
    }

    fun testStep(step: MacroStep) {
        val bmp = service.ocrEngineRef().lastFrame
        if (bmp == null) { status.value = "No screen frame yet. Start overlay capture first."; return }
        service.lifecycleScope.launch {
            val m = withContext(Dispatchers.Default) { MacroMatcher.evaluate(step, FrameData(bmp), service.detectedBoxes.value) }
            if (m == null) status.value = "'${step.name}' NOT found"
            else {
                status.value = "'${step.name}' found ${(m.score * 100).toInt()}% at (${m.x.toInt()}, ${m.y.toInt()})"
                flash(listOf(OcrDetectedBox("✔ ${step.name}", m.box.left.toFloat(), m.box.top.toFloat(), m.box.right.toFloat(), m.box.bottom.toFloat(), "hl")))
            }
        }
    }

    // ---------- scripts ----------

    fun findNow(target: String): MacroMatcher.Match? {
        val bmp = service.ocrEngineRef().lastFrame ?: return null
        val frame = FrameData(bmp)
        val ocr = service.detectedBoxes.value
        val step = MacroRepo.project.value.steps.firstOrNull { it.name.equals(target, true) }
            ?: MacroStep(id = "adhoc", name = target, text = target)
        return MacroMatcher.evaluate(step, frame, ocr)
    }

    private suspend fun locate(target: String): MacroMatcher.Match? = withContext(Dispatchers.Default) { findNow(target) }

    fun runScript(src: String) {
        val (ops, errors) = ScriptParser.parse(src)
        if (errors.isNotEmpty()) { status.value = errors.first(); return }
        if (ops.isEmpty()) { status.value = "Script is empty"; return }
        stopScript()
        val (sw, sh, _) = service.metrics()
        val runner = ScriptRunner(sw, sh, { service.log(it) }, ::press, ::swipe, ::locate)
        scriptRunning.value = true
        status.value = "Script running"
        scriptJob = service.lifecycleScope.launch {
            try { runner.run(ops); status.value = "Script finished" }
            catch (e: kotlinx.coroutines.CancellationException) { status.value = "Script stopped"; throw e }
            catch (e: Exception) { status.value = "Script error: ${e.message}" }
            finally { scriptRunning.value = false }
        }
    }

    fun stopScript() { scriptJob?.cancel(); scriptJob = null; scriptRunning.value = false }

    // ---------- step creation ----------

    fun createStepFromRect(
        frame: Bitmap, rect: Rect, name: String, action: String = "PRESS", holdMs: Long = 70L,
        swipeDx: Float = 0f, swipeDy: Float = 0f, tapX: Float? = null, tapY: Float? = null
    ) {
        val l = rect.left.coerceIn(0, frame.width - 8)
        val t = rect.top.coerceIn(0, frame.height - 8)
        val r = rect.right.coerceIn(l + 8, frame.width)
        val b = rect.bottom.coerceIn(t + 8, frame.height)
        val crop = Bitmap.createBitmap(frame, l, t, r - l, b - t)
        val file = MacroRepo.saveImage(crop)
        val cx = (l + r) / 2f
        val cy = (t + b) / 2f
        service.ocrEngineRef().recognize(frame) { boxes ->
            val inside = boxes.filter { it.centerX in l.toFloat()..r.toFloat() && it.centerY in t.toFloat()..b.toFloat() }
            val near = boxes.filter { it !in inside && it.text.length >= 3 && hypot(it.centerX - cx, it.centerY - cy) <= 450f }
                .sortedBy { hypot(it.centerX - cx, it.centerY - cy) }.take(2)
            val anchors = near.mapIndexed { i, o ->
                val d = hypot(o.centerX - cx, o.centerY - cy)
                VisionAnchor("a${System.currentTimeMillis()}_$i", text = o.text, dx = o.centerX - cx, dy = o.centerY - cy, maxDistPx = d * 1.4f + 120f)
            }
            val step = MacroStep(
                id = "s${System.currentTimeMillis()}", name = name, imageFile = file,
                text = inside.joinToString(" ") { it.text }.take(40), action = action, holdMs = holdMs,
                swipeDx = swipeDx, swipeDy = swipeDy, srcX = cx, srcY = cy,
                offsetX = if (tapX != null) tapX - cx else 0f, offsetY = if (tapY != null) tapY - cy else 0f,
                anchors = anchors
            )
            main.post { MacroRepo.add(step); status.value = "Saved '$name' (${anchors.size} context hints)"; service.log("Saved step '$name'") }
        }
    }

    private fun nextName(prefix: String) = "$prefix ${MacroRepo.project.value.steps.size + 1}"

    // ---------- region picker ----------

    fun beginPick() {
        if (picking) return
        picking = true
        status.value = "Hiding overlay to freeze the screen..."
        service.setOverlaysVisible(false)
        val started = System.currentTimeMillis()
        fun waitFrame() {
            val eng = service.ocrEngineRef()
            val f = eng.lastFrame
            if (f != null && eng.lastFrameTime > started + 150 || System.currentTimeMillis() - started > 2500) {
                if (f == null) { picking = false; service.setOverlaysVisible(true); status.value = "No frame captured. Is overlay capture running?"; return }
                showPicker(f)
            } else main.postDelayed({ waitFrame() }, 120L)
        }
        main.postDelayed({ waitFrame() }, 400L)
    }

    private fun closePicker() {
        pickerView?.let { runCatching { service.windowManagerRef().removeView(it) } }
        pickerView = null
        picking = false
        service.setOverlaysVisible(true)
    }

    private fun showPicker(frame: Bitmap) {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.OPAQUE
        )
        val selected = MacroRepo.selected()
        val view = service.createComposeView().apply {
            setContent {
                PickerScreen(frame, selected != null) { action, rect ->
                    closePicker()
                    if (rect != null) applyPick(frame, action, rect)
                }
            }
        }
        pickerView = view
        service.windowManagerRef().addView(view, params)
        status.value = "Drag a rectangle on the frozen screen"
    }

    private fun applyPick(frame: Bitmap, action: String, rect: Rect) {
        when (action) {
            "NEW" -> createStepFromRect(frame, rect, nextName("Target"))
            "CONTEXT" -> {
                val st = MacroRepo.selected() ?: return
                val crop = Bitmap.createBitmap(frame, rect.left, rect.top, rect.width(), rect.height())
                val dx = rect.exactCenterX() - st.srcX
                val dy = rect.exactCenterY() - st.srcY
                val a = VisionAnchor("a${System.currentTimeMillis()}", imageFile = MacroRepo.saveImage(crop), dx = dx, dy = dy, maxDistPx = max(250f, hypot(dx, dy) * 1.4f + 120f))
                MacroRepo.update(st.id) { it.copy(anchors = it.anchors + a) }
                status.value = "Context image added to '${st.name}'"
            }
            "AREA" -> {
                val st = MacroRepo.selected() ?: return
                MacroRepo.update(st.id) { it.copy(regionL = rect.left / frame.width.toFloat(), regionT = rect.top / frame.height.toFloat(), regionR = rect.right / frame.width.toFloat(), regionB = rect.bottom / frame.height.toFloat()) }
                status.value = "Search area set for '${st.name}'"
            }
        }
    }

    // ---------- exact touch recorder ----------

    fun startRecording() {
        if (recording.value) return
        service.setOverlaysVisible(false)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        val v = RecordLayerView(service, { stopRecording() }) { g -> onRecorded(g) }
        recordView = v
        recordParams = params
        service.windowManagerRef().addView(v, params)
        recording.value = true
        status.value = "Recording: your presses are captured with exact timing and replayed"
        service.log("Recording started.")
    }

    fun stopRecording() {
        recordView?.let { runCatching { service.windowManagerRef().removeView(it) } }
        recordView = null
        recording.value = false
        service.setOverlaysVisible(true)
        status.value = "Recording stopped"
        service.log("Recording stopped.")
    }

    private fun onRecorded(g: RecordedGesture) {
        val isSwipe = hypot(g.x2 - g.x1, g.y2 - g.y1) > 24f
        val line = buildString {
            if (g.gapMs >= 100) append("WAIT ${(g.gapMs / 10) * 10}ms\n")
            if (isSwipe) append("SWIPE ${g.x1.toInt()} ${g.y1.toInt()} ${g.x2.toInt()} ${g.y2.toInt()} ${g.durMs}ms")
            else append("HOLD ${g.x1.toInt()} ${g.y1.toInt()} ${g.durMs}ms")
        }
        val p = MacroRepo.project.value
        MacroRepo.setProject(p.copy(script = (if (p.script.isBlank()) "" else p.script.trimEnd() + "\n") + line))
        service.log("REC ${if (isSwipe) "swipe" else "press"} ${g.durMs}ms @ (${g.x1.toInt()},${g.y1.toInt()})")

        service.ocrEngineRef().lastFrame?.let { f ->
            val half = 80
            val rect = Rect(g.x1.toInt() - half, g.y1.toInt() - half, g.x1.toInt() + half, g.y1.toInt() + half)
            if (isSwipe) createStepFromRect(f, rect, nextName("Swipe"), "SWIPE", g.durMs, g.x2 - g.x1, g.y2 - g.y1, g.x1, g.y1)
            else createStepFromRect(f, rect, nextName(if (g.durMs >= 400) "Hold" else "Press"), "PRESS", g.durMs, tapX = g.x1, tapY = g.y1)
        }

        service.lifecycleScope.launch {
            val lp = recordParams
            val v = recordView
            if (lp != null && v != null) {
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                runCatching { service.windowManagerRef().updateViewLayout(v, lp) }
            }
            if (isSwipe) swipe(g.x1, g.y1, g.x2, g.y2, g.durMs) else press(g.x1, g.y1, g.durMs)
            if (lp != null && v != null && recordView === v) {
                lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                runCatching { service.windowManagerRef().updateViewLayout(v, lp) }
            }
        }
    }

    fun shutdown() {
        stopScript()
        if (recording.value) stopRecording()
        closePicker()
        service.ocrEngineRef().frameListener = null
    }
}

data class RecordedGesture(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val durMs: Long, val gapMs: Long)

/** Transparent full-screen layer: measures exact press/hold/swipe timing, then hands the gesture back. */
class RecordLayerView(
    context: android.content.Context,
    private val onStop: () -> Unit,
    private val onGesture: (RecordedGesture) -> Unit
) : View(context) {
    private val d = resources.displayMetrics.density
    private val border = Paint().apply { color = AColor.argb(220, 239, 68, 68); style = Paint.Style.STROKE; strokeWidth = 4f * d }
    private val btn = Paint().apply { color = AColor.argb(230, 239, 68, 68) }
    private val txt = Paint().apply { color = AColor.WHITE; textSize = 13f * d; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
    private val stopRect = RectF()
    private var downX = 0f; private var downY = 0f; private var downT = 0L
    private var lastX = 0f; private var lastY = 0f
    private var lastUpT = 0L
    private var tracking = false

    override fun onDraw(canvas: AndroidCanvas) {
        canvas.drawRect(2f * d, 2f * d, width - 2f * d, height - 2f * d, border)
        stopRect.set(width - 110f * d, 28f * d, width - 12f * d, 68f * d)
        canvas.drawRoundRect(stopRect, 8f * d, 8f * d, btn)
        canvas.drawText("■ STOP REC", stopRect.centerX(), stopRect.centerY() + 5f * d, txt)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (stopRect.contains(e.x, e.y)) { onStop(); return true }
                tracking = true
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; downT = e.eventTime
            }
            MotionEvent.ACTION_MOVE -> if (tracking) { lastX = e.x; lastY = e.y }
            MotionEvent.ACTION_POINTER_DOWN -> tracking = false
            MotionEvent.ACTION_CANCEL -> tracking = false
            MotionEvent.ACTION_UP -> if (tracking) {
                tracking = false
                val dur = max(20L, e.eventTime - downT)
                val gap = if (lastUpT == 0L) 0L else downT - lastUpT
                lastUpT = e.eventTime
                onGesture(RecordedGesture(downX, downY, e.x, e.y, dur, gap))
            }
        }
        return true
    }
}

@Composable
private fun PickerScreen(frame: Bitmap, canAttach: Boolean, onDone: (String, Rect?) -> Unit) {
    var a by remember { mutableStateOf<Offset?>(null) }
    var b by remember { mutableStateOf<Offset?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val ready = a != null && b != null && abs(a!!.x - b!!.x) > 10f && abs(a!!.y - b!!.y) > 10f
    fun rect(): Rect? {
        if (!ready || size.width == 0) return null
        val k = frame.width / size.width.toFloat()
        return Rect((min(a!!.x, b!!.x) * k).toInt().coerceIn(0, frame.width - 12), (min(a!!.y, b!!.y) * k).toInt().coerceIn(0, frame.height - 12), (max(a!!.x, b!!.x) * k).toInt().coerceIn(12, frame.width), (max(a!!.y, b!!.y) * k).toInt().coerceIn(12, frame.height))
    }
    Box(Modifier.fillMaxSize().onSizeChanged { size = it }) {
        Image(frame.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            detectDragGestures(onDragStart = { a = it; b = it }, onDrag = { c, _ -> c.consume(); b = c.position })
        }) {
            drawRect(Color(0x55000000))
            val p = a; val q = b
            if (p != null && q != null) {
                val tl = Offset(min(p.x, q.x), min(p.y, q.y))
                val sz = Size(abs(p.x - q.x), abs(p.y - q.y))
                drawRect(Color(0x33FACC15), tl, sz)
                drawRect(Color(0xFFFACC15), tl, sz, style = Stroke(4f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 40.dp, start = 8.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            @Composable
            fun Btn(label: String, on: Boolean, color: Color, click: () -> Unit) {
                Box(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) color else Color(0xFF475569)).clickable(enabled = on) { click() }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text(label, color = Color.White, fontSize = 11.sp, maxLines = 1)
                }
            }
            Btn("New target", ready, Color(0xFF16A34A)) { onDone("NEW", rect()) }
            Btn("+Context", ready && canAttach, Color(0xFF0284C7)) { onDone("CONTEXT", rect()) }
            Btn("Search area", ready && canAttach, Color(0xFF7C3AED)) { onDone("AREA", rect()) }
            Btn("Cancel", true, Color(0xFFDC2626)) { onDone("CANCEL", null) }
        }
    }
}
