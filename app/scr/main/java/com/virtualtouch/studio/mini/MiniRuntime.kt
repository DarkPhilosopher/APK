package com.virtualtouch.studio.mini

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import com.virtualtouch.studio.service.TouchOverlayService
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Collections

@Serializable
data class MiniAppDef(
    val id: String,
    val name: String,
    val code: String,
    val autoStart: Boolean = false,
    val priority: Int = 2
)

@Serializable
data class MiniAppsFile(val apps: List<MiniAppDef> = emptyList())

class UiItem(val kind: String, val text: String, val fn: Fn?)

class MiniSession(val id: String) {
    @Volatile var stopped = false
    val ui = mutableStateOf<List<UiItem>>(emptyList())
    val log = mutableStateListOf<String>()
    val threads: MutableList<Thread> = Collections.synchronizedList(ArrayList())
    lateinit var interp: Interp
}

object MiniRepo {
    val apps = mutableStateOf<List<MiniAppDef>>(emptyList())
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private var file: File? = null
    private var loaded = false

    val EXAMPLES = listOf(
        "Tap demo" to "var n = 0\ntext(\"Tap demo\")\nbutton(\"Tap center x3\") {\n    repeat(3) {\n        tap(\"50%\", \"50%\")\n        n += 1\n        sleep(400)\n    }\n    println(\"taps so far: \$n\")\n}\nbutton(\"Swipe up\") {\n    swipe(\"50%\", \"80%\", \"50%\", \"25%\", 300)\n}",
        "Wait & tap" to "text(\"Waits for 'Accept' then taps it\")\nwhile (true) {\n    if (found(\"Accept\")) {\n        tapFound(\"Accept\")\n        println(\"tapped Accept\")\n        sleep(2000)\n    }\n    sleep(500)\n}",
        "Perf guard" to "text(\"Pauses OCR when the phone is overloaded\")\nwhile (true) {\n    if (overloaded()) {\n        println(\"overload! cpu=\" + cpu() + \" temp=\" + temp())\n        module(\"ocr\", false)\n        sleep(10000)\n        module(\"ocr\", true)\n    }\n    sleep(2000)\n}"
    )

    fun init(context: Context) {
        if (loaded) return
        file = File(context.applicationContext.filesDir, "vts_miniapps.json")
        file?.takeIf { it.exists() }?.let { f -> runCatching { apps.value = json.decodeFromString<MiniAppsFile>(f.readText()).apps } }
        loaded = true
    }

    private fun save() { file?.let { runCatching { it.writeText(json.encodeToString(MiniAppsFile(apps.value))) } } }

    fun upsert(a: MiniAppDef) {
        apps.value = if (apps.value.any { it.id == a.id }) apps.value.map { if (it.id == a.id) a else it } else apps.value + a
        save()
    }

    fun remove(id: String) { apps.value = apps.value.filter { it.id != id }; save() }

    fun newApp(): MiniAppDef = MiniAppDef("m${System.currentTimeMillis()}", "App ${apps.value.size + 1}", EXAMPLES[0].second).also { upsert(it) }
}

/** Runs several mini-apps at once; each in its own thread with its own UI and log. */
class MiniRuntime(private val service: TouchOverlayService) {
    val sessions = mutableStateMapOf<String, MiniSession>()

    fun isRunning(id: String) = sessions.containsKey(id)

    fun start(id: String) {
        if (isRunning(id)) return
        val def = MiniRepo.apps.value.firstOrNull { it.id == id } ?: return
        val s = MiniSession(id)
        val host = object : MiniHost {
            override fun print(s2: String) { s.log.add(0, s2); if (s.log.size > 80) s.log.removeAt(s.log.size - 1); service.log("[${def.name}] $s2") }
            override fun addText(s2: String) { s.ui.value = s.ui.value + UiItem("text", s2, null) }
            override fun addButton(label: String, fn: Fn) { s.ui.value = s.ui.value + UiItem("button", label, fn) }
            override fun clearUi() { s.ui.value = emptyList() }
            override fun device(name: String, args: List<Any?>): Any? = service.miniDevice(name, args)
        }
        s.interp = Interp(host) { s.stopped }
        sessions[id] = s
        spawn(s) { s.interp.run(def.code) }
        service.log("Mini-app '${def.name}' started.")
    }

    private fun spawn(s: MiniSession, body: () -> Unit) {
        val t = Thread {
            try { body() }
            catch (_: StopEx) { }
            catch (e: MiniError) { s.log.add(0, "✖ ${e.message}") }
            catch (e: Exception) { s.log.add(0, "✖ ${e.message ?: e.javaClass.simpleName}") }
        }
        t.isDaemon = true
        s.threads += t
        t.start()
    }

    fun click(id: String, fn: Fn) {
        val s = sessions[id] ?: return
        spawn(s) { s.interp.callFn(fn, emptyList()) }
    }

    fun stop(id: String) {
        val s = sessions.remove(id) ?: return
        s.stopped = true
        s.threads.toList().forEach { it.interrupt() }
        service.log("Mini-app stopped.")
    }

    fun stopAll() = sessions.keys.toList().forEach { stop(it) }
}
