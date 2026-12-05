package com.virtualtouch.studio.service

import android.app.Activity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.horizontalScroll
import com.virtualtouch.studio.mini.MiniNo
import com.virtualtouch.studio.mini.MiniError
import com.virtualtouch.studio.mini.MiniRepo
import com.virtualtouch.studio.mini.MiniRuntime
import com.virtualtouch.studio.perf.PerfMonitor
import com.virtualtouch.studio.ui.AppsTab
import com.virtualtouch.studio.ui.PerfTab
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.virtualtouch.studio.model.MacroRepo
import com.virtualtouch.studio.ui.MacroTab
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.virtualtouch.studio.data.OfflineStore
import com.virtualtouch.studio.model.OcrAutoTapRule
import com.virtualtouch.studio.model.OcrDetectedBox
import com.virtualtouch.studio.model.StudioSettings
import com.virtualtouch.studio.model.UiWidgetNode
import com.virtualtouch.studio.ui.DynamicUiEngine
import com.virtualtouch.studio.ui.MainActivity
import com.virtualtouch.studio.ui.RenderDynamicWidgets
import com.virtualtouch.studio.vision.ScreenOcrEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class TouchOverlayService : LifecycleService(), SavedStateRegistryOwner {

    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private lateinit var windowManager: WindowManager
    private lateinit var store: OfflineStore
    private lateinit var ocrEngine: ScreenOcrEngine

    private var boundingBoxView: ComposeView? = null
    private var bubbleView: ComposeView? = null
    private var panelView: ComposeView? = null

    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var panelParams: WindowManager.LayoutParams

    val isPanelExpanded = mutableStateOf(false)
    val activeOverlayTab = mutableStateOf("LIVE_GUI")
    val settings = mutableStateOf(StudioSettings())
    val liveCode = mutableStateOf(DynamicUiEngine.DEFAULT_LIVE_CODE)
    val appTitle = mutableStateOf("Virtual Touch OCR")
    val bubbleLabel = mutableStateOf("OCR Touch")
    val accentHex = mutableStateOf(0xFF38BDF8L)
    val dynamicWidgets = mutableStateOf<List<UiWidgetNode>>(emptyList())
    val ocrRules = mutableStateListOf<OcrAutoTapRule>()
    val detectedBoxes = mutableStateOf<List<OcrDetectedBox>>(emptyList())
    val ocrLogs = mutableStateListOf<String>()
    data class StableBox(val box: OcrDetectedBox, val seenAt: Long, val flashAt: Long)
    val displayBoxes = mutableStateOf<List<StableBox>>(emptyList())
    private var lastThought = ""
    private var lastLog = ""
    private var lastLogRepeat = 1

    // Keeps boxes at fixed positions between scans (no jitter, no flicker) and flashes them on each re-detection.
    private fun stabilize(fresh: List<OcrDetectedBox>) {
        val now = System.currentTimeMillis()
        val old = displayBoxes.value.toMutableList()
        val out = ArrayList<StableBox>()
        val used = HashSet<Int>()
        for (b in fresh) {
            val tol = maxOf(24f, (b.bottom - b.top))
            val i = old.indices.firstOrNull { it !in used && old[it].box.text == b.text && kotlin.math.abs(old[it].box.centerX - b.centerX) < tol && kotlin.math.abs(old[it].box.centerY - b.centerY) < tol }
            if (i != null) {
                used += i
                out += StableBox(old[i].box.copy(matchedRuleId = b.matchedRuleId), now, now)
            } else out += StableBox(b, now, now)
        }
        old.forEachIndexed { i, o -> if (i !in used && now - o.seenAt < 1200) out += o }
        displayBoxes.value = out
        val sig = fresh.map { it.text.trim() }.filter { it.isNotEmpty() }.sorted().joinToString("|")
        if (sig != lastThought) {
            lastThought = sig
            if (fresh.isNotEmpty()) addLog("👁 sees ${fresh.size}: " + fresh.sortedBy { it.top }.take(8).joinToString(" · ") { it.text.take(18) })
            else addLog("👁 sees nothing")
        }
    }

    val macro by lazy { MacroController(this) }
    val perf by lazy { PerfMonitor(this) }
    val hub by lazy { ModuleHub(this) }
    val minis by lazy { MiniRuntime(this) }

    private fun gesture(block: (VirtualTouchAccessibilityService, (Boolean) -> Unit) -> Unit): Boolean {
        val a = VirtualTouchAccessibilityService.instance ?: return false
        val latch = CountDownLatch(1)
        var ok = false
        block(a) { ok = it; latch.countDown() }
        latch.await(65, TimeUnit.SECONDS)
        return ok
    }

    private fun coord(v: Any?, total: Int): Float = when (v) {
        is Double -> v.toFloat()
        is String -> if (v.endsWith("%")) (v.dropLast(1).toFloatOrNull() ?: 50f) / 100f * total else v.toFloatOrNull() ?: throw MiniError("Bad coordinate '$v'")
        else -> throw MiniError("Bad coordinate")
    }

    private fun ms(v: Any?, def: Long) = (v as? Double)?.toLong() ?: def

    fun miniDevice(name: String, a: List<Any?>): Any? {
        val (sw, sh, _) = screenMetrics()
        val snap = perf.snap.value
        return when (name) {
            "tap" -> gesture { g, d -> g.dispatchTap(coord(a[0], sw), coord(a[1], sh), 70L, d) }
            "hold", "press" -> gesture { g, d -> g.dispatchTap(coord(a[0], sw), coord(a[1], sh), ms(a.getOrNull(2), 700L), d) }
            "swipe" -> gesture { g, d -> g.dispatchSwipe(coord(a[0], sw), coord(a[1], sh), coord(a[2], sw), coord(a[3], sh), ms(a.getOrNull(4), 300L), d) }
            "screenW" -> sw.toDouble()
            "screenH" -> sh.toDouble()
            "found" -> macro.findNow(a[0].toString()) != null
            "tapFound" -> {
                val m = macro.findNow(a[0].toString())
                if (m == null) false else gesture { g, d -> g.dispatchTap(m.x + m.step.offsetX, m.y + m.step.offsetY, ms(a.getOrNull(1), 70L), d) }
            }
            "cpu" -> snap.appCpu.toDouble()
            "gpu" -> snap.gpu.toDouble()
            "mem" -> (100f - snap.memFreePct).toDouble()
            "temp" -> snap.tempC.toDouble()
            "battery" -> snap.battery.toDouble()
            "lag" -> snap.lagMs.toDouble()
            "load" -> snap.level.toDouble()
            "overloaded" -> snap.level >= 2
            "module" -> {
                val m = hub.find(a[0].toString()) ?: throw MiniError("No module '${a[0]}'")
                if (a.size > 1) { m.setOn(a[1] == true || a[1] == 1.0); null } else m.isOn()
            }
            else -> MiniNo
        }
    }
    fun ocrEngineRef() = ocrEngine
    fun windowManagerRef() = windowManager
    fun metrics() = screenMetrics()
    fun log(msg: String) = addLog(msg)
    fun createComposeView(): ComposeView = createLifecycleComposeView()

    fun setOverlaysVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.INVISIBLE
        bubbleView?.visibility = v
        boundingBoxView?.visibility = v
        panelView?.visibility = if (visible && isPanelExpanded.value) View.VISIBLE else View.GONE
    }

    private val lastRuleFireMap = ConcurrentHashMap<String, Long>()

    override fun onCreate() {
        savedStateRegistryController.performRestore(null)
        super.onCreate()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        store = OfflineStore(this)

        val (sw, sh, dpi) = screenMetrics()
        ocrEngine = ScreenOcrEngine(this, sw, sh, dpi)
        MacroRepo.init(this)
        ocrEngine.wantFrames = { macro.wantsFrames }

        settings.value = store.loadSettings()
        ocrRules.addAll(store.loadRules())
        liveCode.value = store.loadLiveCode()
        applyLiveCode(liveCode.value)

        startForegroundWithTypes(createNotification())
        attachBoundingBoxOverlay()
        attachBubbleOverlay()
        MiniRepo.init(this)
        perf.start { hub.onSample(it) }
        MiniRepo.apps.value.filter { it.autoStart }.forEach { minis.start(it.id) }
        _isRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START_PROJECTION -> {
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data: Intent? = intent.getParcelableExtra(EXTRA_RESULT_DATA)
                if (code == Activity.RESULT_OK && data != null) startScreenOcr(code, data)
            }
            ACTION_STOP -> stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        minis.stopAll()
        perf.stop()
        macro.shutdown()
        ocrEngine.shutdown()
        listOf(panelView, bubbleView, boundingBoxView).forEach { v ->
            if (v != null) runCatching { windowManager.removeView(v) }
        }
        _isRunning.value = false
        _isScreenCaptureActive.value = false
        super.onDestroy()
    }

    private fun startForegroundWithTypes(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startScreenOcr(resultCode: Int, resultData: Intent) {
        ocrEngine.startProjection(
            resultCode = resultCode,
            resultData = resultData,
            getIntervalMs = { (settings.value.scanIntervalMs * hub.throttle.value).toLong() },
            getRules = { ocrRules.toList() },
            isOcrEnabled = { settings.value.ocrEnabled || macro.watching.value || macro.scriptRunning.value }
        ) { boxes, matchedBox, matchedRule ->
            detectedBoxes.value = boxes
            stabilize(boxes)
            if (matchedBox != null && matchedRule != null && settings.value.autoTapEnabled) {
                val now = System.currentTimeMillis()
                val last = lastRuleFireMap[matchedRule.id] ?: 0L
                if (now - last >= matchedRule.cooldownMs) {
                    lastRuleFireMap[matchedRule.id] = now
                    val tapX = matchedBox.centerX + matchedRule.offsetX
                    val tapY = matchedBox.centerY + matchedRule.offsetY
                    VirtualTouchAccessibilityService.instance?.dispatchTap(tapX, tapY)
                    addLog("AUTO-TAP '${matchedBox.text}' at (${tapX.toInt()}, ${tapY.toInt()})")
                }
            }
        }
        _isScreenCaptureActive.value = ocrEngine.isCapturing
        addLog(if (ocrEngine.isCapturing) "Live screen capture active." else "Screen capture could not start.")
    }

    fun applyLiveCode(source: String): String? {
        val result = DynamicUiEngine.compile(source)
        val cfg = result.config ?: return result.errors.firstOrNull() ?: "Invalid GUI code"
        liveCode.value = source
        store.saveLiveCode(source)
        appTitle.value = cfg.appTitle
        bubbleLabel.value = cfg.bubbleLabel
        accentHex.value = cfg.accentHex
        dynamicWidgets.value = cfg.customWidgets
        if (cfg.rules.isNotEmpty()) {
            ocrRules.clear()
            ocrRules.addAll(cfg.rules)
            store.saveRules(cfg.rules)
        }
        panelView?.let { pv ->
            val (sw, sh, _) = screenMetrics()
            panelParams.width = (sw * cfg.panelWidthPercent).toInt()
            panelParams.height = (sh * cfg.panelHeightPercent).toInt()
            runCatching { windowManager.updateViewLayout(pv, panelParams) }
        }
        addLog("GUI & rules rebuilt live (${cfg.customWidgets.size} items, ${cfg.rules.size} rules).")
        return null
    }

    fun handleDynamicAction(action: String, arg1: String, arg2: String) {
        val (sw, sh, _) = screenMetrics()
        when (action) {
            "TOGGLE_BOXES" -> settings.value = settings.value.copy(showBoundingBoxes = !settings.value.showBoundingBoxes)
            "TOGGLE_AUTOTAP" -> settings.value = settings.value.copy(autoTapEnabled = !settings.value.autoTapEnabled)
            "TOGGLE_OCR" -> settings.value = settings.value.copy(ocrEnabled = !settings.value.ocrEnabled)
            "SCAN_ONCE" -> ocrEngine.scanOnce(ocrRules.toList()) { boxes, _, _ -> detectedBoxes.value = boxes; addLog("Manual OCR found ${boxes.size} text boxes.") }
            "TAP_XY" -> {
                val nx = (arg1.removeSuffix("%").toFloatOrNull() ?: 50f) / 100f
                val ny = (arg2.removeSuffix("%").toFloatOrNull() ?: 50f) / 100f
                val px = nx.coerceIn(0.01f, 0.99f) * sw
                val py = ny.coerceIn(0.01f, 0.99f) * sh
                VirtualTouchAccessibilityService.instance?.dispatchTap(px, py)
                addLog("Dispatched tap (${px.toInt()}, ${py.toInt()})")
            }
            "SWIPE_UP" -> {
                VirtualTouchAccessibilityService.instance?.dispatchSwipe(sw * 0.5f, sh * 0.78f, sw * 0.5f, sh * 0.25f, 280L)
                addLog("Dispatched swipe up")
            }
            "CLEAR_LOGS" -> ocrLogs.clear()
        }
        store.saveSettings(settings.value)
    }

    private fun attachBoundingBoxOverlay() {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT)
        val view = createLifecycleComposeView().apply {
            setContent {
                val showBoxes by settings
                val boxes by displayBoxes
                val hl by macro.highlights
                if (hl.isNotEmpty()) OcrBoundingBoxesCanvas(hl.map { StableBox(it, 0L, 0L) }, Color(0xFFF59E0B), Color(0xFFF59E0B))
                if (showBoxes.showBoundingBoxes && boxes.isNotEmpty()) OcrBoundingBoxesCanvas(boxes, Color(showBoxes.boxColorHex), Color(showBoxes.matchBoxColorHex))
            }
        }
        boundingBoxView = view
        windowManager.addView(view, params)
    }

    private fun attachBubbleOverlay() {
        val (sw, sh, _) = screenMetrics()
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        bubbleParams = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (sw * 0.04f).toInt()
            y = (sh * 0.18f).toInt()
        }
        val view = createLifecycleComposeView().apply {
            setContent {
                val expanded by isPanelExpanded
                val label by bubbleLabel
                val accent = Color(accentHex.value)
                val capturing by _isScreenCaptureActive.collectAsState()
                Row(Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF141B29).copy(alpha = 0.94f)).border(1.5.dp, if (expanded) accent else Color(0xFF334155), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (capturing) Color(0xFF22C55E) else accent))
                    Text(if (expanded) "Hide OCR" else label, color = Color(0xFFF8FAFC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("×", color = Color(0xFF94A3B8), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clip(CircleShape).clickable { stopSelf() }.padding(horizontal = 4.dp))
                }
            }
            setOnTouchListener { v, event -> handleDrag(v, event, bubbleParams) { togglePanel(!isPanelExpanded.value) } }
        }
        bubbleView = view
        windowManager.addView(view, bubbleParams)
    }

    private fun togglePanel(show: Boolean) {
        isPanelExpanded.value = show
        if (show) {
            if (panelView == null) attachStudioPanel()
            panelView?.visibility = View.VISIBLE
        } else panelView?.visibility = View.GONE
    }

    private fun attachStudioPanel() {
        val (sw, sh, _) = screenMetrics()
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        panelParams = WindowManager.LayoutParams((sw * 0.92f).toInt(), (sh * 0.54f).toInt(), overlayType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER }
        val view = createLifecycleComposeView().apply { setContent { OverlayStudioPanel(service = this@TouchOverlayService, onClose = { togglePanel(false) }) } }
        panelView = view
        windowManager.addView(view, panelParams)
    }

    private fun addLog(msg: String) {
        if (msg == lastLog && ocrLogs.isNotEmpty()) {
            lastLogRepeat++
            ocrLogs[0] = "$msg  ×$lastLogRepeat"
            return
        }
        lastLog = msg; lastLogRepeat = 1
        ocrLogs.add(0, msg)
        if (ocrLogs.size > 60) ocrLogs.removeRange(60, ocrLogs.size)
    }

    private fun screenMetrics(): Triple<Int, Int, Int> {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(m)
        return Triple(m.widthPixels, m.heightPixels, m.densityDpi)
    }

    private var dragStartX = 0
    private var dragStartY = 0
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var moved = false

    private fun handleDrag(view: View, event: MotionEvent, params: WindowManager.LayoutParams, onClick: () -> Unit): Boolean {
        return when (event.action) {
            MotionEvent.ACTION_DOWN -> { dragStartX = params.x; dragStartY = params.y; touchStartX = event.rawX; touchStartY = event.rawY; moved = false; true }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - touchStartX).toInt(); val dy = (event.rawY - touchStartY).toInt()
                if (abs(dx) > 8 || abs(dy) > 8) moved = true
                params.x = dragStartX + dx; params.y = dragStartY + dy
                runCatching { windowManager.updateViewLayout(view, params) }; true
            }
            MotionEvent.ACTION_UP -> { if (!moved) onClick(); true }
            else -> false
        }
    }

    private fun createLifecycleComposeView(): ComposeView = ComposeView(this).apply {
        setViewTreeLifecycleOwner(this@TouchOverlayService)
        setViewTreeSavedStateRegistryOwner(this@TouchOverlayService)
    }

    private fun createNotification(): Notification {
        val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) mgr.createNotificationChannel(NotificationChannel(CHANNEL_ID, "OCR Overlay Service", NotificationManager.IMPORTANCE_LOW))
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL_ID).setContentTitle("Virtual Touch OCR Active").setContentText("Drawing bounding boxes and monitoring OCR auto-touch rules offline.").setSmallIcon(android.R.drawable.ic_menu_view).setContentIntent(openIntent).setOngoing(true).build()
    }

    companion object {
        private const val CHANNEL_ID = "vts_ocr_channel"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_START_PROJECTION = "com.virtualtouch.studio.START_PROJECTION"
        const val ACTION_STOP = "com.virtualtouch.studio.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        @Volatile
        var instance: TouchOverlayService? = null
            private set

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning
        private val _isScreenCaptureActive = MutableStateFlow(false)
        val isScreenCaptureActive: StateFlow<Boolean> = _isScreenCaptureActive

        fun start(context: Context) {
            val intent = Intent(context, TouchOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
        }
        fun startProjection(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, TouchOverlayService::class.java).apply {
                action = ACTION_START_PROJECTION
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
        }
        fun stop(context: Context) = context.stopService(Intent(context, TouchOverlayService::class.java))
    }
}

@Composable
private fun OcrBoundingBoxesCanvas(boxes: List<TouchOverlayService.StableBox>, normalColor: Color, matchedColor: Color) {
    val measurer = rememberTextMeasurer()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val flashing = boxes.any { now - it.flashAt < 450 }
    LaunchedEffect(boxes) {
        now = System.currentTimeMillis()
        while (System.currentTimeMillis() - now < 500) {
            androidx.compose.runtime.withFrameNanos { }
            now = System.currentTimeMillis()
        }
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        boxes.forEach { sb ->
            val box = sb.box
            val isMatch = box.matchedRuleId != null
            val strokeColor = if (isMatch) matchedColor else normalColor
            val w = (box.right - box.left).coerceAtLeast(4f)
            val h = (box.bottom - box.top).coerceAtLeast(4f)
            val flash = (1f - (now - sb.flashAt) / 450f).coerceIn(0f, 1f)
            drawRect(color = strokeColor.copy(alpha = (if (isMatch) 0.18f else 0.06f) + 0.5f * flash), topLeft = Offset(box.left, box.top), size = Size(w, h))
            drawRect(color = strokeColor, topLeft = Offset(box.left, box.top), size = Size(w, h), style = Stroke(width = (if (isMatch) 4f else 2f) + 3f * flash))
            val label = if (isMatch) "★ ${box.text}" else box.text
            val layout = measurer.measure(text = label.take(28), style = TextStyle(color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold))
            val tagTop = (box.top - layout.size.height - 4f).coerceAtLeast(0f)
            drawRect(color = Color(0xCC0B0F17), topLeft = Offset(box.left, tagTop), size = Size(layout.size.width + 8f, layout.size.height + 4f))
            drawText(layout, topLeft = Offset(box.left + 4f, tagTop + 2f))
        }
    }
}

@Composable
private fun OverlayStudioPanel(service: TouchOverlayService, onClose: () -> Unit) {
    val tab by service.activeOverlayTab
    val title by service.appTitle
    val accent = Color(service.accentHex.value)
    val currentSettings by service.settings
    val widgets by service.dynamicWidgets
    val boxes by service.detectedBoxes
    val isA11y by VirtualTouchAccessibilityService.isConnected.collectAsState()
    val isCapturing by TouchOverlayService.isScreenCaptureActive.collectAsState()

    Column(Modifier.fillMaxSize().alpha(currentSettings.overlayOpacity).clip(RoundedCornerShape(14.dp)).background(Color(0xFF0B0F17)).border(1.dp, Color(0xFF334155), RoundedCornerShape(14.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF141B29), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(title, color = Color(0xFFF8FAFC), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text("Capture: ${if (isCapturing) "ON" else "OFF"} · Touch: ${if (isA11y) "READY" else "OFF"} · Boxes: ${boxes.size}", color = if (isCapturing && isA11y) Color(0xFF22C55E) else Color(0xFFF59E0B), fontSize = 10.sp)
            }
            Box(Modifier.clip(RoundedCornerShape(7.dp)).background(Color(0xFF1E293B)).clickable { onClose() }.padding(horizontal = 10.dp, vertical = 6.dp)) { Text("Min", color = Color(0xFFF8FAFC), fontSize = 11.sp) }
        }

        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("LIVE_GUI" to "Live", "MACRO" to "Macro", "APPS" to "Apps", "PERF" to "Perf", "GUIDE" to "Guide", "CODE_EDITOR" to "Code", "OCR_FEED" to "Logs").forEach { (id, label) ->
                val selected = tab == id
                Box(Modifier.clip(RoundedCornerShape(7.dp)).background(if (selected) Color(0xFF1E293B) else Color(0xFF141B29)).border(1.dp, if (selected) accent else Color(0xFF334155), RoundedCornerShape(7.dp)).clickable { service.activeOverlayTab.value = id }.padding(horizontal = 14.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
                    Text(label, color = Color(0xFFF8FAFC), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF141B29)).border(1.dp, Color(0xFF334155), RoundedCornerShape(10.dp)).padding(10.dp)) {
            when (tab) {
                "LIVE_GUI" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RenderDynamicWidgets(nodes = widgets, settings = currentSettings, onAction = { act, a1, a2 -> service.handleDynamicAction(act, a1, a2) })
                }
                "MACRO" -> MacroTab(service)
                "APPS" -> AppsTab(service)
                "PERF" -> PerfTab(service)
                "GUIDE" -> com.virtualtouch.studio.ui.TutorialContent()
                "CODE_EDITOR" -> {
                    var draft by remember { mutableStateOf(service.liveCode.value) }
                    var status by remember { mutableStateOf("Edit GUI & OCR rules below, then press Save & Apply.") }
                    var isErr by remember { mutableStateOf(false) }
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Self-Editable GUI Code", color = Color(0xFFF8FAFC), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Box(Modifier.clip(RoundedCornerShape(7.dp)).background(Color(0xFF22C55E)).clickable {
                                val err = service.applyLiveCode(draft)
                                if (err == null) { isErr = false; status = "Saved! GUI updated immediately."; service.activeOverlayTab.value = "LIVE_GUI" } else { isErr = true; status = err }
                            }.padding(horizontal = 12.dp, vertical = 6.dp)) { Text("Save & Apply", color = Color(0xFF0B0F17), fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                        }
                        BasicTextField(value = draft, onValueChange = { draft = it }, cursorBrush = SolidColor(accent), textStyle = TextStyle(color = Color(0xFFF8FAFC), fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp), modifier = Modifier.weight(1f).fillMaxWidth().background(Color(0xFF0B0F17), RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp)).padding(8.dp))
                        Text(status, color = if (isErr) Color(0xFFEF4444) else accent, fontSize = 10.sp)
                    }
                }
                "OCR_FEED" -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(service.ocrLogs) { line -> Text(line, color = Color(0xFFCBD5E1), fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
}
