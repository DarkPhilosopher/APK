package com.virtualtouch.studio.vision

import android.graphics.Bitmap
import android.graphics.Rect
import com.virtualtouch.studio.model.MacroStep
import com.virtualtouch.studio.model.MacroRepo
import com.virtualtouch.studio.model.OcrDetectedBox
import com.virtualtouch.studio.model.VisionAnchor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Pixel snapshot of one screen frame, with cached box-averaged downscales. */
class FrameData(val bitmap: Bitmap) {
    val w = bitmap.width
    val h = bitmap.height
    val px = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
    private val scaledCache = HashMap<Int, IntArray>()

    fun scaled(s: Int): IntArray = if (s == 1) px else scaledCache.getOrPut(s) { TemplateMatcher.downscale(px, w, h, s) }
}

object TemplateMatcher {
    data class Hit(val left: Int, val top: Int, val w: Int, val h: Int, val score: Float) {
        val cx: Float get() = left + w / 2f
        val cy: Float get() = top + h / 2f
    }

    fun downscale(src: IntArray, w: Int, h: Int, s: Int): IntArray {
        val ow = w / s
        val oh = h / s
        val out = IntArray(ow * oh)
        val n = s * s
        for (y in 0 until oh) for (x in 0 until ow) {
            var r = 0; var g = 0; var b = 0
            for (yy in 0 until s) {
                val row = (y * s + yy) * w + x * s
                for (xx in 0 until s) {
                    val p = src[row + xx]
                    r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
                }
            }
            out[y * ow + x] = ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
        }
        return out
    }

    private fun diff(a: Int, b: Int): Int {
        val dr = ((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)
        val dg = ((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return (if (dr < 0) -dr else dr) + (if (dg < 0) -dg else dg) + (if (db < 0) -db else db)
    }

    /** Coarse-to-fine colour template search. Returns up to [maxHits] separated hits >= [threshold]. */
    fun find(frame: FrameData, tpl: Bitmap, threshold: Float, region: Rect? = null, maxHits: Int = 5): List<Hit> {
        val tw = tpl.width
        val th = tpl.height
        if (tw < 8 || th < 8 || tw > frame.w || th > frame.h) return emptyList()
        val tpx = IntArray(tw * th).also { tpl.getPixels(it, 0, tw, 0, 0, tw, th) }
        val s = when { min(tw, th) >= 64 -> 4; min(tw, th) >= 32 -> 2; else -> 1 }
        val cw = frame.w / s
        val ctw = tw / s
        val cth = th / s
        if (ctw < 2 || cth < 2) return emptyList()
        val cf = frame.scaled(s)
        val ct = if (s == 1) tpx else downscale(tpx, tw, th, s)

        val reg = region ?: Rect(0, 0, frame.w, frame.h)
        val x0 = max(0, reg.left / s)
        val y0 = max(0, reg.top / s)
        val x1 = min(cw - ctw, (reg.right / s) - ctw)
        val y1 = min(frame.h / s - cth, (reg.bottom / s) - cth)
        if (x1 < x0 || y1 < y0) return emptyList()

        val step = max(1, sqrt(ctw * cth / 150.0).toInt())
        val sxs = ArrayList<Int>(); val sys = ArrayList<Int>()
        var yy = 0
        while (yy < cth) { var xx = 0; while (xx < ctw) { sxs += xx; sys += yy; xx += step }; yy += step }
        val n = sxs.size
        val tIdx = IntArray(n) { sys[it] * ctw + sxs[it] }
        val tVal = IntArray(n) { ct[tIdx[it]] }
        val fOff = IntArray(n) { sys[it] * cw + sxs[it] }

        val coarseThr = max(0.5f, threshold - 0.12f)
        val limit = ((1f - coarseThr) * 765f * n).toInt()
        val gw = x1 - x0 + 1
        val gh = y1 - y0 + 1
        val scores = FloatArray(gw * gh)
        for (gy in 0 until gh) for (gx in 0 until gw) {
            val base = (y0 + gy) * cw + (x0 + gx)
            var sum = 0
            var i = 0
            while (i < n) {
                sum += diff(cf[base + fOff[i]], tVal[i])
                if (sum > limit) break
                i++
            }
            if (sum <= limit) scores[gy * gw + gx] = 1f - sum / (765f * n)
        }

        val hits = ArrayList<Hit>()
        repeat(maxHits) {
            var bi = -1; var bs = coarseThr
            for (i in scores.indices) if (scores[i] >= bs) { bs = scores[i]; bi = i }
            if (bi < 0) return@repeat
            val gx = bi % gw
            val gy = bi / gw
            for (sy in max(0, gy - cth / 2)..min(gh - 1, gy + cth / 2)) for (sx in max(0, gx - ctw / 2)..min(gw - 1, gx + ctw / 2)) scores[sy * gw + sx] = 0f
            refine(frame, tpx, tw, th, (x0 + gx) * s, (y0 + gy) * s, s, reg)?.let { if (it.score >= threshold) hits += it }
        }
        return hits.sortedByDescending { it.score }
    }

    private fun refine(frame: FrameData, tpx: IntArray, tw: Int, th: Int, cx: Int, cy: Int, s: Int, reg: Rect): Hit? {
        val step = max(1, sqrt(tw * th / 400.0).toInt())
        val xs = ArrayList<Int>(); val ys = ArrayList<Int>()
        var y = 0
        while (y < th) { var x = 0; while (x < tw) { xs += x; ys += y; x += step }; y += step }
        val n = xs.size
        var best = Int.MAX_VALUE
        var bx = cx; var by = cy
        for (dy in -s..s) for (dx in -s..s) {
            val px = cx + dx; val py = cy + dy
            if (px < 0 || py < 0 || px + tw > frame.w || py + th > frame.h) continue
            var sum = 0
            var i = 0
            while (i < n) {
                sum += diff(frame.px[(py + ys[i]) * frame.w + px + xs[i]], tpx[ys[i] * tw + xs[i]])
                if (sum >= best) break
                i++
            }
            if (sum < best) { best = sum; bx = px; by = py }
        }
        if (best == Int.MAX_VALUE) return null
        return Hit(bx, by, tw, th, 1f - best / (765f * n))
    }
}

object MacroMatcher {
    data class Match(val step: MacroStep, val x: Float, val y: Float, val score: Float, val box: Rect)

    private fun regionOf(step: MacroStep, frame: FrameData) = Rect(
        (step.regionL * frame.w).toInt(), (step.regionT * frame.h).toInt(),
        (step.regionR * frame.w).toInt(), (step.regionB * frame.h).toInt()
    )

    fun evaluate(step: MacroStep, frame: FrameData, ocr: List<OcrDetectedBox>): Match? {
        val region = regionOf(step, frame)
        val tpl = MacroRepo.loadImage(step.imageFile)
        val candidates: List<Match> = when {
            tpl != null -> TemplateMatcher.find(frame, tpl, step.threshold, region)
                .map { Match(step, it.cx, it.cy, it.score, Rect(it.left, it.top, it.left + it.w, it.top + it.h)) }
            step.text.isNotBlank() -> ocr.filter { it.text.contains(step.text, true) && region.contains(it.centerX.toInt(), it.centerY.toInt()) }
                .map { Match(step, it.centerX, it.centerY, 1f, Rect(it.left.toInt(), it.top.toInt(), it.right.toInt(), it.bottom.toInt())) }
            else -> emptyList()
        }
        return candidates.firstOrNull { c ->
            if (step.anchors.isEmpty()) true
            else {
                val found = step.anchors.map { anchorNear(it, c, frame, ocr) }
                if (step.requireAllAnchors) found.all { it } else found.any { it }
            }
        }
    }

    private fun anchorNear(a: VisionAnchor, c: Match, frame: FrameData, ocr: List<OcrDetectedBox>): Boolean {
        if (a.text.isNotBlank()) {
            return ocr.any { it.text.contains(a.text, true) && hypot(it.centerX - c.x, it.centerY - c.y) <= a.maxDistPx && !(it.centerX.toInt() in c.box.left..c.box.right && it.centerY.toInt() in c.box.top..c.box.bottom) }
        }
        val bmp = MacroRepo.loadImage(a.imageFile) ?: return true
        val d = a.maxDistPx.toInt() + max(bmp.width, bmp.height) / 2
        val r = Rect((c.x - d).toInt().coerceAtLeast(0), (c.y - d).toInt().coerceAtLeast(0), (c.x + d).toInt().coerceAtMost(frame.w), (c.y + d).toInt().coerceAtMost(frame.h))
        return TemplateMatcher.find(frame, bmp, 0.85f, r, 1).any { hypot(it.cx - c.x, it.cy - c.y) <= a.maxDistPx }
    }
}
