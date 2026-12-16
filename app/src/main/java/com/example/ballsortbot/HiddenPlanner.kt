package com.example.ballsortbot

import java.util.Random
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Picks the next move on a board that still has hidden ("?") balls.
 *
 * The identity of a hidden ball is unknown, but not unconstrained: every colour has exactly
 * `cap` balls, so we know how many balls of each colour are still unseen. To rate a candidate move:
 *   1. deal the unseen balls randomly into the hidden slots (a "possible world"),
 *   2. play the candidate move in that world and solve what is left,
 *   3. score = how short the solution is (0 if the world becomes unsolvable).
 * The score is averaged over several worlds, plus a bonus for keeping empty tubes free
 * (running out of empty tubes is how hidden levels get stuck). The best move is played, the
 * real board is read again (a hidden ball may now be revealed) and everything repeats, so the
 * choice always uses the newest information.
 */
object HiddenPlanner {
    private const val EMPTY_TUBE_BONUS = 10.0

    /** Legal moves for the real board, best first. Empty if there are none. */
    fun rank(
        state: List<List<Int>>,
        cap: Int,
        samples: Int = 8,
        candidates: Int = 10,
        perSolveMs: Long = 300L,
        budgetMs: Long = 8000L
    ): List<IntArray> {
        val legal = Solver.legalMoves(state, cap, true)
        if (legal.isEmpty()) return emptyList()
        val prior = legal.sortedByDescending { score(state, it) }
        val pool = buildPool(state, cap) ?: return prior

        val cands = prior.take(candidates)
        val c = cands.size
        val rnd = Random(System.nanoTime())
        val worlds = List(samples) { sampleWorld(state, pool, rnd) }

        val total = DoubleArray(c)
        val done = IntArray(c)
        val next = AtomicInteger(0)
        val lock = Any()
        val deadline = System.nanoTime() + budgetMs * 1_000_000L
        val tasks = c * samples
        val threads = ArrayList<Thread>()
        for (w in 0 until min(4, tasks)) {
            val job = Runnable {
                while (true) {
                    val t = next.getAndIncrement()
                    if (t >= tasks || System.nanoTime() > deadline) break
                    val ci = t % c          // world-major order: every candidate gets
                    val wi = t / c          // its first samples before any gets its last
                    val mv = cands[ci]
                    val value = try {
                        val after = applyInWorld(worlds[wi], cap, mv[0], mv[1])
                        when {
                            after == null -> 0.0
                            Solver.isSolved(after, cap) -> 100.0
                            else -> {
                                val sol = Solver.solve(after, cap, perSolveMs)
                                if (sol == null) 0.0 else 100.0 - sol.size
                            }
                        }
                    } catch (e: Throwable) {
                        0.0
                    }
                    synchronized(lock) {
                        total[ci] += value
                        done[ci]++
                    }
                }
            }
            val th = Thread(null, job, "ballsort-sample-$w", 48L * 1024 * 1024)
            th.start()
            threads.add(th)
        }
        for (th in threads) th.join()

        val rating = HashMap<Int, Double>()
        for (i in 0 until c) {
            if (done[i] == 0) continue
            val empties = Solver.applyMove(state, cands[i]).count { it.isEmpty() }
            rating[cands[i][0] * 100 + cands[i][1]] = total[i] / done[i] + EMPTY_TUBE_BONUS * empties
        }
        return legal.sortedWith(
            compareByDescending<IntArray> { rating[it[0] * 100 + it[1]] ?: -1e9 }
                .thenByDescending { score(state, it) }
        )
    }

    /** The move as the game would play it in a fully known world (its run may be longer). */
    private fun applyInWorld(world: List<List<Int>>, cap: Int, from: Int, to: Int): List<List<Int>>? {
        for (m in Solver.legalMoves(world, cap, true)) {
            if (m[0] == from && m[1] == to) return Solver.applyMove(world, m)
        }
        return null
    }

    /** One-line summary for the run log. */
    fun describe(state: List<List<Int>>, cap: Int): String {
        val hidden = state.sumOf { t -> t.count { it < 0 } }
        val pool = buildPool(state, cap)
        return "hidden=$hidden" + if (pool == null) " (counts inconsistent - using heuristic)" else ""
    }

    private fun score(state: List<List<Int>>, mv: IntArray): Double {
        val src = state[mv[0]]
        val dst = state[mv[1]]
        val left = src.size - mv[2]
        var s = 0.0
        s += if (dst.isNotEmpty()) 4.0 else -1.0      // pile onto a matching colour
        if (left > 0 && src[left - 1] < 0) s += 3.0   // uncovers a hidden ball
        if (left == 0) s += 2.0                       // empties a tube
        return s
    }

    /** The multiset of balls that are not visible: cap per colour minus what we can see. */
    private fun buildPool(state: List<List<Int>>, cap: Int): List<Int>? {
        val total = state.sumOf { it.size }
        if (cap <= 0 || total % cap != 0) return null
        val known = HashMap<Int, Int>()
        var hidden = 0
        for (t in state) for (c in t) {
            if (c >= 0) known[c] = (known[c] ?: 0) + 1 else hidden++
        }
        val numColors = total / cap
        if (known.size > numColors || known.values.any { it > cap }) return null
        val pool = ArrayList<Int>()
        for ((c, n) in known) repeat(cap - n) { pool.add(c) }
        var nid = (known.keys.maxOrNull() ?: -1) + 1
        for (i in 0 until numColors - known.size) {   // colours we haven't seen at all yet
            repeat(cap) { pool.add(nid) }
            nid++
        }
        return if (pool.size == hidden) pool else null
    }

    private fun sampleWorld(state: List<List<Int>>, pool: List<Int>, rnd: Random): List<List<Int>> {
        val shuffled = pool.toMutableList()
        shuffled.shuffle(rnd)
        var p = 0
        val out = ArrayList<List<Int>>()
        for (t in state) {
            val nt = ArrayList<Int>()
            for (c in t) nt.add(if (c < 0) shuffled[p++] else c)
            out.add(nt)
        }
        return out
    }
}
