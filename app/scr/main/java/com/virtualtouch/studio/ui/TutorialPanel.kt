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
    "1. One-time setup" to "• Controls page > Overlay permission: Grant, switch ON.\n• Accessibility: Enable, find 'Virtual Touch', switch ON. This lets the app touch the screen for you.\n• Screen OCR: Start, choose 'Entire screen' or one app, allow. Capture must say ON.\n• Start Overlay: a floating bubble appears (Stop Overlay removes it).\n• Android may stop capture or accessibility sometimes. Just re-enable.",
    "2. The app's pages" to "Top dropdown (◀ ▶ buttons too) switches pages:\n• How to use: this guide.\n• Controls: permissions, Start/Stop Overlay, Designer button.\n• GUI Editor: edit the live GUI + OCR rule code, Save & Apply.\n• Kotlin Files: write, Save, Import, Export, Open saved .kt text files (a notebook only, they are not run).\n• Designer: button/panel designer (see section 12).",
    "3. The floating bubble and panel" to "• Tap bubble: open or hide the panel. Drag it to move.\n• Panel header: Capture ON/OFF, Touch READY/OFF, number of boxes. Min hides the panel.\n• Tabs (scroll sideways): Live, Macro, Apps, Perf, Guide, Code, Logs.",
    "4. Live tab (built-in controls)" to "Buttons and switches written by the GUI code (section 10). Default ones:\n• Bounding Boxes switch: draw boxes around all text OCR sees.\n• Auto-Tap Match: tap text that matches an OCR rule.\n• Scan Screen Now: one manual OCR scan.\n• Tap Center: tap 50% 50%.\n• Swipe Up, Clear Logs.",
    "5. Bounding boxes and Logs" to "• Boxes stay in fixed positions and flash each time OCR re-detects them. Matched ones show ★ and a different color.\n• Logs tab: '👁 sees …' only appears when the seen text changes; identical repeats become ×N. Also shows taps, script logs, mini-app output.",
    "6. Macro: targets (Pick)" to "• Macro > ⬚ Pick: the screen freezes, drag a box around a button = a target image.\n• 'New target' saves it. '+Context' adds a nearby image the target must be close to ('Within' px stepper).\n• 'Search area' limits where on screen to look; Reset clears it.\n• Targets are found by image + color contrast + OCR text, anywhere on screen, even if other things pop up.",
    "7. Macro: step settings" to "Steps (list, ▲▼ reorder), tap one to edit:\n• Action: PRESS or SWIPE. Hold/duration 20ms–60s. Swipe X/Y distance.\n• Match strictness 50–99%. Cooldown. Max presses (0 = unlimited).\n• Press offset X/Y: tap a bit away from the match center.\n• Test now: outlines the target in amber if found. Delete.",
    "8. Macro: Watch, Record, Options" to "• Watch: constantly looks for your targets and presses them when seen, in any order, ignoring unexpected screens.\n• Options menu: Any order / In order, Loop / Once, whole screen or one app only.\n• Record: red border; do real taps, holds and swipes. Exact press length, release time and swipe path are saved as steps and Script lines. Stop rec to finish.",
    "9. Macro: Script language" to "Macro > Script, one command per line, then Save and Run script / Stop script. Positions are pixels or %. Times: 500, 500ms, 2s.\n• TAP x y\n• HOLD x y ms   (PRESS is same)\n• SWIPE x1 y1 x2 y2 [ms]\n• WAIT time   (SLEEP, DELAY)\n• LOOP n ... END   (n=0 forever; can nest)\n• WAIT_FOR \"target\" [timeout]\n• TAP_FOUND \"target\" [ms]\n• LOG text\n• STOP\nExample:\n LOOP 0\n  WAIT_FOR \"Collect\" 30s\n  TAP_FOUND \"Collect\"\n  WAIT 2s\n END",
    "10. Code tab: GUI + OCR rule language" to "Edits the app's own panel. Save & Apply rebuilds instantly. One command per line, # = comment.\n• TITLE text / BUBBLE text / ACCENT #RRGGBB\n• PANEL_SIZE 92% 54%\n• RULE text | cooldownMs | contains (or exact): auto-tap any on-screen text matching.\n• TEXT label | size | bold | #color\n• BUTTON label | ACTION | #color\n• SWITCH label | TOGGLE_BOXES / TOGGLE_AUTOTAP / TOGGLE_OCR | #color\n• ROW_START ... ROW_END groups widgets side by side (no nesting).\nBUTTON actions: SCAN_ONCE, TAP_XY x y (px or %), SWIPE_UP, CLEAR_LOGS.\nErrors show in red with the line number.",
    "11. Apps tab: Mini-app language (real code, interpreted)" to "Write small programs in Kotlin-like code; no compiler, they run live. Several can run at once; each has an on/off switch.\n• Apps > + New app > Open: Run view (its screen + output), Code (editor, live syntax check, example loaders, Save), Settings (name, auto-start, importance 1–5, Delete).\nLanguage: val/var, = += -= *= /=, numbers, strings with \"\$name\" and \"\${expr}\", lists, fun, if/else, while, for (i in 1..10), for (x in list), return, break, lambdas, // comments.\nList/string methods: size, add, get, contains, clear, uppercase, lowercase, trim.\nUI: text(\"hi\"), button(\"Go\") { ... }, clear().\nBasics: println, sleep(ms), repeat(n) { }, listOf, random, abs, min, max, round, sqrt, now, str, toInt.\nPhone: tap(x,y), hold(x,y,ms), swipe(x1,y1,x2,y2,ms), screenW(), screenH(), found(\"text\"), tapFound(\"text\"), cpu(), gpu(), mem(), temp(), battery(), lag(), load(), overloaded(), module(\"ocr\"), module(\"ocr\", false).\nx,y can be pixels or \"50%\". 'found' uses a Macro target name or any on-screen text.\nExample:\n while (true) {\n  if (found(\"Collect\")) tapFound(\"Collect\")\n  if (overloaded()) sleep(5000)\n  sleep(500)\n }\nLimits: it is a subset of Kotlin (no classes, no imports, no types needed). It cannot run arbitrary Android/Java code, only the commands above.",
    "12. Perf tab and the governor" to "• Shows load OK / HIGH / OVERLOAD with reasons.\n• Meters: this app's CPU, whole-phone CPU, GPU, memory, battery temperature + thermal state, UI lag, battery. 'n/a' = Android blocks that reading.\n• 60 s CPU graph.\n• Auto-pause: after sustained overload it switches off the least important module and resumes when calm. OCR scans also slow down automatically.\n• Module list: switch each on/off by hand (bounding boxes, OCR, watcher, each mini-app). 'paused by governor' is shown.",
    "13. Designer (button/panel designer)" to "Controls > Designer. Build custom on-screen buttons and panels.\n• + Button, + Panel, + Page; ← Prev / Next → switch pages.\n• Modes: Size, Shape, Move (position), Attach (stick buttons to a panel/group), Layer (front/back, layer number).\n• Two-finger pinch resizes. Drag dots reshape buttons and panels; delete a point or Reset shape.\n• Exact numbers for size/position/rotation, increment steps, and a fine low-sensitivity move mode.\n• Color RGB, fill, border amount and thickness per border.\n• Groups: move a whole group or one part, ungroup. Panels start small at top center, ungrounded.\n• Undo / Redo, Duplicate, Rename, Preview, Save, Import/Export. Autosaves.",
    "14. Putting it together" to "Typical recipes:\n• Auto-collect: Pick the button, Watch.\n• Copy my routine: Record, then Run script or Watch.\n• Timed loop: write a Script with LOOP/WAIT.\n• Smart bot: a mini-app with while/if, found(), tapFound(), and overloaded() to back off.\n• Custom control panel: Code tab BUTTONs that run SCAN_ONCE / TAP_XY.",
    "Troubleshooting" to "• Nothing pressed: Touch must be READY and Capture ON.\n• Not found: lower Match strictness or re-pick a tighter box, add +Context.\n• Wrong spot: Press offset.\n• Boxes missing: turn on the Bounding Boxes switch.\n• Mini-app error: Run view output shows the line; Code tab shows syntax errors in red.\n• Phone hot/laggy: check Perf tab, lower importance, or turn modules off."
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
