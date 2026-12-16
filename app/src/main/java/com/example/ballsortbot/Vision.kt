package com.example.ballsortbot

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object Config {
    const val BOARD_TOP = 0.22        // ignore screen above this fraction (header)
    const val BOARD_BOTTOM = 0.84     // ignore screen below this fraction (buttons, ad)
    const val SAT_MIN = 0.45
    const val VAL_MIN = 0.45
    const val COLOR_TOL = 45.0
    const val TAP_GAP_MS = 120L       // between selecting a tube and tapping the target
    const val SETTLE_MS = 700L        // wait after a move before re-reading the board
    const val MAX_REPLANS = 6         // give up if the board keeps differing from the plan
    const val AD_WAIT_MS = 4000L      // after a level is solved, wait this long, then restart the game
    const val RELAUNCH_WAIT_MS = 8000L // AUTO mode: time for the game to load after reopening
}

class Board(
    val state: List<List<Int>>,          // each tube, bottom -> top
    val taps: List<Pair<Int, Int>>,      // tap point per tube
    val palette: List<IntArray>,
    val safe: Pair<Int, Int>,            // harmless point to tap for focus
    val cap: Int,
    val balanced: Boolean                // every colour has exactly `cap` balls
)

private class Slot(val x: Double, val y: Double, val cols: List<IntArray>)

object Vision {
    private class Comp(val x0: Int, val y0: Int, val x1: Int, val y1: Int)
    private class Ball(val cx: Double, val cy: Double, val rgb: IntArray)
    private class Tube {
        val xs = ArrayList<Double>()
        val balls = ArrayList<Ball>()
        var cx = 0.0
    }

    fun read(bmp: Bitmap): Board? {
        val bw = bmp.width
        val bh = bmp.height
        val pix = IntArray(bw * bh)
        bmp.getPixels(pix, 0, bw, 0, 0, bw, bh)

        val comps = findComponents(pix, bw, bh)
        if (comps.isEmpty()) return null
        val d = median(comps.map { (it.x1 - it.x0).toDouble() })

        // --- balls (a blob may contain several same-coloured balls stacked) ---
        val balls = ArrayList<Ball>()
        for (c in comps) {
            val cw = (c.x1 - c.x0).toDouble()
            val chh = (c.y1 - c.y0).toDouble()
            if (cw < 0.75 * d || cw > 1.3 * d) continue
            val n = max(1, (chh / d).roundToInt())
            for (k in 0 until n) {
                val cx = (c.x0 + c.x1) / 2.0
                val cy = c.y0 + (k + 0.5) * chh / n
                balls.add(Ball(cx, cy, sampleColor(pix, bw, bh, cx, cy, d)))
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
            var n = ((wHalf - edge) * 2.0 / s).roundToInt() + 1
            n = max(n, ((r.last().cx - r.first().cx) / s).roundToInt() + 1)
            val rowY = r.flatMap { it.balls }.map { it.cy }.average()
            val row = ArrayList<Slot>()
            for (i in 0 until n) {
                val x = wHalf + (i - (n - 1) / 2.0) * s
                val m = r.firstOrNull { abs(it.cx - x) < s / 2.0 }
                val cols: List<IntArray> = m?.balls?.reversed()?.map { it.rgb } ?: emptyList()
                row.add(Slot(x, rowY, cols))
            }
            slots.add(row)
        }

        // --- flatten + colour ids ---
        val taps = ArrayList<Pair<Int, Int>>()
        val raw = ArrayList<IntArray>()
        val shape = ArrayList<Int>()
        for (row in slots) for (sl in row) {
            taps.add(Pair(sl.x.toInt(), sl.y.toInt()))
            shape.add(sl.cols.size)
            raw.addAll(sl.cols)
        }
        val cap = shape.max()
        val assigned = assignColors(raw, cap)
        val ids = assigned.first
        val state = ArrayList<List<Int>>()
        var k = 0
        for (n in shape) {
            state.add(ids.subList(k, k + n).toList())
            k += n
        }

        val safe = if (slots.size >= 2) {
            Pair(bw / 2, ((slots[0][0].y + slots[1][0].y) / 2.0).toInt())
        } else {
            Pair(bw / 2, (bh * 0.19).toInt())
        }
        return Board(state, taps, assigned.second, safe, cap, assigned.third)
    }

    // ---------------------------------------------------------------------
    private fun findComponents(pix: IntArray, bw: Int, bh: Int): List<Comp> {
        val s = 4
        val w = bw / s
        val h = bh / s
        val y0 = (h * Config.BOARD_TOP).toInt()
        val y1 = (h * Config.BOARD_BOTTOM).toInt()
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
                val mx = max(r, max(g, b))
                val mn = min(r, min(g, b))
                if (mx >= Config.VAL_MIN * 255 && mx > 0 &&
                    (mx - mn).toDouble() / mx >= Config.SAT_MIN
                ) {
                    mask[y * w + x] = true
                }
            }
        }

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

    /** Try big -> small tolerances; the right one gives exactly `cap` balls per colour. */
    private fun assignColors(colors: List<IntArray>, cap: Int): Triple<List<Int>, List<IntArray>, Boolean> {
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
