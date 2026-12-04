package com.virtualtouch.studio.service

import com.virtualtouch.studio.model.MacroRepo
import com.virtualtouch.studio.vision.MacroMatcher
import kotlinx.coroutines.delay

/**
 * Tiny command language for timers, loops and virtual touches.
 *
 *  TAP x y            PRESS/HOLD x y ms       SWIPE x1 y1 x2 y2 ms
 *  WAIT 500ms|2s      LOOP [n] ... END        WAIT_FOR "name or text" [timeout]
 *  TAP_FOUND "name or text" [holdMs]          LOG text      STOP      # comment
 *  Coordinates are pixels (540) or percent (50%).
 */
sealed class ScriptOp {
    data class Press(val x: String, val y: String, val ms: Long) : ScriptOp()
    data class Swipe(val x1: String, val y1: String, val x2: String, val y2: String, val ms: Long) : ScriptOp()
    data class Wait(val ms: Long) : ScriptOp()
    data class Loop(val count: Int) : ScriptOp()
    object End : ScriptOp()
    data class WaitFor(val target: String, val timeoutMs: Long) : ScriptOp()
    data class TapFound(val target: String, val ms: Long) : ScriptOp()
    data class Log(val text: String) : ScriptOp()
    object Stop : ScriptOp()
}

object ScriptParser {
    private fun tokens(line: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        for (c in line) when {
            c == '"' -> quoted = !quoted
            c.isWhitespace() && !quoted -> if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
            else -> cur.append(c)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    fun duration(s: String?, def: Long): Long {
        if (s == null) return def
        val t = s.lowercase()
        return when {
            t.endsWith("ms") -> t.dropLast(2).toDoubleOrNull()?.toLong()
            t.endsWith("s") -> t.dropLast(1).toDoubleOrNull()?.times(1000)?.toLong()
            t.endsWith("m") -> t.dropLast(1).toDoubleOrNull()?.times(60000)?.toLong()
            else -> t.toDoubleOrNull()?.toLong()
        } ?: def
    }

    private fun isPos(s: String?) = s != null && s.removeSuffix("%").toFloatOrNull() != null

    fun parse(src: String): Pair<List<ScriptOp>, List<String>> {
        val ops = ArrayList<ScriptOp>()
        val errors = ArrayList<String>()
        var depth = 0
        src.lines().forEachIndexed { i, raw ->
            val line = raw.substringBefore("#").substringBefore("//").trim()
            if (line.isEmpty()) return@forEachIndexed
            val t = tokens(line)
            val n = i + 1
            val a = t.drop(1)
            when (t[0].uppercase()) {
                "TAP", "PRESS", "HOLD" -> if (a.size >= 2 && isPos(a[0]) && isPos(a[1])) {
                    val def = if (t[0].uppercase() == "HOLD") 700L else 70L
                    ops += ScriptOp.Press(a[0], a[1], duration(a.getOrNull(2), def))
                } else errors += "Line $n: ${t[0]} x y [ms]"
                "SWIPE" -> if (a.size >= 4 && a.take(4).all { isPos(it) }) ops += ScriptOp.Swipe(a[0], a[1], a[2], a[3], duration(a.getOrNull(4), 300L))
                else errors += "Line $n: SWIPE x1 y1 x2 y2 [ms]"
                "WAIT", "SLEEP", "DELAY" -> if (a.isNotEmpty()) ops += ScriptOp.Wait(duration(a[0], 500L)) else errors += "Line $n: WAIT time"
                "LOOP", "REPEAT" -> { depth++; ops += ScriptOp.Loop(a.firstOrNull()?.toIntOrNull() ?: 0) }
                "END", "ENDLOOP" -> if (depth > 0) { depth--; ops += ScriptOp.End } else errors += "Line $n: END without LOOP"
                "WAIT_FOR" -> if (a.isNotEmpty()) ops += ScriptOp.WaitFor(a[0], duration(a.getOrNull(1), 10000L)) else errors += "Line $n: WAIT_FOR \"name\" [timeout]"
                "TAP_FOUND" -> if (a.isNotEmpty()) ops += ScriptOp.TapFound(a[0], duration(a.getOrNull(1), 70L)) else errors += "Line $n: TAP_FOUND \"name\" [ms]"
                "LOG" -> ops += ScriptOp.Log(line.substringAfter(' ', ""))
                "STOP" -> ops += ScriptOp.Stop
                else -> errors += "Line $n: unknown command '${t[0]}'"
            }
        }
        if (depth > 0) errors += "Missing END for $depth LOOP block(s)"
        return ops to errors
    }
}

class ScriptRunner(
    private val screenW: Int,
    private val screenH: Int,
    private val log: (String) -> Unit,
    private val press: suspend (Float, Float, Long) -> Boolean,
    private val swipe: suspend (Float, Float, Float, Float, Long) -> Boolean,
    private val locate: suspend (String) -> MacroMatcher.Match?
) {
    private fun px(v: String, total: Int): Float = if (v.endsWith("%")) v.dropLast(1).toFloat() / 100f * total else v.toFloat()

    suspend fun run(ops: List<ScriptOp>) {
        val loops = ArrayList<IntArray>() // [startPc, remaining(-1 = forever)]
        var pc = 0
        while (pc < ops.size) {
            when (val op = ops[pc]) {
                is ScriptOp.Press -> press(px(op.x, screenW), px(op.y, screenH), op.ms)
                is ScriptOp.Swipe -> swipe(px(op.x1, screenW), px(op.y1, screenH), px(op.x2, screenW), px(op.y2, screenH), op.ms)
                is ScriptOp.Wait -> delay(op.ms)
                is ScriptOp.Loop -> loops += intArrayOf(pc, if (op.count <= 0) -1 else op.count)
                ScriptOp.End -> {
                    val top = loops.lastOrNull()
                    if (top != null) {
                        if (top[1] > 0) top[1]--
                        if (top[1] == 0) loops.removeAt(loops.size - 1) else { pc = top[0] + 1; delay(30); continue }
                    }
                }
                is ScriptOp.WaitFor -> {
                    val end = System.currentTimeMillis() + op.timeoutMs
                    var found = false
                    while (System.currentTimeMillis() < end) {
                        if (locate(op.target) != null) { found = true; break }
                        delay(300)
                    }
                    log(if (found) "script: '${op.target}' appeared" else "script: timeout waiting for '${op.target}'")
                }
                is ScriptOp.TapFound -> {
                    val m = locate(op.target)
                    if (m != null) press(m.x + m.step.offsetX, m.y + m.step.offsetY, op.ms) else log("script: '${op.target}' not on screen")
                }
                is ScriptOp.Log -> log("script: ${op.text}")
                ScriptOp.Stop -> return
            }
            delay(15)
            pc++
        }
    }
}
