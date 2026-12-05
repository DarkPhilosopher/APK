package com.virtualtouch.studio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val TUTORIAL = listOf(
    "1. One-time setup" to "• Open the app > Controls page.\n• Overlay permission: tap Grant, switch it on for this app.\n• Accessibility gestures: tap Enable, find 'Virtual Touch', switch it ON. This is what lets the app touch the screen for you.\n• Screen OCR: tap Start, pick 'Entire screen' (or one app) and allow. Capture must say ON before the app can see anything.\n• Tap Start Overlay. A floating 'OCR Touch' bubble appears.",
    "2. Open the panel" to "• Tap the floating bubble to open the panel, tap it again to hide.\n• Tabs: Live GUI, Macro, GUI Code, Logs, Guide.\n• The top line shows Capture and Touch. Both must be ON/READY.",
    "3. Make a target (what to look for)" to "• Go to the screen with the button you want pressed.\n• Panel > Macro > Pick. The panel hides and the screen freezes.\n• Drag a box around the button. Tap 'New target'.\n• Optional: drag a box around something nearby and tap '+Context'. The target is then only pressed when that is close by.\n• 'Search area' limits where on screen to look.",
    "4. Choose what happens" to "• Macro > Steps > tap your target.\n• Action: PRESS (tap or hold) or SWIPE. Set Hold in ms for exact press length, swipe distance for swipes.\n• Test now: it outlines the target in amber if found.",
    "5. RUN it (this makes it touch the screen)" to "• Macro > Watch. Status says 'Watching'.\n• Open the other app. Whenever a target appears, anywhere, it is pressed automatically.\n• Options > Any order or In order (sequence), Loop or Once, fullscreen or this app only.\n• Press Stop watch to end.",
    "6. Copy what you do (record)" to "• Macro > Record. The screen gets a red border.\n• Do your presses, holds and swipes. Each is captured with exact timing and replayed to the app.\n• Steps are created and lines added to the Script. Tap Stop rec when done, then Watch or run the script.",
    "7. Script (timers and loops)" to "• Macro > Script. Example:\n  LOOP 5\n  TAP 50% 80%\n  WAIT 2s\n  HOLD 540 1200 1500ms\n  END\n• Also: SWIPE x1 y1 x2 y2 ms, WAIT_FOR \"name\" 10s, TAP_FOUND \"name\", LOG text, STOP.\n• Press Run script. Stop script ends it.",
    "8. Mini-apps and phone load" to "• Panel > Apps: + New app. Open it > Code tab, write Kotlin-like code (examples buttons load samples), then Run. Switch several apps on at once.\n• Code can call tap, hold, swipe, found(\"text\"), tapFound(\"text\"), cpu(), temp(), overloaded(), module(\"ocr\", false).\n• Panel > Perf shows CPU, GPU (if readable), memory, temperature and UI lag, and flags OVERLOAD. With auto-pause on, the least important module is switched off until the phone cools, then resumed.",
    "Troubleshooting" to "• Nothing is pressed: check Touch READY and Capture ON in the panel header.\n• Not found: lower Match strictness, or re-pick a tighter box.\n• Pressed wrong spot: adjust Press offset.\n• Android stops capture sometimes: tap Start under Screen OCR again."
)

@Composable
fun TutorialContent(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(0) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Tap a step to expand it.", color = Color(0xFF94A3B8), fontSize = 11.sp)
        TUTORIAL.forEachIndexed { i, (title, body) ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF0B0F17)).border(1.dp, if (open == i) Color(0xFF38BDF8) else Color(0xFF334155), RoundedCornerShape(8.dp)).clickable { open = if (open == i) -1 else i }.padding(10.dp)) {
                Row { Text(title, color = Color(0xFFF8FAFC), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)); Text(if (open == i) "▲" else "▼", color = Color(0xFF94A3B8)) }
                if (open == i) Text(body, color = Color(0xFFCBD5E1), fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}
