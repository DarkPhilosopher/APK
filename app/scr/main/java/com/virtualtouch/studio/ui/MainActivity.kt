package com.virtualtouch.studio.ui

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.virtualtouch.studio.data.OfflineStore
import com.virtualtouch.studio.service.TouchOverlayService
import com.virtualtouch.studio.service.VirtualTouchAccessibilityService

class MainActivity : ComponentActivity() {

    private var canDrawOverlays by mutableStateOf(false)

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            TouchOverlayService.startProjection(this, result.resultCode, data)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        canDrawOverlays = Settings.canDrawOverlays(this)
        val store = OfflineStore(this)

        setContent {
            var codeText by remember { mutableStateOf(store.loadLiveCode()) }
            val compiled = remember(codeText) { DynamicUiEngine.compile(codeText).config }
            val title = compiled?.appTitle ?: "Virtual Touch OCR Studio"
            val accent = Color(compiled?.accentHex ?: 0xFF38BDF8L)
            val isOverlayRunning by TouchOverlayService.isRunning.collectAsState()
            val isCaptureActive by TouchOverlayService.isScreenCaptureActive.collectAsState()
            val isA11yReady by VirtualTouchAccessibilityService.isConnected.collectAsState()

            var statusText by remember { mutableStateOf("Saved offline in filesDir. Press Save & Apply to update GUI immediately.") }
            var isError by remember { mutableStateOf(false) }

            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B0F17)) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(title, color = Color(0xFFF8FAFC), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Offline ML Kit OCR + live bounding boxes + auto-touch + self-editable GUI.",
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp
                        )

                        SetupRowCard(
                            title = "1. Display Over Other Apps",
                            subtitle = "Draws bounding boxes and floating controls over any app.",
                            ready = canDrawOverlays,
                            accent = accent,
                            btnText = if (canDrawOverlays) "Granted" else "Grant"
                        ) {
                            startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                            )
                        }

                        SetupRowCard(
                            title = "2. Accessibility Auto-Touch",
                            subtitle = "Taps bounding box centers automatically when OCR rules match.",
                            ready = isA11yReady,
                            accent = accent,
                            btnText = if (isA11yReady) "Connected" else "Enable"
                        ) {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }

                        SetupRowCard(
                            title = "3. Live Screen OCR Capture",
                            subtitle = "Starts MediaProjection screen reading for real-time bounding boxes.",
                            ready = isCaptureActive,
                            accent = accent,
                            btnText = if (isCaptureActive) "Capturing" else "Start OCR"
                        ) {
                            if (!isOverlayRunning) TouchOverlayService.start(this@MainActivity)
                            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            screenCaptureLauncher.launch(mgr.createScreenCaptureIntent())
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { TouchOverlayService.start(this@MainActivity) },
                                enabled = canDrawOverlays && !isOverlayRunning,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF15803D))
                            ) { Text("Start Overlay") }

                            Button(
                                onClick = { TouchOverlayService.stop(this@MainActivity) },
                                enabled = isOverlayRunning,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                            ) { Text("Stop Overlay") }
                        }

                        // Live Self-Editable GUI & OCR Code Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF141B29), RoundedCornerShape(12.dp))
                                .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Self-Editable App & GUI Code",
                                    color = Color(0xFFF8FAFC),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Button(
                                    onClick = {
                                        val res = DynamicUiEngine.compile(codeText)
                                        if (res.errors.isEmpty()) {
                                            store.saveLiveCode(codeText)
                                            res.config?.let { store.saveRules(it.rules) }
                                            isError = false
                                            statusText = "Saved & applied! Restart or open overlay to use updated GUI."
                                        } else {
                                            isError = true
                                            statusText = res.errors.first()
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = accent)
                                ) {
                                    Text("Save & Apply", color = Color(0xFF0B0F17), fontWeight = FontWeight.Bold)
                                }
                            }

                            BasicTextField(
                                value = codeText,
                                onValueChange = { codeText = it },
                                cursorBrush = SolidColor(accent),
                                textStyle = TextStyle(
                                    color = Color(0xFFF8FAFC),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 16.sp
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(260.dp)
                                    .background(Color(0xFF0B0F17), RoundedCornerShape(8.dp))
                                    .border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp))
                                    .padding(10.dp)
                            )

                            Text(
                                text = statusText,
                                color = if (isError) Color(0xFFEF4444) else accent,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        canDrawOverlays = Settings.canDrawOverlays(this)
    }
}

@Composable
private fun SetupRowCard(
    title: String,
    subtitle: String,
    ready: Boolean,
    accent: Color,
    btnText: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF141B29), RoundedCornerShape(12.dp))
            .border(1.dp, if (ready) Color(0xFF22C55E) else Color(0xFF334155), RoundedCornerShape(12.dp))
            .padding(14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, color = Color(0xFFF8FAFC), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
        }
        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (ready) Color(0xFF1E293B) else accent
            )
        ) {
            Text(btnText, fontSize = 11.sp, color = if (ready) Color.White else Color(0xFF0B0F17))
        }
    }
}
