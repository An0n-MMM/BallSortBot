package com.example.ballsortbot

import android.content.Context

/** One speed preset. Lower numbers = faster = more chance the game misses a tap. */
class Speed(
    val label: String,
    val tapMs: Long,         // how long each tap lasts
    val tapGapMs: Long,      // between choosing a tube and tapping the destination
    val moveWaitMs: Long,    // after a move, wait for the ball animation
    val shotDelayMs: Long,   // after hiding the overlay, before the screenshot
    val verifyEvery: Int,    // normal levels: re-read the board after this many moves
    val blurb: String
)

object Speeds {
    val all: List<Speed> = listOf(
        Speed("Slow", 60, 250, 1100, 300, 1, "Safest. Re-checks the board after every move."),
        Speed("Normal", 50, 120, 700, 250, 1, "Default. Re-checks the board after every move."),
        Speed("Fast", 40, 70, 420, 150, 1, "Re-checks after every move, with shorter waits."),
        Speed("Turbo", 30, 50, 330, 120, 4, "Re-checks every 4 moves (hidden levels: every move)."),
        Speed("Max", 25, 35, 260, 100, 8, "Re-checks every 8 moves. Replans if the game lags.")
    )

    private const val PREFS = "ballsort"
    private const val KEY = "speed"
    private const val DEFAULT = 1

    fun index(ctx: Context): Int {
        val i = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, DEFAULT)
        return i.coerceIn(0, all.size - 1)
    }

    fun get(ctx: Context): Speed = all[index(ctx)]

    fun set(ctx: Context, i: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY, i.coerceIn(0, all.size - 1)).apply()
    }

    /** Switch to the next preset (wraps around) and return it. */
    fun cycle(ctx: Context): Speed {
        set(ctx, (index(ctx) + 1) % all.size)
        return get(ctx)
    }
}
