package com.example.ballsortbot

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Finds tubes wherever the game has put them. It learns the edges that all hand-drawn tubes
 * share (glass walls, rim, bottom - not the balls), then searches the screen for that outline.
 * No Android imports here.
 */

/** What a tube looks like. Offsets are screenshot pixels from the box's top-left corner. */
class TubeShape(
    val cap: Int,
    val width: Int,
    val height: Int,
    val slots: IntArray,     // x,y pairs, bottom first
    val points: IntArray     // x,y,kind triples; kind 1 = side edge, 2 = top/bottom edge
)

object TubeFinder {
    private const val STEP = 2                  // search on a half-size picture
    private const val EDGE = 14                 // brightness change that counts as an edge
    private const val MIN_SCORE = 0.68

    private class Edges(val w: Int, val h: Int, val map: ByteArray)

    private fun edges(pix: IntArray, bw: Int, bh: Int): Edges {
        val w = bw / STEP
        val h = bh / STEP
        val lum = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val p = pix[y * STEP * bw + x * STEP]
            lum[y * w + x] = (((p shr 16) and 0xFF) * 3 + ((p shr 8) and 0xFF) * 6 + (p and 0xFF)) / 10
        }
        val map = ByteArray(w * h)
        fun mark(x: Int, y: Int, bit: Int) {    // spread by one pixel so near misses count
            for (yy in max(0, y - 1)..min(h - 1, y + 1)) for (xx in max(0, x - 1)..min(w - 1, x + 1)) {
                val i = yy * w + xx
                map[i] = (map[i].toInt() or bit).toByte()
            }
        }
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = abs(lum[i + 1] - lum[i - 1])
            val gy = abs(lum[i + w] - lum[i - w])
            if (gx >= EDGE && gx >= gy) mark(x, y, 1)
            if (gy >= EDGE && gy > gx) mark(x, y, 2)
        }
        return Edges(w, h, map)
    }

    /** Learn the outline from the tubes of a layout that is lined up on this screenshot. */
    fun learn(pix: IntArray, bw: Int, bh: Int, layout: Layout): TubeShape? {
        val tubes = layout.tubes
        if (tubes.size < 2) return null
        val e = edges(pix, bw, bh)
        val tw = tubes.map { it.r - it.l }.sorted()[tubes.size / 2]
        val th = tubes.map { it.b - it.t }.sorted()[tubes.size / 2]
        val padX = tw * 15 / 100
        val padY = th / layout.cap * 35 / 100
        val need = max(2, (tubes.size * 8 + 9) / 10)
        val points = ArrayList<IntArray>()
        for (kind in 1..2) {
            val found = ArrayList<IntArray>()
            var dy = -padY
            while (dy <= th + padY) {
                var dx = -padX
                while (dx <= tw + padX) {
                    // Skip the middle of the tube, where the balls are.
                    val inside = dy > 0 && dy < th && abs(dx - tw / 2) < tw * 36 / 100
                    if (!inside) {
                        var hits = 0
                        for (t in tubes) {
                            val x = (t.l + dx) / STEP
                            val y = (t.t + dy) / STEP
                            if (x in 0 until e.w && y in 0 until e.h && e.map[y * e.w + x].toInt() and kind != 0) hits++
                        }
                        if (hits >= need) found.add(intArrayOf(dx, dy, kind))
                    }
                    dx += 4
                }
                dy += 4
            }
            // Thin out evenly so searching stays fast.
            val keep = min(found.size, 110)
            for (i in 0 until keep) points.add(found[i * found.size / keep])
        }
        if (points.size < 24) return null
        points.shuffle(java.util.Random(1))        // lets the search give up early on bad spots
        val first = tubes[0]
        val slots = IntArray(first.slots.size * 2)
        first.slots.forEachIndexed { i, s -> slots[2 * i] = s.x - first.l; slots[2 * i + 1] = s.y - first.t }
        val flat = IntArray(points.size * 3)
        points.forEachIndexed { i, p -> p.copyInto(flat, i * 3) }
        return TubeShape(layout.cap, tw, th, slots, flat)
    }

    private class Hit(val x: Int, val y: Int, val score: Double)

    private fun search(e: Edges, shape: TubeShape, scale: Double): List<Hit> {
        val n = shape.points.size / 3
        val px = IntArray(n) { (shape.points[3 * it] * scale / STEP).roundToInt() }
        val py = IntArray(n) { (shape.points[3 * it + 1] * scale / STEP).roundToInt() }
        val kind = IntArray(n) { shape.points[3 * it + 2] }
        val tw = (shape.width * scale / STEP).toInt()
        val th = (shape.height * scale / STEP).toInt()
        val allowed = (n * (1 - MIN_SCORE)).toInt()
        val hits = ArrayList<Hit>()
        for (y in 0 until e.h - th) {
            for (x in 0 until e.w - tw) {
                var miss = 0
                var i = 0
                while (i < n && miss <= allowed) {
                    val xx = x + px[i]
                    val yy = y + py[i]
                    if (xx < 0 || yy < 0 || xx >= e.w || yy >= e.h ||
                        e.map[yy * e.w + xx].toInt() and kind[i] == 0
                    ) miss++
                    i++
                }
                if (miss <= allowed) hits.add(Hit(x, y, 1.0 - miss.toDouble() / n))
            }
        }
        // Keep the best match in each place.
        hits.sortByDescending { it.score }
        val out = ArrayList<Hit>()
        for (h in hits) {
            if (out.none { abs(it.x - h.x) < tw * 8 / 10 && abs(it.y - h.y) < th * 7 / 10 }) out.add(h)
            if (out.size >= 30) break
        }
        if (out.isEmpty()) return out
        val floor = out[0].score * 0.8
        return out.filter { it.score >= floor }
    }

    /** The tubes on this screen as a layout, or null. Also copes with the game shrinking them. */
    fun find(pix: IntArray, bw: Int, bh: Int, shape: TubeShape): Layout? {
        val e = edges(pix, bw, bh)
        var scale = 1.0
        var hits = search(e, shape, 1.0)
        if (hits.size < 2 || hits.sumOf { it.score } / hits.size < 0.88) {
            for (s in doubleArrayOf(0.92, 0.85, 0.78, 0.7, 0.62, 1.08, 1.18)) {
                val other = search(e, shape, s)
                if (other.sumOf { it.score } > hits.sumOf { it.score } * 1.05) {
                    hits = other
                    scale = s
                }
            }
        }
        if (hits.size < 2) return null
        val w = (shape.width * scale).roundToInt()
        val h = (shape.height * scale).roundToInt()
        val layout = Layout(shape.cap)
        // Reading order: rows top to bottom, then left to right.
        var row = ArrayList<Hit>()
        fun flush() {
            for (hit in row.sortedBy { it.x }) {
                val left = hit.x * STEP
                val top = hit.y * STEP
                val tube = TubeBox(left, top, left + w, top + h)
                for (i in 0 until shape.slots.size / 2) {
                    tube.slots.add(Pt(left + (shape.slots[2 * i] * scale).roundToInt(),
                        top + (shape.slots[2 * i + 1] * scale).roundToInt()))
                }
                layout.tubes.add(tube)
            }
            row = ArrayList()
        }
        for (hit in hits.sortedBy { it.y }) {
            if (row.isNotEmpty() && (hit.y - row[0].y) * STEP > h / 2) flush()
            row.add(hit)
        }
        flush()
        return layout
    }
}
