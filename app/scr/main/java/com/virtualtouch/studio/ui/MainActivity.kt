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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
    private val screenCaptureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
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
            var page by remember { mutableStateOf(0) }
            var pageMenuOpen by remember { mutableStateOf(false) }
            val pageNames = listOf("Controls", "Code Editor")
            val compiled = remember(codeText) { DynamicUiEngine.compile(codeText).config }
            val accent = Color(compiled?.accentHex ?: 0xFF38BDF8L)
            val isOverlayRunning by TouchOverlayService.isRunning.collectAsState()
            val isCaptureActive by TouchOverlayService.isScreenCaptureActive.collectAsState()
            val isA11yReady by VirtualTouchAccessibilityService.isConnected.collectAsState()
            var statusText by remember { mutableStateOf("Code is stored locally on this device.") }
            var isError by remember { mutableStateOf(false) }

            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0F17)) {
                    Column(
                        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(compiled?.appTitle ?: "Virtual Touch OCR Studio", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text("Offline OCR · floating controls", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            }
                            Box {
                                Button(onClick = { pageMenuOpen = true }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B))) {
                                    Text(pageNames[page] + " ▾", color = Color.White, maxLines = 1)
                                }
                                DropdownMenu(expanded = pageMenuOpen, onDismissRequest = { pageMenuOpen = false }) {
                                    pageNames.forEachIndexed { index, name ->
                                        DropdownMenuItem(text = { Text(name) }, onClick = { page = index; pageMenuOpen = false })
                                    }
                                }
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pageNames.forEachIndexed { index, name ->
                                Button(
                                    onClick = { page = index },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = if (page == index) accent else Color(0xFF1E293B))
                                ) {
                                    Text(name, color = if (page == index) Color(0xFF0B0F17) else Color.White, fontSize = 13.sp, maxLines = 1)
                                }
                            }
                        }

                        if (page == 0) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SetupRowCard("Overlay permission", "Allow the floating OCR panel over other apps.", canDrawOverlays, accent, if (canDrawOverlays) "Granted" else "Grant") {
                                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                }
                                SetupRowCard("Accessibility gestures", "Enable Virtual Touch OCR Gesture Engine for taps/swipes.", isA11yReady, accent, if (isA11yReady) "Ready" else "Enable") {
                                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }
                                SetupRowCard("Screen OCR", "Capture screen only after you approve Android's prompt.", isCaptureActive, accent, if (isCaptureActive) "Capturing" else "Start") {
                                    if (!isOverlayRunning) TouchOverlayService.start(this@MainActivity)
                                    val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                    screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { TouchOverlayService.start(this@MainActivity) }, enabled = canDrawOverlays && !isOverlayRunning, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF15803D))) {
                                        Text("Start Overlay", maxLines = 1)
                                    }
                                    Button(onClick = { TouchOverlayService.stop(this@MainActivity) }, enabled = isOverlayRunning, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7F1D1D))) {
                                        Text("Stop Overlay", maxLines = 1)
                                    }
                                }
                            }
                        } else {
                            Column(
                                Modifier.weight(1f).fillMaxWidth().background(Color(0xFF141B29), RoundedCornerShape(12.dp)).border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(12.dp)).padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("Full GUI + OCR rule editor", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text("Edit the complete code here; Save & Apply updates the overlay.", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                BasicTextField(
                                    value = codeText,
                                    onValueChange = { codeText = it },
                                    cursorBrush = SolidColor(accent),
                                    textStyle = TextStyle(color = Color(0xFFF8FAFC), fontSize = 12.sp, fontFamily = FontFamily.Monospace, lineHeight = 17.sp),
                                    modifier = Modifier.weight(1f).fillMaxWidth().background(Color(0xFF0B0F17), RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp)).padding(10.dp)
                                )
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(statusText, color = if (isError) Color(0xFFEF4444) else accent, fontSize = 10.sp, modifier = Modifier.weight(1f))
                                    Button(onClick = {
                                        val result = DynamicUiEngine.compile(codeText)
                                        if (result.errors.isEmpty()) {
                                            store.saveLiveCode(codeText)
                                            result.config?.let { store.saveRules(it.rules) }
                                            isError = false
                                            statusText = "Saved locally. Restart the overlay to apply."
                                        } else {
                                            isError = true
                                            statusText = result.errors.first()
                                        }
                                    }, colors = ButtonDefaults.buttonColors(containerColor = accent)) {
                                        Text("Save & Apply", color = Color(0xFF0B0F17), maxLines = 1)
                                    }
                                }
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { page = (page - 1).coerceAtLeast(0) }, enabled = page > 0, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B))) { Text("← Previous") }
                            Text("${page + 1} / ${pageNames.size}", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            Button(onClick = { page = (page + 1).coerceAtMost(pageNames.lastIndex) }, enabled = page < pageNames.lastIndex, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B))) { Text("Next →") }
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
private fun SetupRowCard(title: String, subtitle: String, ready: Boolean, accent: Color, buttonText: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF141B29), RoundedCornerShape(12.dp)).border(1.dp, if (ready) Color(0xFF22C55E) else Color(0xFF334155), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp, lineHeight = 14.sp)
        }
        Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = if (ready) Color(0xFF1E293B) else accent)) {
            Text(buttonText, fontSize = 11.sp, color = if (ready) Color.White else Color(0xFF0B0F17), maxLines = 1)
        }
    }
}
