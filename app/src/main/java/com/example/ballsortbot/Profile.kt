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

    /** How the area above each tube looks with nothing selected. Learned while playing, not saved. */
    var rest: List<IntArray>? = null
}

/** A button to tap whenever it shows up (Next, Play, close...). */
class PopButton(val x: Int, val y: Int, val look: IntArray)

/** Everything set up by hand for one game. */
class Profile {
    val layouts = ArrayList<Layout>()
    val shapes = ArrayList<TubeShape>()     // tube outlines, to find tubes that have moved
    val empties = ArrayList<IntArray>()     // colours of an empty position
    var hidden: IntArray? = null            // colour of a "?" ball, if the game has them
    val buttons = ArrayList<PopButton>()
    var square = 24                         // side of each colour square, screenshot pixels
    var start: PopButton? = null            // opens the level after the game is relaunched
    var reset: Pt? = null                   // the game's restart-level button
    var pauseMs = 0                         // extra wait after each move (slow animations)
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
    fun findButton(pix: IntArray, w: Int, h: Int, profile: Profile): Pair<Int, Int>? =
        profile.buttons.firstOrNull { shows(pix, w, h, it) }?.let { Pair(it.x, it.y) }

    /** Is this marked button on screen right now? */
    fun shows(pix: IntArray, w: Int, h: Int, b: PopButton): Boolean {
            val now = signature(pix, w, h, b.x, b.y)
            var diff = 0
            for (i in now.indices) {
                diff += abs(((now[i] shr 16) and 0xFF) - ((b.look[i] shr 16) and 0xFF))
                diff += abs(((now[i] shr 8) and 0xFF) - ((b.look[i] shr 8) and 0xFF))
                diff += abs((now[i] and 0xFF) - (b.look[i] and 0xFF))
            }
            return diff / (now.size * 3) < BUTTON_TOL
    }

    /** A grid of pixels between (x0, y0) and (x1, y1). */
    private fun grid(pix: IntArray, w: Int, h: Int, x0: Int, y0: Int, x1: Int, y1: Int, nx: Int, ny: Int) =
        IntArray(nx * ny) { i ->
            val x = (x0 + (x1 - x0) * (i % nx) / (nx - 1)).coerceIn(0, w - 1)
            val y = (y0 + (y1 - y0) * (i / nx) / (ny - 1)).coerceIn(0, h - 1)
            pix[y * w + x]
        }

    /** The fraction of samples that clearly differ. */
    fun difference(a: IntArray, b: IntArray): Double {
        if (a.size != b.size || a.isEmpty()) return 1.0
        var n = 0
        for (i in a.indices) {
            val d = abs(((a[i] shr 16) and 0xFF) - ((b[i] shr 16) and 0xFF)) +
                abs(((a[i] shr 8) and 0xFF) - ((b[i] shr 8) and 0xFF)) +
                abs((a[i] and 0xFF) - (b[i] and 0xFF))
            if (d > 60) n++
        }
        return n.toDouble() / a.size
    }

    /** The strip just above each tube: a raised tube or a lifted ball shows up here. */
    fun above(pix: IntArray, w: Int, h: Int, layout: Layout): List<IntArray> = layout.tubes.map {
        val slot = (it.b - it.t) / layout.cap
        val side = (it.r - it.l) / 10
        grid(pix, w, h, it.l - side, it.t - slot * 4 / 5, it.r + side, it.t - 2, 11, 30)
    }

    /** Samples of every tube and the space above it, to tell when animations have stopped. */
    fun motion(pix: IntArray, w: Int, h: Int, layout: Layout): IntArray {
        val out = ArrayList<Int>()
        for (t in layout.tubes) {
            val slot = (t.b - t.t) / layout.cap
            for (v in grid(pix, w, h, t.l, t.t - slot, t.r, t.b, 8, 32)) out.add(v)
        }
        return out.toIntArray()
    }

    /**
     * The tube that is raised, or -1: the one whose strip differs from its resting look far more
     * than the others do (so a changing background doesn't count). Finished tubes are skipped,
     * because games put caps and sparkles on them.
     */
    private fun raised(pix: IntArray, w: Int, h: Int, layout: Layout, state: List<List<Int>>): Int {
        val rest = layout.rest ?: return -1
        if (rest.size != layout.tubes.size) return -1
        val now = above(pix, w, h, layout)
        val diff = now.indices.map { difference(now[it], rest[it]) }
        val typical = diff.sorted()[diff.size / 2]
        var best = -1
        for (i in diff.indices) {
            val t = state[i]
            if (t.size == layout.cap && t[0] >= 0 && t.all { it == t[0] }) continue
            if (diff[i] > 0.025 && diff[i] > typical * 3 + 0.015 && (best < 0 || diff[i] > diff[best])) best = i
        }
        return best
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
        val selected = raised(pix, w, h, layout, state)
        return Board(state, taps, palette, Pair(-1, -1), layout.cap, balanced, hasHidden, selected, layout)
    }

    /**
     * Try every saved layout, and the tubes found by their outline (for when tubes were added,
     * removed or shifted). A sensible reading wins, then most balls, then most tubes.
     */
    fun read(pix: IntArray, w: Int, h: Int, profile: Profile): Board? {
        val found = profile.shapes.mapNotNull { TubeFinder.find(pix, w, h, it) }
        return (profile.layouts + found).mapNotNull { readLayout(pix, w, h, profile, it) }
            .maxByOrNull {
                (if (it.balanced) 1000000 else 0) + it.state.sumOf { t -> t.size } * 100 + it.state.size
            }
    }
}
