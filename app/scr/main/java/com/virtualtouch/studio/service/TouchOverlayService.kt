package com.virtualtouch.studio.service

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.view.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.virtualtouch.studio.data.OfflineStore
import com.virtualtouch.studio.model.OcrAutoTapRule
import com.virtualtouch.studio.model.OcrDetectedBox
import com.virtualtouch.studio.model.UiWidgetNode
import com.virtualtouch.studio.model.StudioSettings
import com.virtualtouch.studio.ui.DynamicUiEngine
import com.virtualtouch.studio.ui.MainActivity
import com.virtualtouch.studio.ui.RenderDynamicWidgets
import com.virtualtouch.studio.vision.ScreenOcrEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class TouchOverlayService : LifecycleService(), SavedStateRegistryOwner {
    private val registryController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = registryController.savedStateRegistry

    private lateinit var windowManager: WindowManager
    private lateinit var store: OfflineStore
    private lateinit var ocrEngine: ScreenOcrEngine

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
        listOf(panelView, bubbleView).forEach { view ->
            view?.let { runCatching { windowManager.removeView(it) } }
        }
        _isRunning.value = false
        _isScreenCaptureActive.value = false
        super.onDestroy()
    }

    private fun buildForegroundServiceType(includeMediaProjection: Boolean): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        var type = 0
        if (includeMediaProjection) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        return type
    }

    private fun startForegroundWithTypes(notification: Notification, includeMediaProjection: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val type = buildForegroundServiceType(includeMediaProjection)
            if (type != 0) startForeground(NOTIFICATION_ID, notification, type)
            else startForeground(NOTIFICATION_ID, notification)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startScreenOcr(resultCode: Int, resultData: Intent) {
        startForegroundWithTypes(createNotification(), includeMediaProjection = true)
        ocrEngine.startProjection(resultCode, resultData,
            getIntervalMs = { settings.value.scanIntervalMs },
            getRules = { ocrRules.toList() },
            isOcrEnabled = { settings.value.ocrEnabled }
        ) { boxes, matchedBox, rule ->
            detectedBoxes.value = boxes
        }
        _isScreenCaptureActive.value = true
        ocrLogs.add(0, "Live screen capture + offline ML Kit OCR active.")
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
        if (config.rules.isNotEmpty()) {
            ocrRules.clear()
            ocrRules.addAll(config.rules)
            store.saveRules(config.rules)
        }
        return null
    }

    private fun attachBubbleOverlay() {
        val (sw, sh, _) = screenMetrics()
        bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (sw * 0.04f).toInt()
            y = (sh * 0.18f).toInt()
        }

        bubbleView = createComposeView().apply {
            setContent {
                val expanded by isPanelExpanded
                val label by bubbleLabel
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF141B29).copy(alpha = 0.94f))
                        .border(1.dp, if (expanded) Color(accentHex.value) else Color(0xFF334155), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(if (expanded) "Hide OCR" else label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            setOnTouchListener { view, event -> handleDrag(view, event) }
        }
        windowManager.addView(bubbleView, bubbleParams)
    }

    private fun handleDrag(view: View, event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            view.tag = floatArrayOf(event.rawX, event.rawY, bubbleParams.x.toFloat(), bubbleParams.y.toFloat())
        } else if (event.action == MotionEvent.ACTION_MOVE) {
            val start = view.tag as FloatArray
            bubbleParams.x = (start[2] + event.rawX - start[0]).toInt()
            bubbleParams.y = (start[3] + event.rawY - start[1]).toInt()
            runCatching { windowManager.updateViewLayout(view, bubbleParams) }
        } else if (event.action == MotionEvent.ACTION_UP) {
            isPanelExpanded.value = !isPanelExpanded.value
        }
        return true
    }

    private fun createComposeView(): ComposeView = ComposeView(this).apply {
        setViewTreeLifecycleOwner(this@TouchOverlayService)
        setViewTreeSavedStateRegistryOwner(this@TouchOverlayService)
    }

    private fun createNotification(): Notification {
        val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mgr.createNotificationChannel(NotificationChannel(CHANNEL_ID, "OCR Overlay", NotificationManager.IMPORTANCE_LOW))
        }
        val openIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return androidx.core.app.NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Virtual Touch OCR Active")
            .setContentText("OCR overlay and automatic touch controller")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun screenMetrics(): Triple<Int, Int, Int> {
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealMetrics(metrics)
        return Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
    }

    companion object {
        private const val CHANNEL_ID = "vts_ocr_channel"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_START_PROJECTION = "com.virtualtouch.studio.START_PROJECTION"
        const val ACTION_STOP = "com.virtualtouch.studio.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        @Volatile var instance: TouchOverlayService? = null
            private set

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning
        private val _isScreenCaptureActive = MutableStateFlow(false)
        val isScreenCaptureActive: StateFlow<Boolean> = _isScreenCaptureActive

        fun start(context: Context) {
            val intent = Intent(context, TouchOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun startProjection(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, TouchOverlayService::class.java).apply {
                action = ACTION_START_PROJECTION
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun stop(context: Context) = context.stopService(Intent(context, TouchOverlayService::class.java))
    }
}
