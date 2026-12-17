package com.example.ballsortbot

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Full-screen layout editor drawn over a frozen screenshot of the game. */
class Editor(
    context: Context,
    private val shot: Bitmap,
    private val profile: Profile,
    private val onClose: (save: Boolean) -> Unit
) : FrameLayout(context) {

    private enum class Tool(val label: String, val help: String) {
        TUBE("TUBE", "Drag a box around the ball area of a tube (bottom ball to top ball). Then just tap to copy it."),
        MOVE("MOVE", "Drag a square, a box, or a box's bottom-right corner to resize."),
        DELETE("DELETE", "Tap a tube box to delete it."),
        EMPTY("EMPTY", "Tap inside an EMPTY ball position. Tap two or three different ones."),
        HIDDEN("HIDDEN", "Only for '?' levels: tap the middle of a hidden ball."),
        BUTTON("BUTTON", "Tap a Next / close button. Only mark buttons that are NOT visible during play."),
        START("START", "On the game's opening screen: tap the button that opens the level."),
        RESET("RESET", "Tap the game's restart-level button (used by STUCK: RESET+EXIT / RETRY).")
    }

    private val w = shot.width
    private val h = shot.height
    private val pix = IntArray(w * h).also { shot.getPixels(it, 0, w, 0, 0, w, h) }

    private var index = 0
    private val layout: Layout get() = profile.layouts[index]
    private var tool = Tool.TUBE
    private var test: List<List<String>>? = null
    private val chips = HashMap<Tool, TextView>()
    private val status = TextView(context)
    private val bar = LinearLayout(context)
    private lateinit var singleChip: TextView
    private lateinit var pauseChip: TextView
    private val canvasView = Picture(context)

    init {
        if (profile.layouts.isEmpty()) {
            profile.layouts.add(Layout(4))
            profile.square = w / 20
        } else {
            // Start on the layout that fits what is on screen.
            val best = profile.layouts.indices.maxByOrNull { i ->
                val b = Reader.readLayout(pix, w, h, profile, profile.layouts[i])
                if (b == null) 0 else (if (b.balanced) 100000 else 0) + b.state.sumOf { it.size }
            }
            index = best ?: 0
        }
        setBackgroundColor(Color.BLACK)
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        buildBar()
        select(Tool.TUBE)
    }

    private fun chip(label: String, action: () -> Unit): TextView {
        val t = TextView(context)
        t.text = label
        t.textSize = 12f
        t.gravity = Gravity.CENTER
        t.setTextColor(Color.WHITE)
        t.setBackgroundColor(0xFF45456A.toInt())
        val d = resources.displayMetrics.density
        t.setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
        t.setOnClickListener { action() }
        return t
    }

    private fun row(vararg views: View) {
        val r = LinearLayout(context)
        for (v in views) {
            val p = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            p.setMargins(2, 2, 2, 2)
            r.addView(v, p)
        }
        bar.addView(r)
    }

    private fun toolChip(t: Tool) = chip(t.label) { select(t) }.also { chips[t] = it }

    private fun buildBar() {
        bar.orientation = LinearLayout.VERTICAL
        bar.setBackgroundColor(0xEE151525.toInt())
        status.setTextColor(Color.WHITE)
        status.textSize = 12f
        status.setPadding(12, 8, 12, 8)
        bar.addView(status)
        row(toolChip(Tool.TUBE), toolChip(Tool.MOVE), toolChip(Tool.DELETE), toolChip(Tool.EMPTY), toolChip(Tool.HIDDEN))
        singleChip = chip(singleLabel()) {
            profile.single = !profile.single
            singleChip.text = singleLabel()
        }
        row(chip("BALLS -") { capacity(-1) }, chip("BALLS +") { capacity(1) },
            chip("SQUARE -") { resizeSquare(-4) }, chip("SQUARE +") { resizeSquare(4) })
        pauseChip = chip(pauseLabel()) {
            val steps = listOf(0, 500, 1000, 1500, 2500)
            profile.pauseMs = steps[(steps.indexOf(profile.pauseMs) + 1) % steps.size]
            pauseChip.text = pauseLabel()
        }
        row(toolChip(Tool.BUTTON), toolChip(Tool.START), toolChip(Tool.RESET), pauseChip)
        row(chip("< LAYOUT") { turn(-1) }, chip("LAYOUT >") { turn(1) }, chip("NEW") { newLayout() },
            chip("REMOVE") { removeLayout() }, singleChip)
        row(chip("TEST") { runTest() }, chip("FIND") { findTubes() }, chip("CLEAR") { clearMarks() }, chip("BAR UP/DOWN") { flip() },
            chip("CANCEL") { onClose(false) }, chip("SAVE") { save() })
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    private fun singleLabel() = if (profile.single) "1 BALL/TAP" else "GROUP/TAP"

    private fun pauseLabel() = "PAUSE ${profile.pauseMs / 1000.0}s"

    private fun say(s: String) {
        status.text = "Layout ${index + 1}/${profile.layouts.size}: ${layout.tubes.size} tubes of ${layout.cap}. $s"
    }

    private fun changed(message: String = tool.help) {
        test = null
        say(message)
        canvasView.invalidate()
    }

    private fun select(t: Tool) {
        tool = t
        for ((k, v) in chips) v.setBackgroundColor(if (k == t) 0xFF2E9E4F.toInt() else 0xFF45456A.toInt())
        changed()
    }

    private fun capacity(by: Int) {
        layout.cap = (layout.cap + by).coerceIn(2, 16)
        for (t in layout.tubes) t.spread(layout.cap)
        changed("${layout.cap} balls per tube.")
    }

    private fun resizeSquare(by: Int) {
        profile.square = (profile.square + by).coerceIn(4, w / 8)
        changed("Keep squares inside the balls. Very small ones can misread '?' balls.")
    }

    private fun turn(by: Int) {
        index = (index + by + profile.layouts.size) % profile.layouts.size
        changed()
    }

    private fun newLayout() {
        profile.layouts.add(Layout(layout.cap))
        index = profile.layouts.size - 1
        select(Tool.TUBE)
    }

    private fun removeLayout() {
        profile.layouts.removeAt(index)
        if (profile.layouts.isEmpty()) profile.layouts.add(Layout(4))
        index = min(index, profile.layouts.size - 1)
        changed("Layout removed. SAVE to keep that.")
    }

    private fun clearMarks() {
        profile.empties.clear()
        profile.hidden = null
        profile.buttons.clear()
        profile.shapes.clear()
        profile.start = null
        profile.reset = null
        changed("Empty, hidden and button marks cleared.")
    }

    private fun flip() {
        val p = bar.layoutParams as LayoutParams
        p.gravity = if (p.gravity == Gravity.TOP) Gravity.BOTTOM else Gravity.TOP
        bar.layoutParams = p
    }

    private fun runTest() {
        if (profile.empties.isEmpty()) { say("Mark an EMPTY position first."); return }
        val b = Reader.readLayout(pix, w, h, profile, layout)
        if (b == null) { say("Nothing read. Add tubes first."); return }
        test = layout.tubes.indices.map { i ->
            val t = b.state[i]
            layout.tubes[i].slots.indices.map { k ->
                when {
                    k >= t.size -> "-"
                    t[k] < 0 -> "?"
                    else -> ('A' + t[k] % 26).toString()
                }
            }
        }
        val balls = b.state.sumOf { it.size }
        val button = if (Reader.findButton(pix, w, h, profile) != null) " A marked button is visible." else ""
        say("$balls balls, ${b.palette.size} colours: " +
            (if (b.balanced) "LOOKS GOOD." else "COUNTS WRONG - check squares, BALLS and EMPTY.") + button)
        canvasView.invalidate()
    }

    /** Remember what this layout's tubes look like. Only trustworthy if the boxes line up. */
    private fun learnShape(): TubeShape? {
        val shape = TubeFinder.learn(pix, w, h, layout) ?: return null
        profile.shapes.removeAll { it.cap == shape.cap }
        profile.shapes.add(shape)
        return shape
    }

    /** Draw two or more tubes by hand, then this finds the rest. */
    private fun findTubes() {
        val shape = if (layout.tubes.size >= 2) learnShape()
        else profile.shapes.firstOrNull { it.cap == layout.cap }
        if (shape == null) {
            say("Box at least 2 tubes first (one empty and one full is best).")
            return
        }
        val found = TubeFinder.find(pix, w, h, shape)
        if (found == null || found.tubes.size < layout.tubes.size) {
            say("Couldn't find more. Check the boxes line up, or tap to add them.")
            return
        }
        profile.layouts[index] = found
        changed("Found ${found.tubes.size} tubes. Check them, DELETE any extras, then SAVE.")
    }

    private fun save() {
        val used = profile.layouts.filter { it.tubes.isNotEmpty() }
        if (used.isNotEmpty() && profile.empties.isEmpty()) {
            say("Use EMPTY to mark an empty position before saving.")
            return
        }
        if (used.any { it.tubes.size < 2 }) {
            say("A layout needs at least 2 tubes.")
            return
        }
        // Learn the outline from the layout on screen, if it reads correctly here.
        if (layout in used && Reader.readLayout(pix, w, h, profile, layout)?.balanced == true) learnShape()
        profile.layouts.retainAll(used.toSet())
        onClose(true)
    }

    /** The screenshot with boxes and squares, and all the touch handling. */
    private inner class Picture(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var scale = 1f
        private var ox = 0f
        private var oy = 0f

        private var downX = 0
        private var downY = 0
        private var lastX = 0
        private var lastY = 0
        private var dragSlot: Pt? = null
        private var dragTube: TubeBox? = null
        private var resizing = false
        private var draft: RectF? = null

        override fun onDraw(c: Canvas) {
            scale = min(width / w.toFloat(), height / h.toFloat())
            ox = (width - w * scale) / 2
            oy = (height - h * scale) / 2
            c.translate(ox, oy)
            c.scale(scale, scale)
            c.drawBitmap(shot, 0f, 0f, null)
            val half = profile.square / 2f
            for ((i, t) in layout.tubes.withIndex()) {
                stroke(Color.WHITE, 4f)
                c.drawRect(t.l.toFloat(), t.t.toFloat(), t.r.toFloat(), t.b.toFloat(), paint)
                c.drawCircle(t.r.toFloat(), t.b.toFloat(), 14f, paint)
                label(c, "${i + 1}", (t.l + t.r) / 2f, t.t - 10f, 34f)
                for ((k, s) in t.slots.withIndex()) {
                    stroke(Color.BLACK, 6f)
                    c.drawRect(s.x - half, s.y - half, s.x + half, s.y + half, paint)
                    stroke(Color.WHITE, 2f)
                    c.drawRect(s.x - half, s.y - half, s.x + half, s.y + half, paint)
                    test?.let { label(c, it[i][k], s.x.toFloat(), s.y + 18f, 52f) }
                }
            }
            for (b in profile.buttons) {
                stroke(Color.YELLOW, 6f)
                c.drawCircle(b.x.toFloat(), b.y.toFloat(), 40f, paint)
            }
            profile.start?.let { marker(c, it.x, it.y, "START") }
            profile.reset?.let { marker(c, it.x, it.y, "RESET") }
            draft?.let { stroke(Color.GREEN, 4f); c.drawRect(it, paint) }
        }

        private fun marker(c: Canvas, x: Int, y: Int, name: String) {
            stroke(Color.CYAN, 6f)
            c.drawCircle(x.toFloat(), y.toFloat(), 40f, paint)
            label(c, name, x.toFloat(), y - 52f, 34f)
        }

        private fun stroke(color: Int, width: Float) {
            paint.style = Paint.Style.STROKE
            paint.color = color
            paint.strokeWidth = width
        }

        private fun label(c: Canvas, s: String, x: Float, y: Float, size: Float) {
            paint.textSize = size
            paint.textAlign = Paint.Align.CENTER
            stroke(Color.BLACK, 6f)
            c.drawText(s, x, y, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            c.drawText(s, x, y, paint)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val x = ((e.x - ox) / scale).toInt().coerceIn(0, w - 1)
            val y = ((e.y - oy) / scale).toInt().coerceIn(0, h - 1)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> down(x, y)
                MotionEvent.ACTION_MOVE -> drag(x, y)
                MotionEvent.ACTION_UP -> up(x, y)
                MotionEvent.ACTION_CANCEL -> { draft = null; dragSlot = null; dragTube = null }
            }
            invalidate()
            return true
        }

        private fun down(x: Int, y: Int) {
            downX = x; downY = y; lastX = x; lastY = y
            dragSlot = null; dragTube = null; resizing = false; draft = null
            if (tool != Tool.MOVE) return
            test = null
            val corner = layout.tubes.firstOrNull { abs(it.r - x) < 40 && abs(it.b - y) < 40 }
            if (corner != null) { dragTube = corner; resizing = true; return }
            val reach = max(24, profile.square)
            dragSlot = layout.tubes.flatMap { it.slots }
                .filter { abs(it.x - x) < reach && abs(it.y - y) < reach }
                .minByOrNull { abs(it.x - x) + abs(it.y - y) }
            if (dragSlot == null) dragTube = layout.tubes.lastOrNull { it.contains(x, y) }
        }

        private fun drag(x: Int, y: Int) {
            val dx = x - lastX
            val dy = y - lastY
            lastX = x; lastY = y
            val slot = dragSlot
            val tube = dragTube
            if (slot != null) {
                slot.x += dx; slot.y += dy
            } else if (tube != null) {
                if (resizing) {
                    tube.r = max(tube.l + 30, x)
                    tube.b = max(tube.t + 60, y)
                    tube.spread(layout.cap)
                } else tube.shift(dx, dy)
            } else if (tool == Tool.TUBE) {
                draft = RectF(min(downX, x).toFloat(), min(downY, y).toFloat(),
                    max(downX, x).toFloat(), max(downY, y).toFloat())
            }
        }

        private fun up(x: Int, y: Int) {
            val tapped = abs(x - downX) < 20 && abs(y - downY) < 20
            val box = draft
            draft = null
            when (tool) {
                Tool.TUBE -> {
                    val last = layout.tubes.lastOrNull()
                    val tube = if (box != null && box.width() >= 30 && box.height() >= 60) {
                        TubeBox(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt())
                    } else if (tapped && last != null) {
                        val tw = last.r - last.l
                        val th = last.b - last.t
                        // Line up with a neighbour in the same row.
                        val mate = layout.tubes.firstOrNull { y in it.t..it.b }
                        val top = mate?.t ?: (y - th / 2)
                        TubeBox(x - tw / 2, top, x - tw / 2 + tw, top + th)
                    } else null
                    if (tube != null) {
                        tube.spread(layout.cap)
                        layout.tubes.add(tube)
                        changed()
                    }
                }
                Tool.DELETE -> layout.tubes.lastOrNull { it.contains(x, y) }?.let {
                    layout.tubes.remove(it)
                    changed()
                }
                Tool.EMPTY -> {
                    profile.empties.add(Reader.patch(pix, w, h, x, y, profile.square))
                    if (profile.empties.size > 8) profile.empties.removeAt(0)
                    changed("Empty colour saved (${profile.empties.size}).")
                }
                Tool.HIDDEN -> {
                    profile.hidden = Reader.patch(pix, w, h, x, y, max(profile.square, 24))
                    changed("Hidden-ball colour saved.")
                }
                Tool.BUTTON -> if (tapped) {
                    profile.buttons.add(PopButton(x, y, Reader.signature(pix, w, h, x, y)))
                    changed("Button saved. It will be tapped whenever it is on screen.")
                }
                Tool.START -> if (tapped) {
                    profile.start = PopButton(x, y, Reader.signature(pix, w, h, x, y))
                    changed("Start button saved. It is pressed after the game reopens.")
                }
                Tool.RESET -> if (tapped) {
                    profile.reset = Pt(x, y)
                    changed("Reset button saved.")
                }
                Tool.MOVE -> say(tool.help)
            }
            dragSlot = null
            dragTube = null
        }
    }
}
