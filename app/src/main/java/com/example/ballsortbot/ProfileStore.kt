package com.example.ballsortbot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Saves one [Profile] per game package. */
object ProfileStore {
    private const val PREFS = "layouts"

    private fun ints(a: IntArray) = JSONArray().also { j -> a.forEach { j.put(it) } }
    private fun ints(j: JSONArray) = IntArray(j.length()) { j.getInt(it) }
    private fun objects(j: JSONArray) = (0 until j.length()).map { j.getJSONObject(it) }

    /** The saved profile for this game, or an empty one. */
    fun load(ctx: Context, pkg: String): Profile {
        val text = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(pkg, null)
            ?: return Profile()
        return try {
            val o = JSONObject(text)
            val p = Profile()
            p.square = o.getInt("square")
            p.single = o.getBoolean("single")
            p.pauseMs = o.optInt("pause", 0)
            o.optJSONObject("start")?.let {
                p.start = PopButton(it.getInt("x"), it.getInt("y"), ints(it.getJSONArray("look")))
            }
            o.optJSONArray("reset")?.let { p.reset = Pt(it.getInt(0), it.getInt(1)) }
            o.optJSONArray("hidden")?.let { p.hidden = ints(it) }
            val e = o.getJSONArray("empties")
            for (i in 0 until e.length()) p.empties.add(ints(e.getJSONArray(i)))
            for (b in objects(o.getJSONArray("buttons"))) {
                p.buttons.add(PopButton(b.getInt("x"), b.getInt("y"), ints(b.getJSONArray("look"))))
            }
            o.optJSONArray("shapes")?.let { all ->
                for (s in objects(all)) {
                    p.shapes.add(TubeShape(s.getInt("cap"), s.getInt("w"), s.getInt("h"),
                        ints(s.getJSONArray("slots")), ints(s.getJSONArray("points"))))
                }
            }
            for (l in objects(o.getJSONArray("layouts"))) {
                val layout = Layout(l.getInt("cap"))
                for (t in objects(l.getJSONArray("tubes"))) {
                    val box = ints(t.getJSONArray("box"))
                    val tube = TubeBox(box[0], box[1], box[2], box[3])
                    val s = ints(t.getJSONArray("slots"))
                    for (i in 0 until s.size / 2) tube.slots.add(Pt(s[2 * i], s[2 * i + 1]))
                    layout.tubes.add(tube)
                }
                p.layouts.add(layout)
            }
            p
        } catch (e: Exception) {
            Profile()
        }
    }

    fun save(ctx: Context, pkg: String, p: Profile) {
        val o = JSONObject()
        o.put("square", p.square)
        o.put("single", p.single)
        p.hidden?.let { o.put("hidden", ints(it)) }
        o.put("pause", p.pauseMs)
        p.start?.let { o.put("start", JSONObject().put("x", it.x).put("y", it.y).put("look", ints(it.look))) }
        p.reset?.let { o.put("reset", ints(intArrayOf(it.x, it.y))) }
        o.put("empties", JSONArray().also { j -> p.empties.forEach { j.put(ints(it)) } })
        o.put("buttons", JSONArray().also { j ->
            p.buttons.forEach { j.put(JSONObject().put("x", it.x).put("y", it.y).put("look", ints(it.look))) }
        })
        o.put("shapes", JSONArray().also { j ->
            for (s in p.shapes) {
                j.put(JSONObject().put("cap", s.cap).put("w", s.width).put("h", s.height)
                    .put("slots", ints(s.slots)).put("points", ints(s.points)))
            }
        })
        o.put("layouts", JSONArray().also { j ->
            for (l in p.layouts) {
                val tubes = JSONArray()
                for (t in l.tubes) {
                    val slots = IntArray(t.slots.size * 2)
                    t.slots.forEachIndexed { i, s -> slots[2 * i] = s.x; slots[2 * i + 1] = s.y }
                    tubes.put(JSONObject().put("box", ints(intArrayOf(t.l, t.t, t.r, t.b))).put("slots", ints(slots)))
                }
                j.put(JSONObject().put("cap", l.cap).put("tubes", tubes))
            }
        })
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(pkg, o.toString()).apply()
    }
}
