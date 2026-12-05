package com.virtualtouch.studio.perf

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import java.io.File

data class PerfSnap(
    val appCpu: Float = 0f,      // % of whole-device CPU capacity used by this app
    val sysCpu: Float = -1f,     // -1 = Android blocks reading it
    val gpu: Float = -1f,        // -1 = not readable on this device
    val memFreePct: Float = 100f,
    val appMemMb: Float = 0f,
    val tempC: Float = 0f,
    val thermal: Int = 0,
    val battery: Int = 0,
    val lagMs: Long = 0,
    val level: Int = 0,          // 0 ok, 1 high, 2 overload
    val reason: String = ""
)

class PerfMonitor(private val ctx: Context) {
    val snap = mutableStateOf(PerfSnap())
    val cpuHist = mutableStateListOf<Float>()
    val lagHist = mutableStateListOf<Float>()

    private val handler = Handler(Looper.getMainLooper())
    private val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private var running = false
    private var scheduledAt = 0L
    private var lastCpu = 0L
    private var lastWall = 0L
    private var lastSys: LongArray? = null
    private var listener: ((PerfSnap) -> Unit)? = null
    private var gpuPath: String? = null
    private var gpuTried = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val lag = (SystemClock.uptimeMillis() - scheduledAt).coerceAtLeast(0L)
            sample(lag)
            scheduledAt = SystemClock.uptimeMillis() + 1000L
            handler.postDelayed(this, 1000L)
        }
    }

    fun start(onSample: (PerfSnap) -> Unit) {
        if (running) return
        listener = onSample
        running = true
        lastCpu = Process.getElapsedCpuTime()
        lastWall = SystemClock.elapsedRealtime()
        scheduledAt = SystemClock.uptimeMillis() + 1000L
        handler.postDelayed(tick, 1000L)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }

    private fun readSys(): Float = try {
        val line = File("/proc/stat").bufferedReader().use { it.readLine() }
        val p = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (p.size < 5) -1f else {
            val idle = p[3] + p[4]
            val total = p.sum()
            val prev = lastSys
            lastSys = longArrayOf(idle, total)
            if (prev == null || total - prev[1] <= 0) -1f
            else ((1f - (idle - prev[0]).toFloat() / (total - prev[1])) * 100f).coerceIn(0f, 100f)
        }
    } catch (_: Exception) { -1f }

    private fun readGpu(): Float {
        if (!gpuTried) {
            gpuTried = true
            gpuPath = listOf(
                "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
                "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
                "/sys/kernel/gpu/gpu_busy",
                "/sys/devices/platform/gpu/gpu_busy"
            ).firstOrNull { runCatching { File(it).readText().isNotBlank() }.getOrDefault(false) }
        }
        val path = gpuPath ?: return -1f
        return try { Regex("\\d+").find(File(path).readText())?.value?.toFloat() ?: -1f } catch (_: Exception) { -1f }
    }

    private fun sample(lag: Long) {
        val cpuNow = Process.getElapsedCpuTime()
        val wall = SystemClock.elapsedRealtime()
        val appCpu = ((cpuNow - lastCpu) * 100f / (wall - lastWall).coerceAtLeast(1L) / cores).coerceIn(0f, 100f)
        lastCpu = cpuNow
        lastWall = wall

        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val memFree = if (mi.totalMem > 0) mi.availMem * 100f / mi.totalMem else 100f
        val appMem = (Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() } + Debug.getNativeHeapAllocatedSize()) / 1048576f

        val bat: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = (bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val lvl = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus else 0

        val sys = readSys()
        val gpu = readGpu()

        var level = 0
        val why = ArrayList<String>()
        fun flag(l: Int, m: String) { if (l > level) level = l; why += m }
        if (appCpu >= 35f) flag(2, "app CPU ${appCpu.toInt()}%") else if (appCpu >= 20f) flag(1, "app CPU ${appCpu.toInt()}%")
        if (sys >= 92f) flag(2, "system CPU ${sys.toInt()}%") else if (sys >= 80f) flag(1, "system CPU ${sys.toInt()}%")
        if (gpu >= 92f) flag(2, "GPU ${gpu.toInt()}%") else if (gpu >= 75f) flag(1, "GPU ${gpu.toInt()}%")
        if (mi.lowMemory || memFree < 8f) flag(2, "low memory") else if (memFree < 15f) flag(1, "memory ${memFree.toInt()}% free")
        if (temp >= 44f || thermal >= 3) flag(2, "hot ${temp}°C") else if (temp >= 41f || thermal >= 2) flag(1, "warm ${temp}°C")
        if (lag >= 150L) flag(2, "UI lag ${lag}ms") else if (lag >= 60L) flag(1, "UI lag ${lag}ms")

        val s = PerfSnap(appCpu, sys, gpu, memFree, appMem, temp, thermal, lvl, lag, level, why.joinToString(", "))
        snap.value = s
        cpuHist.add(appCpu); if (cpuHist.size > 60) cpuHist.removeAt(0)
        lagHist.add(lag.toFloat()); if (lagHist.size > 60) lagHist.removeAt(0)
        listener?.invoke(s)
    }
}
