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
import java.io.File

class MainActivity : ComponentActivity() {
    private var canDrawOverlays by mutableStateOf(false)
    private var kotlinSource by mutableStateOf("// Paste Kotlin source here. This app can save/import/export it, but cannot compile it into the installed APK.")
    private var kotlinFilename by mutableStateOf("MySnippet.kt")

    private val screenCaptureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            TouchOverlayService.startProjection(this, result.resultCode, data)
        }
    }

    private val importSourceLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.onSuccess { text ->
            if (text != null) {
                kotlinSource = text
                kotlinFilename = queryDisplayName(uri)?.takeIf { it.endsWith(".kt", true) } ?: "Imported.kt"
            }
        }
    }

    private val exportSourceLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/x-kotlin")) { uri: Uri? ->
        if (uri != null) runCatching {
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(kotlinSource) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        canDrawOverlays = Settings.canDrawOverlays(this)
        val store = OfflineStore(this)
        setContent {
            var guiCode by remember { mutableStateOf(store.loadLiveCode()) }
            var page by remember { mutableStateOf(0) }
            var pageMenuOpen by remember { mutableStateOf(false) }
            var filesMenuOpen by remember { mutableStateOf(false) }
            var sourceStatus by remember { mutableStateOf("Paste Kotlin source, then save locally or export it.") }
            var statusText by remember { mutableStateOf("GUI code is stored locally on this device.") }
            var isError by remember { mutableStateOf(false) }
            var savedFiles by remember { mutableStateOf(listKotlinFiles()) }
            val pageNames = listOf("How to use", "Controls", "GUI Editor", "Kotlin Files")
            val compiled = remember(guiCode) { DynamicUiEngine.compile(guiCode).config }
            val accent = Color(compiled?.accentHex ?: 0xFF38BDF8L)
            val isOverlayRunning by TouchOverlayService.isRunning.collectAsState()
            val isCaptureActive by TouchOverlayService.isScreenCaptureActive.collectAsState()
            val isA11yReady by VirtualTouchAccessibilityService.isConnected.collectAsState()

            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF0B0F17)) {
                    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(compiled?.appTitle ?: "Virtual Touch OCR Studio", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text("OCR controls · GUI builder · source files", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                            Box {
                                Button(onClick = { pageMenuOpen = true }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B))) { Text("${pageNames[page]} ▾", color = Color.White, maxLines = 1) }
                                DropdownMenu(expanded = pageMenuOpen, onDismissRequest = { pageMenuOpen = false }) {
                                    pageNames.forEachIndexed { index, name -> DropdownMenuItem(text = { Text(name) }, onClick = { page = index; pageMenuOpen = false }) }
                                }
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            pageNames.forEachIndexed { index, name ->
                                Button(onClick = { page = index }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = if (page == index) accent else Color(0xFF1E293B)), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 3.dp, vertical = 6.dp)) {
                                    Text(name, color = if (page == index) Color(0xFF0B0F17) else Color.White, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }

                        when (page) {
                            0 -> TutorialContent(Modifier.weight(1f))
                            1 -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                SetupRowCard("Overlay permission", "Allow the floating OCR panel over other apps.", canDrawOverlays, accent, if (canDrawOverlays) "Granted" else "Grant") {
                                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                }
                                SetupRowCard("Accessibility gestures", "Enable Virtual Touch OCR Gesture Engine for taps/swipes.", isA11yReady, accent, if (isA11yReady) "Ready" else "Enable") {
                                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }
                                SetupRowCard("Screen OCR", "Choose full screen or a single app in Android's capture prompt.", isCaptureActive, accent, if (isCaptureActive) "Capturing" else "Start") {
                                    if (!isOverlayRunning) TouchOverlayService.start(this@MainActivity)
                                    val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                    screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(onClick = { TouchOverlayService.start(this@MainActivity) }, enabled = canDrawOverlays && !isOverlayRunning, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF15803D)), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp)) { Text("Start Overlay", maxLines = 1, fontSize = 12.sp) }
                                    Button(onClick = { TouchOverlayService.stop(this@MainActivity) }, enabled = isOverlayRunning, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF7F1D1D)), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp)) { Text("Stop Overlay", maxLines = 1, fontSize = 12.sp) }
                                    Button(onClick = { startActivity(Intent(this@MainActivity, ButtonDesignerActivity::class.java)) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E293B)), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp)) { Text("Designer", maxLines = 1, fontSize = 12.sp) }
                                }
                            }
                            2 -> Column(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF141B29), RoundedCornerShape(12.dp)).border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(12.dp)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Visual GUI / OCR rules", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("This is the app's small GUI definition language, not Kotlin source.", color = Color(0xFF94A3B8), fontSize = 10.sp)
                                BasicTextField(value = guiCode, onValueChange = { guiCode = it }, cursorBrush = SolidColor(accent), textStyle = TextStyle(color = Color(0xFFF8FAFC), fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp), modifier = Modifier.weight(1f).fillMaxWidth().background(Color(0xFF0B0F17), RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp)).padding(8.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(statusText, color = if (isError) Color(0xFFEF4444) else accent, fontSize = 9.sp, modifier = Modifier.weight(1f), maxLines = 2)
                                    Button(onClick = {
                                        val result = DynamicUiEngine.compile(guiCode)
                                        if (result.errors.isEmpty()) {
                                            store.saveLiveCode(guiCode)
                                            result.config?.let { store.saveRules(it.rules) }
                                            val applyError = TouchOverlayService.instance?.applyLiveCode(guiCode)
                                            isError = applyError != null
                                            statusText = applyError ?: if (TouchOverlayService.instance == null) "Saved; starts with the overlay." else "Saved and applied to the overlay."
                                        } else { isError = true; statusText = result.errors.first() }
                                    }, colors = ButtonDefaults.buttonColors(containerColor = accent), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 7.dp)) { Text("Save & Apply", color = Color(0xFF0B0F17), maxLines = 1, fontSize = 11.sp) }
                                }
                            }
                            else -> Column(Modifier.weight(1f).fillMaxWidth().background(Color(0xFF141B29), RoundedCornerShape(12.dp)).border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(12.dp)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Kotlin source file workspace", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("Paste code from Gemini or Copilot. Save/import/export it as a .kt file. This stores source text; it does not compile or install code into this APK.", color = Color(0xFFCBD5E1), fontSize = 10.sp, lineHeight = 13.sp)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    BasicTextField(value = kotlinFilename, onValueChange = { kotlinFilename = it }, singleLine = true, cursorBrush = SolidColor(accent), textStyle = TextStyle(color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace), modifier = Modifier.weight(1f).background(Color(0xFF0B0F17), RoundedCornerShape(6.dp)).border(1.dp, Color(0xFF334155), RoundedCornerShape(6.dp)).padding(8.dp))
                                    Button(onClick = { importSourceLauncher.launch(arrayOf("text/*", "application/octet-stream")) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 6.dp)) { Text("Import", fontSize = 10.sp) }
                                    Button(onClick = { exportSourceLauncher.launch(kotlinFilename.ifBlank { "MySnippet.kt" }.let { if (it.endsWith(".kt", true)) it else "$it.kt" }) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 6.dp)) { Text("Export", fontSize = 10.sp) }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box {
                                        Button(onClick = { filesMenuOpen = true }, enabled = savedFiles.isNotEmpty(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 6.dp)) { Text("Open saved ▾", fontSize = 10.sp) }
                                        DropdownMenu(expanded = filesMenuOpen, onDismissRequest = { filesMenuOpen = false }) {
                                            savedFiles.forEach { file -> DropdownMenuItem(text = { Text(file.name) }, onClick = {
                                                runCatching { kotlinSource = file.readText(); kotlinFilename = file.name; sourceStatus = "Opened ${file.name}" }.onFailure { sourceStatus = "Could not open file: ${it.message}" }
                                                filesMenuOpen = false
                                            }) }
                                        }
                                    }
                                    Button(onClick = {
                                        val safeName = kotlinFilename.trim().substringAfterLast('/').let { if (it.endsWith(".kt", true)) it else "$it.kt" }
                                        val result = runCatching {
                                            val dir = File(filesDir, "kotlin_workspace").apply { mkdirs() }
                                            File(dir, safeName).writeText(kotlinSource)
                                        }
                                        sourceStatus = result.fold({ "Saved locally: $safeName" }, { "Save failed: ${it.message}" })
                                        savedFiles = listKotlinFiles()
                                    }, colors = ButtonDefaults.buttonColors(containerColor = accent), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 6.dp)) { Text("Save file", color = Color(0xFF0B0F17), fontSize = 10.sp) }
                                }
                                BasicTextField(value = kotlinSource, onValueChange = { kotlinSource = it }, cursorBrush = SolidColor(accent), textStyle = TextStyle(color = Color(0xFFF8FAFC), fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp), modifier = Modifier.weight(1f).fillMaxWidth().background(Color(0xFF0B0F17), RoundedCornerShape(8.dp)).border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp)).padding(8.dp))
                                Text(sourceStatus, color = accent, fontSize = 9.sp, maxLines = 2)
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { page = (page - 1).coerceAtLeast(0) }, enabled = page > 0, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 5.dp)) { Text("← Previous", fontSize = 11.sp) }
                            Text("${page + 1} / ${pageNames.size}", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            Button(onClick = { page = (page + 1).coerceAtMost(pageNames.lastIndex) }, enabled = page < pageNames.lastIndex, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 5.dp)) { Text("Next →", fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
    }

    private fun listKotlinFiles(): List<File> = File(filesDir, "kotlin_workspace").listFiles()?.filter { it.isFile && it.extension.equals("kt", true) }?.sortedBy { it.name.lowercase() }.orEmpty()

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    override fun onResume() {
        super.onResume()
        canDrawOverlays = Settings.canDrawOverlays(this)
    }
}

@Composable
private fun SetupRowCard(title: String, subtitle: String, ready: Boolean, accent: Color, buttonText: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Color(0xFF141B29), RoundedCornerShape(12.dp)).border(1.dp, if (ready) Color(0xFF22C55E) else Color(0xFF334155), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(subtitle, color = Color(0xFF94A3B8), fontSize = 10.sp, lineHeight = 12.sp, maxLines = 2)
        }
        Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = if (ready) Color(0xFF1E293B) else accent), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
            Text(buttonText, fontSize = 10.sp, color = if (ready) Color.White else Color(0xFF0B0F17), maxLines = 1)
        }
    }
}
