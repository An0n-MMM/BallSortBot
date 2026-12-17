package com.example.ballsortbot

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

object Config {
    const val BOARD_TOP = 0.185       // ignore screen above this fraction (header); low enough to see a lifted ball
    const val BOARD_BOTTOM = 0.84     // ignore screen below this fraction (buttons, ad)
    const val SAT_MIN = 0.45
    const val VAL_MIN = 0.45
    const val COLOR_TOL = 45.0

    // Hidden ("?") balls are drawn as flat dark-purple discs. This is their colour.
    // If your theme draws them differently, change these three numbers.
    const val HIDDEN_R = 63
    const val HIDDEN_G = 49
    const val HIDDEN_B = 111
    const val HIDDEN_TOL = 26.0          // how close a pixel must be to count as a "?" disc
    const val HIDDEN_COLOR_TOL = 32.0    // colour-clustering tolerance on boards with hidden balls

    const val MAX_REPLANS = 6         // give up if the board keeps differing from the plan
    const val RELAUNCH_WAIT_MS = 6000L // AUTO mode: time for the game to load after reopening
    // Tap timing / re-read frequency now lives in Speed.kt (adjustable in the app).
}

class Board(
    val state: List<List<Int>>,          // each tube, bottom -> top. -1 = hidden ("?") ball
    val taps: List<Pair<Int, Int>>,      // tap point per tube
    val palette: List<IntArray>,
    val safe: Pair<Int, Int>,            // harmless point to tap for focus
    val cap: Int,
    val balanced: Boolean,               // colour counts look sane (see assignColors)
    val hasHidden: Boolean,              // at least one "?" ball is on the board
    val selected: Int = -1,              // tube that is raised (selected), or -1
    val layout: Layout? = null           // the hand-made layout this was read with
)

private class Slot(val x: Double, val y: Double, val cols: List<IntArray?>)

object Vision {
    private class Comp(val x0: Int, val y0: Int, val x1: Int, val y1: Int)

    /** Top edge of a row of tubes (y) and the x of each tube's rim. */
    private class Rim(val top: Int, val xs: List<Double>)

    /** rgb == null means a hidden "?" ball. */
    private class Ball(val cx: Double, val cy: Double, val rgb: IntArray?)

    private class Tube {
        val xs = ArrayList<Double>()
        val balls = ArrayList<Ball>()
        var cx = 0.0
    }

    /**
     * @param capHint tube capacity seen earlier in this level (0 = unknown). Keeps the
     *                capacity right even when no tube is full any more.
     */
    fun read(bmp: Bitmap, capHint: Int = 0): Board? {
        val bw = bmp.width
        val bh = bmp.height
        val pix = IntArray(bw * bh)
        bmp.getPixels(pix, 0, bw, 0, 0, bw, bh)
        return readPixels(pix, bw, bh, capHint)
    }

    /**
     * The big yellow/orange "Next" button on the level-complete screen, or null if that screen
     * isn't showing. Returns the tap point.
     */
    fun findNext(bmp: Bitmap): Pair<Int, Int>? {
        val bw = bmp.width
        val bh = bmp.height
        val pix = IntArray(bw * bh)
        bmp.getPixels(pix, 0, bw, 0, 0, bw, bh)
        return findNextPixels(pix, bw, bh)
    }

    fun findNextPixels(pix: IntArray, bw: Int, bh: Int): Pair<Int, Int>? {
        val s = 4
        val w = bw / s
        val h = bh / s
        val y0 = (h * 0.45).toInt()
        val y1 = (h * 0.85).toInt()
        val mask = BooleanArray(w * h)
        val nPix = s * s
        for (y in y0 until y1) {
            for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                for (dy in 0 until s) {
                    for (dx in 0 until s) {
                        val p = pix[(y * s + dy) * bw + (x * s + dx)]
                        r += (p shr 16) and 0xFF
                        g += (p shr 8) and 0xFF
                        b += p and 0xFF
                    }
                }
                r /= nPix
                g /= nPix
                b /= nPix
                mask[y * w + x] = r >= 215 && b <= 100 && g >= 80 && g <= r && r - b >= 130
            }
        }
        var best: Comp? = null
        var bestArea = 0
        for (c in blobs(mask, w, h, y0, y1, s)) {
            val cw = c.x1 - c.x0
            val ch = c.y1 - c.y0
            if (cw < 0.3 * bw || ch < 0.04 * bh) continue
            val ratio = cw.toDouble() / ch
            if (ratio < 1.8 || ratio > 5.5) continue
            if (cw * ch > bestArea) {
                bestArea = cw * ch
                best = c
            }
        }
        val b = best ?: return null
        return Pair((b.x0 + b.x1) / 2, (b.y0 + b.y1) / 2)
    }

    fun readPixels(pix: IntArray, bw: Int, bh: Int, capHint: Int = 0): Board? {
        val found = findComponents(pix, bw, bh)
        val all = ArrayList<Pair<Comp, Boolean>>()   // component, isHidden
        for (c in found.first) all.add(Pair(c, false))
        for (c in found.second) all.add(Pair(c, true))
        if (all.isEmpty()) return null

        // Ball diameter = median width of the tall-ish blobs. Tube caps / lids are flat
        // (wider than tall) so they must not take part in this.
        val tall = all.filter { (c, _) -> (c.y1 - c.y0) >= 0.8 * (c.x1 - c.x0) }
        if (tall.isEmpty()) return null
        val d = median(tall.map { (c, _) -> (c.x1 - c.x0).toDouble() })

        // --- balls (a blob may contain several touching balls stacked) ---
        val balls = ArrayList<Ball>()
        for ((c, isHidden) in all) {
            val cw = (c.x1 - c.x0).toDouble()
            val chh = (c.y1 - c.y0).toDouble()
            if (cw < 0.75 * d || cw > 1.3 * d) continue
            // A real ball (or stack) is at least about one ball tall. The orange cap / lid
            // that appears on a finished tube is a thin flat strip, so it is dropped here.
            if (chh < 0.8 * d) continue
            // floor(x + 0.25): a stack with a bit of junk stuck on top still counts correctly.
            val n = max(1, floor(chh / d + 0.25).toInt())
            val per = chh / n
            val pitch = if (per in 0.9 * d..1.12 * d) per else d
            val cx = (c.x0 + c.x1) / 2.0
            for (k in 0 until n) {
                // Balls sit on the tube bottom, so count up from the bottom of the blob.
                val cy = c.y1 - (k + 0.5) * pitch
                val rgb = if (isHidden) null else sampleColor(pix, bw, bh, cx, cy, d)
                balls.add(Ball(cx, cy, rgb))
            }
        }
        // --- a selected ball floats just above its tube: keep it out of the row/tube grouping ---
        val lifted = ArrayList<Ball>()
        val rims = findRims(pix, bw, bh, d)
        if (rims.isNotEmpty()) {
            val iter = balls.iterator()
            while (iter.hasNext()) {
                val b = iter.next()
                if (b.rgb != null && isLifted(b, rims, d)) {
                    lifted.add(b)
                    iter.remove()
                }
            }
        }
        if (balls.isEmpty()) return null

        // --- rows by y (stacks are contiguous, so a big gap = new row) ---
        balls.sortBy { it.cy }
        val rowsB = ArrayList<ArrayList<Ball>>()
        for (b in balls) {
            if (rowsB.isNotEmpty() && b.cy - rowsB.last().last().cy < d * 1.5) {
                rowsB.last().add(b)
            } else {
                rowsB.add(arrayListOf(b))
            }
        }

        // --- tubes by x inside each row ---
        val rows = ArrayList<List<Tube>>()
        for (rb in rowsB) {
            rb.sortBy { it.cx }
            val tubes = ArrayList<Tube>()
            for (b in rb) {
                if (tubes.isNotEmpty() && abs(b.cx - tubes.last().xs.last()) < d * 0.5) {
                    tubes.last().xs.add(b.cx)
                    tubes.last().balls.add(b)
                } else {
                    val t = Tube()
                    t.xs.add(b.cx)
                    t.balls.add(b)
                    tubes.add(t)
                }
            }
            for (t in tubes) {
                t.cx = t.xs.average()
                t.balls.sortBy { it.cy }   // top -> bottom
            }
            rows.add(tubes)
        }

        var defaultGap = Double.MAX_VALUE
        for (r in rows) for (i in 0 until r.size - 1) {
            defaultGap = min(defaultGap, r[i + 1].cx - r[i].cx)
        }
        if (defaultGap == Double.MAX_VALUE) defaultGap = d * 1.6

        // --- add empty tubes (rows are centred on the screen) ---
        val wHalf = bw / 2.0
        val slots = ArrayList<List<Slot>>()
        for (r in rows) {
            var s = Double.MAX_VALUE
            for (i in 0 until r.size - 1) s = min(s, r[i + 1].cx - r[i].cx)
            if (s == Double.MAX_VALUE) s = defaultGap
            val edge = min(r.first().cx, bw - r.last().cx)
            var n = Math.round((wHalf - edge) * 2.0 / s).toInt() + 1
            n = max(n, Math.round((r.last().cx - r.first().cx) / s).toInt() + 1)
            val rowY = r.flatMap { it.balls }.map { it.cy }.average()
            val row = ArrayList<Slot>()
            for (i in 0 until n) {
                val x = wHalf + (i - (n - 1) / 2.0) * s
                val m = r.firstOrNull { abs(it.cx - x) < s / 2.0 }
                val cols: List<IntArray?> = m?.balls?.reversed()?.map { it.rgb } ?: emptyList()
                row.add(Slot(x, rowY, cols))
            }
            slots.add(row)
        }

        // --- the lifted ball still belongs to its tube (it is that tube's top ball) ---
        var selected = -1
        for (b in lifted) {
            var bestRow = -1
            var bestDy = Double.MAX_VALUE
            for ((ri, row) in slots.withIndex()) {
                if (row.isEmpty()) continue
                val dy = row[0].y - b.cy
                if (dy > 0 && dy < bestDy) {
                    bestDy = dy
                    bestRow = ri
                }
            }
            if (bestRow < 0) continue
            @Suppress("UNCHECKED_CAST")
            val row = slots[bestRow] as ArrayList<Slot>
            var bestCol = -1
            var bestDx = Double.MAX_VALUE
            for ((ci, sl) in row.withIndex()) {
                val dx = abs(sl.x - b.cx)
                if (dx < bestDx) {
                    bestDx = dx
                    bestCol = ci
                }
            }
            if (bestCol < 0 || bestDx > 0.6 * d) continue
            val old = row[bestCol]
            row[bestCol] = Slot(old.x, old.y, old.cols + listOf(b.rgb))
            var flat = bestCol
            for (ri in 0 until bestRow) flat += slots[ri].size
            selected = flat
        }

        // --- flatten + colour ids ---
        val taps = ArrayList<Pair<Int, Int>>()
        val raw = ArrayList<IntArray?>()
        val shape = ArrayList<Int>()
        for (row in slots) for (sl in row) {
            taps.add(Pair(sl.x.toInt(), sl.y.toInt()))
            shape.add(sl.cols.size)
            raw.addAll(sl.cols)
        }
        val cap = max(shape.max(), capHint)
        val hasHidden = raw.any { it == null }
        val known = raw.filterNotNull()
        val assigned = assignColors(known, cap, hasHidden, raw.size)
        val ids = assigned.first
        val state = ArrayList<List<Int>>()
        var k = 0      // position in raw
        var ki = 0     // position among the known (coloured) balls
        for (n in shape) {
            val tube = ArrayList<Int>()
            for (j in 0 until n) {
                tube.add(if (raw[k + j] == null) -1 else ids[ki++])
            }
            k += n
            state.add(tube)
        }

        val safe = if (slots.size >= 2) {
            Pair(bw / 2, ((slots[0][0].y + slots[1][0].y) / 2.0).toInt())
        } else {
            Pair(bw / 2, (bh * 0.19).toInt())
        }
        return Board(state, taps, assigned.second, safe, cap, assigned.third, hasHidden, selected)
    }

    // ---------------------------------------------------------------------
    // Selected-ball detection: the lifted ball hovers just above the rim of its tube.

    private fun isLav(p: Int): Boolean {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        if (mx == 0 || b != mx) return false
        val v = mx / 255.0
        val sat = (mx - mn).toDouble() / mx
        return v >= 0.40 && v <= 0.90 && sat >= 0.10 && sat <= 0.42
    }

    /** The straight top edge of each tube's glass: a lavender horizontal line about one tube wide. */
    private fun findRims(pix: IntArray, bw: Int, bh: Int, d: Double): List<Rim> {
        val yStart = (bh * 0.10).toInt()
        val yEnd = (bh * Config.BOARD_BOTTOM).toInt()
        val out = ArrayList<Rim>()
        var lastHitY = -100
        var y = yStart
        while (y < yEnd) {
            val xs = ArrayList<Double>()
            var x = 0
            while (x < bw) {
                if (isLav(pix[y * bw + x])) {
                    val s = x
                    while (x < bw && isLav(pix[y * bw + x])) x++
                    val len = x - s
                    if (len >= 0.9 * d && len <= 1.7 * d) xs.add((s + x - 1) / 2.0)
                } else {
                    x++
                }
            }
            if (xs.isNotEmpty()) {
                if (y - lastHitY > 6) out.add(Rim(y, xs))   // first line of a new rim
                lastHitY = y
            }
            y += 2
        }
        return out
    }

    private fun isLifted(b: Ball, rims: List<Rim>, d: Double): Boolean {
        val bottom = b.cy + 0.5 * d
        for (r in rims) {
            val gap = r.top - bottom
            if (gap >= -0.1 * d && gap <= 0.6 * d && r.xs.any { abs(it - b.cx) < 0.35 * d }) return true
        }
        return false
    }

    // ---------------------------------------------------------------------
    /** Returns (coloured blobs, hidden "?" disc blobs). */
    private fun findComponents(pix: IntArray, bw: Int, bh: Int): Pair<List<Comp>, List<Comp>> {
        val s = 4
        val w = bw / s
        val h = bh / s
        val y0 = (h * Config.BOARD_TOP).toInt()
        val y1 = (h * Config.BOARD_BOTTOM).toInt()
        val maskC = BooleanArray(w * h)
        val maskH = BooleanArray(w * h)
        val nPix = s * s
        val tol2 = Config.HIDDEN_TOL * Config.HIDDEN_TOL
        for (y in y0 until y1) {
            for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                for (dy in 0 until s) {
                    for (dx in 0 until s) {
                        val p = pix[(y * s + dy) * bw + (x * s + dx)]
                        r += (p shr 16) and 0xFF
                        g += (p shr 8) and 0xFF
                        b += p and 0xFF
                    }
                }
                r /= nPix
                g /= nPix
                b /= nPix
                val hr = r - Config.HIDDEN_R
                val hg = g - Config.HIDDEN_G
                val hb = b - Config.HIDDEN_B
                if (hr * hr + hg * hg + hb * hb <= tol2) {
                    maskH[y * w + x] = true      // a "?" disc: never a coloured ball
                    continue
                }
                val mx = max(r, max(g, b))
                val mn = min(r, min(g, b))
                if (mx >= Config.VAL_MIN * 255 && mx > 0 &&
                    (mx - mn).toDouble() / mx >= Config.SAT_MIN
                ) {
                    maskC[y * w + x] = true
                }
            }
        }
        return Pair(blobs(maskC, w, h, y0, y1, s), blobs(maskH, w, h, y0, y1, s))
    }

    private fun blobs(mask: BooleanArray, w: Int, h: Int, y0: Int, y1: Int, s: Int): List<Comp> {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val comps = ArrayList<Comp>()
        for (y in y0 until y1) {
            for (x in 0 until w) {
                val idx = y * w + x
                if (!mask[idx] || seen[idx]) continue
                var sp = 0
                stack[sp++] = idx
                seen[idx] = true
                var minx = x
                var maxx = x
                var miny = y
                var maxy = y
                var area = 0
                while (sp > 0) {
                    val cur = stack[--sp]
                    val cx = cur % w
                    val cy = cur / w
                    area++
                    if (cx < minx) minx = cx
                    if (cx > maxx) maxx = cx
                    if (cy < miny) miny = cy
                    if (cy > maxy) maxy = cy
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val nx = cx + dx
                            val ny = cy + dy
                            if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                            val ni = ny * w + nx
                            if (mask[ni] && !seen[ni]) {
                                seen[ni] = true
                                stack[sp++] = ni
                            }
                        }
                    }
                }
                if (area >= 20) {
                    comps.add(Comp(minx * s, miny * s, (maxx + 1) * s, (maxy + 1) * s))
                }
            }
        }
        return comps
    }

    private fun median(v: List<Double>): Double {
        val s = v.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    private fun medianInt(v: List<Int>): Int {
        val s = v.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }

    /** Median colour of a small patch, offset away from the white highlight. */
    private fun sampleColor(
        pix: IntArray, bw: Int, bh: Int, cx: Double, cy: Double, d: Double
    ): IntArray {
        val ox = (cx + d * 0.15).toInt()
        val oy = (cy + d * 0.15).toInt()
        val r = max(2, (d * 0.06).toInt())
        val rs = ArrayList<Int>()
        val gs = ArrayList<Int>()
        val bs = ArrayList<Int>()
        for (y in (oy - r)..(oy + r)) {
            for (x in (ox - r)..(ox + r)) {
                val p = pix[y.coerceIn(0, bh - 1) * bw + x.coerceIn(0, bw - 1)]
                rs.add((p shr 16) and 0xFF)
                gs.add((p shr 8) and 0xFF)
                bs.add(p and 0xFF)
            }
        }
        return intArrayOf(medianInt(rs), medianInt(gs), medianInt(bs))
    }

    private fun cluster(colors: List<IntArray>, tol: Double): Pair<List<Int>, List<IntArray>> {
        val sums = ArrayList<DoubleArray>()
        val counts = ArrayList<Int>()
        val ids = ArrayList<Int>()
        for (c in colors) {
            var best = -1
            var bd = Double.MAX_VALUE
            for (i in sums.indices) {
                val n = counts[i].toDouble()
                val dr = sums[i][0] / n - c[0]
                val dg = sums[i][1] / n - c[1]
                val db = sums[i][2] / n - c[2]
                val dist = sqrt(dr * dr + dg * dg + db * db)
                if (dist < bd) {
                    bd = dist
                    best = i
                }
            }
            if (best >= 0 && bd < tol) {
                sums[best][0] = sums[best][0] + c[0]
                sums[best][1] = sums[best][1] + c[1]
                sums[best][2] = sums[best][2] + c[2]
                counts[best] = counts[best] + 1
                ids.add(best)
            } else {
                sums.add(doubleArrayOf(c[0].toDouble(), c[1].toDouble(), c[2].toDouble()))
                counts.add(1)
                ids.add(sums.size - 1)
            }
        }
        val pal = ArrayList<IntArray>()
        for (i in sums.indices) {
            val n = counts[i].toDouble()
            pal.add(intArrayOf((sums[i][0] / n).toInt(), (sums[i][1] / n).toInt(), (sums[i][2] / n).toInt()))
        }
        return Pair(ids, pal)
    }

    /**
     * Colour ids for the visible balls.
     *
     * Normal board: try big -> small tolerances; the right one gives exactly `cap` balls per colour.
     * Board with hidden balls: colour counts can't be checked that way (most balls are unseen), so
     * use a fixed tolerance and only check that nothing is over-full / over-numerous.
     */
    internal fun assignColors(
        colors: List<IntArray>, cap: Int, hasHidden: Boolean, totalBalls: Int
    ): Triple<List<Int>, List<IntArray>, Boolean> {
        if (hasHidden) {
            val res = cluster(colors, Config.HIDDEN_COLOR_TOL)
            val cnt = IntArray(res.second.size)
            for (id in res.first) cnt[id]++
            val ok = cap > 0 && totalBalls % cap == 0 &&
                cnt.all { it <= cap } && res.second.size <= totalBalls / cap
            return Triple(res.first, res.second, ok)
        }
        val tols = doubleArrayOf(70.0, 60.0, 50.0, 42.0, 35.0, 28.0, 22.0, 17.0, 13.0)
        for (tol in tols) {
            val res = cluster(colors, tol)
            val cnt = IntArray(res.second.size)
            for (id in res.first) cnt[id]++
            if (cnt.all { it == cap }) return Triple(res.first, res.second, true)
        }
        val res = cluster(colors, Config.COLOR_TOL)
        return Triple(res.first, res.second, false)
    }
}
