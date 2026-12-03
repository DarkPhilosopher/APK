package com.virtualtouch.studio.service

import android.app.Activity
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
import androidx.compose.ui.platform.setContent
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
    private val registryController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = registryController.savedStateRegistry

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
    private val lastRuleFireMap = ConcurrentHashMap<String, Long>()

    override fun onCreate() {
        registryController.performRestore(null)
        super.onCreate()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        store = OfflineStore(this)
        val (sw, sh, dpi) = screenMetrics()
        ocrEngine = ScreenOcrEngine(this, sw, sh, dpi)
        settings.value = store.loadSettings()
        ocrRules.addAll(store.loadRules())
        liveCode.value = store.loadLiveCode()
        applyLiveCode(liveCode.value)
        startForegroundWithTypes(createNotification(), includeMediaProjection = false)
        attachBoundingBoxOverlay()
        attachBubbleOverlay()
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
        ocrEngine.shutdown()
        listOf(panelView, bubbleView, boundingBoxView).forEach { view -> view?.let { runCatching { windowManager.removeView(it) } } }
        _isRunning.value = false
        _isScreenCaptureActive.value = false
        super.onDestroy()
    }

    private fun serviceType(includeMediaProjection: Boolean): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var type = 0
        if (includeMediaProjection) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        return type
    }

    private fun startForegroundWithTypes(notification: Notification, includeMediaProjection: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, serviceType(includeMediaProjection))
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun startScreenOcr(resultCode: Int, resultData: Intent) {
        // Activate the media-projection foreground type before obtaining the projection token.
        startForegroundWithTypes(createNotification(), includeMediaProjection = true)
        ocrEngine.startProjection(resultCode, resultData,
            getIntervalMs = { settings.value.scanIntervalMs },
            getRules = { ocrRules.toList() },
            isOcrEnabled = { settings.value.ocrEnabled }
        ) { boxes, matchedBox, matchedRule ->
            detectedBoxes.value = boxes
            if (matchedBox != null && matchedRule != null && settings.value.autoTapEnabled) {
                val now = System.currentTimeMillis()
                val last = lastRuleFireMap[matchedRule.id] ?: 0L
                if (now - last >= matchedRule.cooldownMs) {
                    lastRuleFireMap[matchedRule.id] = now
                    val x = matchedBox.centerX + matchedRule.offsetX
                    val y = matchedBox.centerY + matchedRule.offsetY
                    VirtualTouchAccessibilityService.instance?.dispatchTap(x, y)
                    addLog("AUTO-TAP '${matchedBox.text}' at (${x.toInt()}, ${y.toInt()})")
                }
            }
        }
        _isScreenCaptureActive.value = true
        addLog("Live screen capture + offline ML Kit OCR active.")
    }

    fun applyLiveCode(source: String): String? {
        val result = DynamicUiEngine.compile(source)
        val config = result.config ?: return result.errors.firstOrNull() ?: "Invalid GUI code"
        liveCode.value = source
        store.saveLiveCode(source)
        appTitle.value = config.appTitle
        bubbleLabel.value = config.bubbleLabel
        accentHex.value = config.accentHex
        dynamicWidgets.value = config.customWidgets
        ocrRules.clear()
        ocrRules.addAll(config.rules)
        store.saveRules(config.rules)
        panelView?.let { view ->
            val (sw, sh, _) = screenMetrics()
            panelParams.width = (sw * config.panelWidthPercent).toInt()
            panelParams.height = (sh * config.panelHeightPercent).toInt()
            runCatching { windowManager.updateViewLayout(view, panelParams) }
        }
        addLog("GUI and rules applied (${config.customWidgets.size} widgets, ${config.rules.size} rules).")
        return null
    }

    fun handleDynamicAction(action: String, arg1: String, arg2: String) {
        val (sw, sh, _) = screenMetrics()
        when (action) {
            "TOGGLE_BOXES" -> settings.value = settings.value.copy(showBoundingBoxes = !settings.value.showBoundingBoxes).also(store::saveSettings)
            "TOGGLE_AUTOTAP" -> settings.value = settings.value.copy(autoTapEnabled = !settings.value.autoTapEnabled).also(store::saveSettings)
            "TOGGLE_OCR" -> settings.value = settings.value.copy(ocrEnabled = !settings.value.ocrEnabled).also(store::saveSettings)
            "SCAN_ONCE" -> ocrEngine.scanOnce(ocrRules.toList()) { boxes, _, _ -> detectedBoxes.value = boxes; addLog("Manual OCR scan found ${boxes.size} text boxes.") }
            "TAP_XY" -> {
                val x = ((arg1.removeSuffix("%").toFloatOrNull() ?: 50f) / 100f).coerceIn(0.01f, 0.99f) * sw
                val y = ((arg2.removeSuffix("%").toFloatOrNull() ?: 50f) / 100f).coerceIn(0.01f, 0.99f) * sh
                VirtualTouchAccessibilityService.instance?.dispatchTap(x, y)
                addLog("Dispatched tap (${x.toInt()}, ${y.toInt()})")
            }
            "SWIPE_UP" -> VirtualTouchAccessibilityService.instance?.dispatchSwipe(sw * 0.5f, sh * 0.78f, sw * 0.5f, sh * 0.25f, 280L)
            "CLEAR_LOGS" -> ocrLogs.clear()
        }
    }

    private fun attachBoundingBoxOverlay() {
        val type = overlayType()
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        boundingBoxView = createComposeView().apply {
            setContent {
                val currentSettings by settings
                val boxes by detectedBoxes
                if (currentSettings.showBoundingBoxes && boxes.isNotEmpty()) OcrBoundingBoxesCanvas(boxes, Color(currentSettings.boxColorHex), Color(currentSettings.matchBoxColorHex))
            }
        }
        windowManager.addView(boundingBoxView, params)
    }

    private fun attachBubbleOverlay() {
        val (sw, sh, _) = screenMetrics()
        bubbleParams = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = (sw * 0.04f).toInt(); y = (sh * 0.18f).toInt()
        }
        bubbleView = createComposeView().apply {
            setContent {
                val expanded by isPanelExpanded
                val label by bubbleLabel
                val accent = Color(accentHex.value)
                val capturing by _isScreenCaptureActive.collectAsState()
                Row(Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF141B29).copy(alpha = 0.94f)).border(1.5.dp, if (expanded) accent else Color(0xFF334155), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(if (capturing) Color(0xFF22C55E) else accent))
                    Text(if (expanded) "Hide OCR" else label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("×", color = Color(0xFF94A3B8), modifier = Modifier.clip(CircleShape).clickable { stopSelf() }.padding(horizontal = 4.dp))
                }
            }
            setOnTouchListener { view, event -> handleDrag(view, event) { togglePanel(!isPanelExpanded.value) } }
        }
        windowManager.addView(bubbleView, bubbleParams)
    }

    private fun togglePanel(show: Boolean) {
        isPanelExpanded.value = show
        if (show) { if (panelView == null) attachStudioPanel(); panelView?.visibility = View.VISIBLE }
        else panelView?.visibility = View.GONE
    }

    private fun attachStudioPanel() {
        val (sw, sh, _) = screenMetrics()
        panelParams = WindowManager.LayoutParams((sw * 0.92f).toInt(), (sh * 0.54f).toInt(), overlayType(), WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER }
        panelView = createComposeView().apply { setContent { OverlayStudioPanel(this@TouchOverlayService) { togglePanel(false) } } }
        windowManager.addView(panelView, panelParams)
    }

    private fun overlayType() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

    private fun addLog(message: String) { ocrLogs.add(0, message); if (ocrLogs.size > 60) ocrLogs.removeRange(60, ocrLogs.size) }

    private fun screenMetrics(): Triple<Int, Int, Int> {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(metrics)
        return Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
    }

    private var dragStartX = 0; private var dragStartY = 0; private var touchStartX = 0f; private var touchStartY = 0f; private var moved = false
    private fun handleDrag(view: View, event: MotionEvent, onClick: () -> Unit): Boolean = when (event.action) {
        MotionEvent.ACTION_DOWN -> { dragStartX = bubbleParams.x; dragStartY = bubbleParams.y; touchStartX = event.rawX; touchStartY = event.rawY; moved = false; true }
        MotionEvent.ACTION_MOVE -> { val dx = (event.rawX - touchStartX).toInt(); val dy = (event.rawY - touchStartY).toInt(); if (abs(dx) > 8 || abs(dy) > 8) moved = true; bubbleParams.x = dragStartX + dx; bubbleParams.y = dragStartY + dy; runCatching { windowManager.updateViewLayout(view, bubbleParams) }; true }
        MotionEvent.ACTION_UP -> { if (!moved) onClick(); true }
        else -> false
    }

    private fun createComposeView() = ComposeView(this).apply { setViewTreeLifecycleOwner(this@TouchOverlayService); setViewTreeSavedStateRegistryOwner(this@TouchOverlayService) }

    private fun createNotification(): Notification {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "OCR Overlay Service", NotificationManager.IMPORTANCE_LOW))
        val pending = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CHANNEL_ID).setContentTitle("Virtual Touch OCR Active").setContentText("Offline OCR and overlay controls are running.").setSmallIcon(android.R.drawable.ic_menu_view).setContentIntent(pending).setOngoing(true).build()
    }

    companion object {
        private const val CHANNEL_ID = "vts_ocr_channel"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_START_PROJECTION = "com.virtualtouch.studio.START_PROJECTION"
        const val ACTION_STOP = "com.virtualtouch.studio.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        @Volatile var instance: TouchOverlayService? = null; private set
        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning
        private val _isScreenCaptureActive = MutableStateFlow(false)
        val isScreenCaptureActive: StateFlow<Boolean> = _isScreenCaptureActive
        fun start(context: Context) { val intent = Intent(context, TouchOverlayService::class.java); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent) }
        fun startProjection(context: Context, resultCode: Int, data: Intent) { val intent = Intent(context, TouchOverlayService::class.java).apply { action = ACTION_START_PROJECTION; putExtra(EXTRA_RESULT_CODE, resultCode); putExtra(EXTRA_RESULT_DATA, data) }; if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent) }
        fun stop(context: Context) = context.stopService(Intent(context, TouchOverlayService::class.java))
    }
}

@Composable
private fun OcrBoundingBoxesCanvas(boxes: List<OcrDetectedBox>, normalColor: Color, matchedColor: Color) {
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.fillMaxSize()) {
        boxes.forEach { box ->
            val matched = box.matchedRuleId != null
            val color = if (matched) matchedColor else normalColor
            val width = (box.right - box.left).coerceAtLeast(4f); val height = (box.bottom - box.top).coerceAtLeast(4f)
            drawRect(color.copy(alpha = if (matched) 0.22f else 0.08f), Offset(box.left, box.top), Size(width, height))
            drawRect(color, Offset(box.left, box.top), Size(width, height), style = Stroke(if (matched) 4f else 2f))
            val layout = measurer.measure(if (matched) "★ ${box.text}".take(28) else box.text.take(28), TextStyle(color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold))
            val top = (box.top - layout.size.height - 4f).coerceAtLeast(0f)
            drawRect(Color(0xCC0B0F17), Offset(box.left, top), Size(layout.size.width + 8f, layout.size.height + 4f))
            drawText(layout, Offset(box.left + 4f, top + 2f))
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
    val connected by VirtualTouchAccessibilityService.isConnected.collectAsState()
    val capturing by TouchOverlayService.isScreenCaptureActive.collectAsState()
    Column(Modifier.fillMaxSize().alpha(currentSettings.overlayOpacity).clip(RoundedCornerShape(14.dp)).background(Color(0xFF0B0F17)).border(1.dp, Color(0xFF334155), RoundedCornerShape(14.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF141B29), RoundedCornerShape(10.dp)).padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column { Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold); Text("Capture: ${if (capturing) "ON" else "OFF"} · Touch: ${if (connected) "READY" else "OFF"} · Boxes: ${boxes.size}", color = if (capturing && connected) Color(0xFF22C55E) else Color(0xFFF59E0B), fontSize = 10.sp) }
            Text("Min", color = Color.White, modifier = Modifier.clickable { onClose() }.padding(8.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("LIVE_GUI" to "Live GUI", "CODE_EDITOR" to "Edit GUI Code", "OCR_FEED" to "OCR Logs").forEach { (id, label) ->
                Box(Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(if (tab == id) Color(0xFF1E293B) else Color(0xFF141B29)).border(1.dp, if (tab == id) accent else Color(0xFF334155), RoundedCornerShape(7.dp)).clickable { service.activeOverlayTab.value = id }.padding(vertical = 7.dp), contentAlignment = Alignment.Center) { Text(label, color = Color.White, fontSize = 11.sp) }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF141B29)).padding(10.dp)) {
            when (tab) {
                "LIVE_GUI" -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) { RenderDynamicWidgets(widgets, currentSettings) { action, a1, a2 -> service.handleDynamicAction(action, a1, a2) } }
                "CODE_EDITOR" -> {
                    var draft by remember { mutableStateOf(service.liveCode.value) }; var status by remember { mutableStateOf("Edit GUI code, then press Save & Apply.") }; var error by remember { mutableStateOf(false) }
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Self-Editable GUI Code", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text("Save & Apply", color = Color(0xFF0B0F17), modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(Color(0xFF22C55E)).clickable { val result = service.applyLiveCode(draft); if (result == null) { error = false; status = "Saved and applied."; service.activeOverlayTab.value = "LIVE_GUI" } else { error = true; status = result } }.padding(10.dp))
                        }
                        BasicTextField(draft, { draft = it }, cursorBrush = SolidColor(accent), textStyle = TextStyle(color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace), modifier = Modifier.weight(1f).fillMaxWidth().background(Color(0xFF0B0F17), RoundedCornerShape(8.dp)).padding(8.dp))
                        Text(status, color = if (error) Color.Red else accent, fontSize = 10.sp)
                    }
                }
                "OCR_FEED" -> LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) { items(service.ocrLogs) { Text(it, color = Color(0xFFCBD5E1), fontSize = 11.sp, fontFamily = FontFamily.Monospace) } }
            }
        }
    }
}
