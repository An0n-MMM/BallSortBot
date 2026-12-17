package com.example.ballsortbot

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/* Hand-made board layouts, and reading a board from them. No Android imports here. */

/** A point in screenshot pixels. */
class Pt(var x: Int, var y: Int)

/** One tube: its box, and one colour square per ball position, bottom first. */
class TubeBox(var l: Int, var t: Int, var r: Int, var b: Int) {
    val slots = ArrayList<Pt>()

    /** Spread [cap] squares evenly from the bottom of the box to the top. */
    fun spread(cap: Int) {
        slots.clear()
        val step = (b - t).toDouble() / cap
        for (i in 0 until cap) slots.add(Pt((l + r) / 2, (b - (i + 0.5) * step).toInt()))
    }

    fun shift(dx: Int, dy: Int) {
        l += dx; r += dx; t += dy; b += dy
        for (s in slots) { s.x += dx; s.y += dy }
    }

    fun contains(x: Int, y: Int) = x in l..r && y in t..b
}

/** The tubes of one level shape (for example "11 tubes of 4"). */
class Layout(var cap: Int) {
    val tubes = ArrayList<TubeBox>()
}

/** A button to tap whenever it shows up (Next, Play, close...). */
class PopButton(val x: Int, val y: Int, val look: IntArray)

/** Everything set up by hand for one game. */
class Profile {
    val layouts = ArrayList<Layout>()
    val empties = ArrayList<IntArray>()     // colours of an empty position
    var hidden: IntArray? = null            // colour of a "?" ball, if the game has them
    val buttons = ArrayList<PopButton>()
    var square = 24                         // side of each colour square, screenshot pixels
    var single = false                      // the game moves one ball per pair of taps
}

object Reader {
    private const val EMPTY_TOL = 30.0
    private const val HIDDEN_TOL = 30.0
    private const val BUTTON_TOL = 18

    /** Median colour of a square centred on (x, y). */
    fun patch(pix: IntArray, w: Int, h: Int, x: Int, y: Int, side: Int): IntArray {
        val half = max(1, side / 2)
        val rs = ArrayList<Int>()
        val gs = ArrayList<Int>()
        val bs = ArrayList<Int>()
        for (yy in (y - half)..(y + half)) for (xx in (x - half)..(x + half)) {
            val p = pix[yy.coerceIn(0, h - 1) * w + xx.coerceIn(0, w - 1)]
            rs.add((p shr 16) and 0xFF)
            gs.add((p shr 8) and 0xFF)
            bs.add(p and 0xFF)
        }
        rs.sort(); gs.sort(); bs.sort()
        return intArrayOf(rs[rs.size / 2], gs[gs.size / 2], bs[bs.size / 2])
    }

    private fun dist(a: IntArray, b: IntArray): Double {
        val x = (a[0] - b[0]).toDouble()
        val y = (a[1] - b[1]).toDouble()
        val z = (a[2] - b[2]).toDouble()
        return sqrt(x * x + y * y + z * z)
    }

    /** A small picture of the area around a point, used to recognise a button later. */
    fun signature(pix: IntArray, w: Int, h: Int, x: Int, y: Int): IntArray {
        val out = IntArray(45)
        for (j in 0 until 5) for (i in 0 until 9) {
            val xx = (x + (i - 4) * w * 0.017).toInt().coerceIn(0, w - 1)
            val yy = (y + (j - 2) * h * 0.007).toInt().coerceIn(0, h - 1)
            out[j * 9 + i] = pix[yy * w + xx]
        }
        return out
    }

    /** The first marked button that is on screen, or null. */
    fun findButton(pix: IntArray, w: Int, h: Int, profile: Profile): Pair<Int, Int>? {
        for (b in profile.buttons) {
            val now = signature(pix, w, h, b.x, b.y)
            var diff = 0
            for (i in now.indices) {
                diff += abs(((now[i] shr 16) and 0xFF) - ((b.look[i] shr 16) and 0xFF))
                diff += abs(((now[i] shr 8) and 0xFF) - ((b.look[i] shr 8) and 0xFF))
                diff += abs((now[i] and 0xFF) - (b.look[i] and 0xFF))
            }
            if (diff / (now.size * 3) < BUTTON_TOL) return Pair(b.x, b.y)
        }
        return null
    }

    fun readLayout(pix: IntArray, w: Int, h: Int, profile: Profile, layout: Layout): Board? {
        if (layout.tubes.isEmpty()) return null
        val raw = ArrayList<IntArray?>()         // null = hidden
        val shape = ArrayList<Int>()
        var floating = false
        for (tube in layout.tubes) {
            var count = 0
            var sawEmpty = false
            for (s in tube.slots) {
                val c = patch(pix, w, h, s.x, s.y, profile.square)
                val empty = profile.empties.minOfOrNull { dist(c, it) } ?: 1e9
                val hid = profile.hidden?.let { dist(c, it) } ?: 1e9
                if (empty < EMPTY_TOL && empty <= hid) {
                    sawEmpty = true
                    continue
                }
                if (sawEmpty) { floating = true; continue }    // a ball above a gap: misread
                raw.add(if (hid < HIDDEN_TOL) null else c)
                count++
            }
            shape.add(count)
        }
        if (raw.isEmpty()) return null
        val hasHidden = raw.any { it == null }
        val (ids, palette, ok) = Vision.assignColors(raw.filterNotNull(), layout.cap, hasHidden, raw.size)
        val state = ArrayList<List<Int>>()
        var k = 0
        var known = 0
        for (n in shape) {
            val tube = ArrayList<Int>()
            for (j in 0 until n) tube.add(if (raw[k + j] == null) -1 else ids[known++])
            k += n
            state.add(tube)
        }
        val taps = layout.tubes.map { Pair((it.l + it.r) / 2, (it.t + it.b) / 2) }
        val balanced = ok && !floating && raw.size % layout.cap == 0
        return Board(state, taps, palette, Pair(-1, -1), layout.cap, balanced, hasHidden)
    }

    /** Try every saved layout: a sensible reading wins, then the one that sees the most balls. */
    fun read(pix: IntArray, w: Int, h: Int, profile: Profile): Board? =
        profile.layouts.mapNotNull { readLayout(pix, w, h, profile, it) }
            .maxByOrNull { (if (it.balanced) 100000 else 0) + it.state.sumOf { t -> t.size } }
}
