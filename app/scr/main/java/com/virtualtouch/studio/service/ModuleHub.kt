package com.virtualtouch.studio.service

import androidx.compose.runtime.mutableStateOf
import com.virtualtouch.studio.mini.MiniRepo
import com.virtualtouch.studio.perf.PerfSnap

class ModuleDef(val id: String, val name: String, val priority: Int, val isOn: () -> Boolean, val setOn: (Boolean) -> Unit)

/** Lists everything that can be switched on/off, and sheds the least important when the phone is overloaded. */
class ModuleHub(private val service: TouchOverlayService) {
    val autoShed = mutableStateOf(true)
    val shed = mutableStateOf<List<String>>(emptyList())
    val throttle = mutableStateOf(1f)
    private var hot = 0
    private var cool = 0

    fun modules(): List<ModuleDef> {
        val s = service
        val list = ArrayList<ModuleDef>()
        list += ModuleDef("boxes", "Bounding boxes overlay", 1, { s.settings.value.showBoundingBoxes }) { on -> s.settings.value = s.settings.value.copy(showBoundingBoxes = on) }
        list += ModuleDef("ocr", "OCR text scanning", 4, { s.settings.value.ocrEnabled }) { on -> s.settings.value = s.settings.value.copy(ocrEnabled = on) }
        list += ModuleDef("watch", "Macro watcher", 5, { s.macro.watching.value }) { on -> if (on) s.macro.startWatch() else s.macro.stopWatch() }
        MiniRepo.apps.value.forEach { a -> list += ModuleDef("app:${a.id}", "App: ${a.name}", a.priority, { s.minis.isRunning(a.id) }) { on -> if (on) s.minis.start(a.id) else s.minis.stop(a.id) } }
        return list
    }

    fun find(name: String): ModuleDef? = modules().firstOrNull { it.id.equals(name, true) || it.name.equals(name, true) || it.name.equals("App: $name", true) }

    fun onSample(snap: PerfSnap) {
        throttle.value = when (snap.level) { 0 -> 1f; 1 -> 1.5f; else -> 3f }
        if (!autoShed.value) return
        if (snap.level >= 2) { hot++; cool = 0 } else if (snap.level == 0) { cool++; hot = 0 } else { hot = 0 }
        if (hot >= 3) {
            hot = 0
            val victim = modules().filter { it.isOn() && it.id !in shed.value }.minByOrNull { it.priority }
            if (victim != null) {
                victim.setOn(false)
                shed.value = shed.value + victim.id
                service.log("OVERLOAD (${snap.reason}) -> paused '${victim.name}'")
            }
        }
        if (cool >= 10 && shed.value.isNotEmpty()) {
            cool = 0
            val id = shed.value.last()
            shed.value = shed.value.dropLast(1)
            modules().firstOrNull { it.id == id }?.let { it.setOn(true); service.log("Load normal -> resumed '${it.name}'") }
        }
    }
}
