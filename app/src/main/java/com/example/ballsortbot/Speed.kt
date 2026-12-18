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
    val adWaitMs: Long,      // KILL AD: wait after a solved level before closing the game
    val blurb: String
)

object Speeds {
    val all: List<Speed> = listOf(
        Speed("Slow", 60, 250, 1100, 300, 1, 3500, "Safest. Re-checks the board after every move."),
        Speed("Normal", 50, 120, 700, 250, 1, 2500, "Default. Re-checks the board after every move."),
        Speed("Fast", 40, 70, 420, 150, 1, 1800, "Re-checks after every move, with shorter waits."),
        Speed("Turbo", 30, 50, 330, 120, 4, 1200, "Re-checks every 4 moves (hidden levels: every move)."),
        Speed("Max", 25, 35, 260, 100, 8, 1000, "Re-checks every 8 moves. Replans if the game lags.")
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

/** The game app that KILL AD closes and reopens (chosen in the app; auto-detected if not set). */
object GameApp {
    private const val KEY = "game_pkg"

    fun get(ctx: Context): String? =
        ctx.getSharedPreferences("ballsort", Context.MODE_PRIVATE).getString(KEY, null)

    fun set(ctx: Context, pkg: String?) {
        ctx.getSharedPreferences("ballsort", Context.MODE_PRIVATE).edit().putString(KEY, pkg).apply()
    }
}

/** What to do when a level can't be solved. */
object OnStuck {
    const val STOP = 0
    const val EXIT = 1
    const val RESET_EXIT = 2
    const val RETRY = 3
    val labels = listOf("STOP", "EXIT", "RESET+EXIT", "RETRY")

    fun get(ctx: Context): Int =
        ctx.getSharedPreferences("ballsort", Context.MODE_PRIVATE).getInt("on_stuck", STOP)

    fun cycle(ctx: Context): Int {
        val next = (get(ctx) + 1) % labels.size
        ctx.getSharedPreferences("ballsort", Context.MODE_PRIVATE).edit().putInt("on_stuck", next).apply()
        return next
    }
}

/**
 * How long to wait after each move. AUTO watches the screen until the animation stops.
 * A set time just waits that long, with no screenshots between moves.
 */
object Waiting {
    const val AUTO = -1
    private const val STEP = 50
    private const val MAX = 5000

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ballsort", Context.MODE_PRIVATE)

    fun ms(ctx: Context): Int = prefs(ctx).getInt("wait_ms", AUTO)

    private fun lastTime(ctx: Context): Int = prefs(ctx).getInt("wait_last", 800)

    /** Switch between AUTO and the last set time. */
    fun toggle(ctx: Context) {
        prefs(ctx).edit().putInt("wait_ms", if (ms(ctx) == AUTO) lastTime(ctx) else AUTO).apply()
    }

    /** One step shorter (-1) or longer (+1). From AUTO, starts at the last set time. */
    fun nudge(ctx: Context, direction: Int) {
        val now = ms(ctx)
        val next = if (now == AUTO) lastTime(ctx) else (now + direction * STEP).coerceIn(0, MAX)
        prefs(ctx).edit().putInt("wait_ms", next).putInt("wait_last", next).apply()
    }

    fun label(ctx: Context): String = ms(ctx).let { if (it == AUTO) "WAIT: AUTO" else "WAIT: ${it}ms" }
}
