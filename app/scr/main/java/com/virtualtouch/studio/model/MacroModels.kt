package com.virtualtouch.studio.model

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Something that must be visible near the target (text or a cropped image). */
@Serializable
data class VisionAnchor(
    val id: String,
    val text: String = "",
    val imageFile: String = "",
    val dx: Float = 0f,
    val dy: Float = 0f,
    val maxDistPx: Float = 350f
)

@Serializable
data class MacroStep(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val imageFile: String = "",
    val text: String = "",
    val threshold: Float = 0.9f,
    val action: String = "PRESS", // PRESS | SWIPE | NONE (legacy: TAP, LONG_PRESS, SWIPE_UP/DOWN/LEFT/RIGHT)
    val holdMs: Long = 70L,
    val swipeDx: Float = 0f,
    val swipeDy: Float = 0f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val cooldownMs: Long = 2000L,
    val maxFires: Int = 0,
    val regionL: Float = 0f,
    val regionT: Float = 0f,
    val regionR: Float = 1f,
    val regionB: Float = 1f,
    val srcX: Float = 0f,
    val srcY: Float = 0f,
    val anchors: List<VisionAnchor> = emptyList(),
    val requireAllAnchors: Boolean = true
)

@Serializable
data class MacroProject(
    val steps: List<MacroStep> = emptyList(),
    val ordered: Boolean = false,
    val loop: Boolean = true,
    val script: String = ""
)

object MacroRepo {
    val project = mutableStateOf(MacroProject())
    val selectedId = mutableStateOf<String?>(null)

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val cache = ConcurrentHashMap<String, Bitmap>()
    private var root: File? = null
    private var loaded = false

    fun init(context: Context) {
        if (loaded) return
        root = context.applicationContext.filesDir
        File(root, "macro_images").mkdirs()
        val f = File(root, "vts_macro.json")
        if (f.exists()) runCatching { project.value = json.decodeFromString<MacroProject>(f.readText()) }
        loaded = true
    }

    private fun save() {
        val r = root ?: return
        runCatching { File(r, "vts_macro.json").writeText(json.encodeToString(project.value)) }
    }

    fun setProject(p: MacroProject) { project.value = p; save() }

    fun update(id: String, f: (MacroStep) -> MacroStep) =
        setProject(project.value.copy(steps = project.value.steps.map { if (it.id == id) f(it) else it }))

    fun add(step: MacroStep) {
        setProject(project.value.copy(steps = project.value.steps + step))
        selectedId.value = step.id
    }

    fun remove(id: String) {
        val step = project.value.steps.firstOrNull { it.id == id } ?: return
        (listOf(step.imageFile) + step.anchors.map { it.imageFile }).filter { it.isNotBlank() }.forEach { deleteImage(it) }
        setProject(project.value.copy(steps = project.value.steps.filter { it.id != id }))
        if (selectedId.value == id) selectedId.value = null
    }

    fun move(id: String, delta: Int) {
        val list = project.value.steps.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in list.indices) return
        val item = list.removeAt(i)
        list.add(j, item)
        setProject(project.value.copy(steps = list))
    }

    fun selected(): MacroStep? = project.value.steps.firstOrNull { it.id == selectedId.value }

    fun saveImage(bitmap: Bitmap): String {
        val name = "img_${System.currentTimeMillis()}_${(0..9999).random()}.png"
        val r = root ?: return ""
        runCatching { File(r, "macro_images/$name").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        cache[name] = bitmap
        return name
    }

    fun loadImage(name: String): Bitmap? {
        if (name.isBlank()) return null
        cache[name]?.let { return it }
        val r = root ?: return null
        val bmp = runCatching { BitmapFactory.decodeFile(File(r, "macro_images/$name").path) }.getOrNull() ?: return null
        cache[name] = bmp
        return bmp
    }

    private fun deleteImage(name: String) {
        cache.remove(name)
        root?.let { File(it, "macro_images/$name").delete() }
    }
}
