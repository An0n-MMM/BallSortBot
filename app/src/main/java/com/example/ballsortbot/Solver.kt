package com.example.ballsortbot

object Solver {
    /** move = intArrayOf(from, to, count) */
    fun isSolved(state: List<List<Int>>, cap: Int): Boolean =
        state.all { t -> t.isEmpty() || (t.size == cap && t[0] >= 0 && t.all { it == t[0] }) }

    private fun heuristic(state: List<List<Int>>): Int {
        var h = 0
        for (t in state) {
            if (t.isEmpty()) continue
            var base = 1
            while (base < t.size && t[base] == t[0]) base++
            h += t.size - base
        }
        return h
    }

    /** Legal moves as (from, to, count). Hidden balls (-1) are never a top ball we can match. */
    fun legalMoves(state: List<List<Int>>, cap: Int, partial: Boolean): List<IntArray> =
        movesFrom(state, cap, partial)

    private fun movesFrom(state: List<List<Int>>, cap: Int, partial: Boolean): List<IntArray> {
        val out = ArrayList<IntArray>()
        for (i in state.indices) {
            val src = state[i]
            if (src.isEmpty()) continue
            val col = src.last()
            if (col < 0) continue                    // a hidden ball can't be picked up
            var run = 1
            while (run < src.size && src[src.size - 1 - run] == col) run++
            val uniform = run == src.size
            for (j in state.indices) {
                if (i == j) continue
                val dst = state[j]
                if (dst.isNotEmpty() && dst.last() != col) continue
                if (dst.isEmpty() && uniform) continue   // pointless
                val room = cap - dst.size
                if (room <= 0) continue
                if (run > room && !partial) continue
                out.add(intArrayOf(i, j, minOf(run, room)))
            }
        }
        return out
    }

    fun applyMove(state: List<List<Int>>, mv: IntArray): List<List<Int>> {
        val s = state.map { it.toMutableList() }.toMutableList()
        val moved = s[mv[0]].takeLast(mv[2])
        repeat(mv[2]) { s[mv[0]].removeAt(s[mv[0]].size - 1) }
        s[mv[1]].addAll(moved)
        return s
    }

    /** Colour-id-independent description of a state (ids relabelled by first appearance). */
    fun canonical(state: List<List<Int>>): String {
        val map = HashMap<Int, Int>()
        val sb = StringBuilder()
        for (t in state) {
            for (c in t) {
                val id = map.getOrPut(c) { map.size }
                sb.append(id).append(',')
            }
            sb.append('|')
        }
        return sb.toString()
    }

    private fun key(state: List<List<Int>>): String =
        state.map { it.joinToString(",") }.sorted().joinToString("|")

    private class Search(val cap: Int, val partial: Boolean, val deadline: Long) {
        val seen = HashSet<String>()
        val path = ArrayList<IntArray>()

        fun rec(cur: List<List<Int>>): Boolean {
            if (isSolved(cur, cap)) return true
            if (System.nanoTime() > deadline) return false
            if (!seen.add(key(cur))) return false
            val mvs = movesFrom(cur, cap, partial).sortedBy { heuristic(applyMove(cur, it)) }
            for (mv in mvs) {
                path.add(mv)
                if (rec(applyMove(cur, mv))) return true
                path.removeAt(path.size - 1)
            }
            return false
        }
    }

    /** Returns the list of moves, or null. Run this on a thread with a big stack. */
    fun solve(state: List<List<Int>>, cap: Int, timeoutMs: Long = 20_000L): List<IntArray>? {
        for (partial in listOf(false, true)) {
            val s = Search(cap, partial, System.nanoTime() + timeoutMs * 1_000_000L)
            if (s.rec(state)) return s.path
        }
        return null
    }
}
