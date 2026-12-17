package com.example.ballsortbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.GestureDescription
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class BotService : AccessibilityService() {

    private enum class Res { DONE, FAILED, STOPPED }
    private class Look(val shotOk: Boolean, val board: Board?, val next: Pair<Int, Int>? = null)

    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var panel: LinearLayout? = null
    private var statusView: TextView? = null
    private var collapsibles: List<View> = emptyList()
    private var collapsed = false

    @Volatile private var running = false
    @Volatile private var cancel = false
    @Volatile private var killAds = true
    @Volatile private var lastPkg: String? = null

    private val logBuf = StringBuilder()
    private var profile: Profile? = null       // hand-made layouts for the game being played
    private var editor: Editor? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val p = event?.packageName?.toString() ?: return
        if (p == packageName || p == "com.android.systemui" ||
            p.contains("inputmethod") || p.contains("launcher")
        ) return
        lastPkg = p
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        cancel = true
        closeEditor()
        panel?.let { try { wm?.removeView(it) } catch (e: Exception) { } }
        panel = null
        return super.onUnbind(intent)
    }

    // ------------------------------------------------------------ logging
    private fun log(msg: String) {
        Log.d("BallSort", msg)
        synchronized(logBuf) {
            logBuf.append(SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()))
                .append(' ').append(msg).append('\n')
            if (logBuf.length > 30000) logBuf.delete(0, logBuf.length - 20000)
        }
    }

    private fun say(text: String) {
        log(text)
        main.post { statusView?.text = text }
    }

    private fun copyLog() {
        val text = synchronized(logBuf) { logBuf.toString() }
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("ballsort log", text))
        statusView?.text = "Log copied - paste it in chat"
    }

    private fun logBoard(b: Board) {
        val letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val sb = StringBuilder("tubes:")
        for ((i, t) in b.state.withIndex()) {
            sb.append(' ').append(i + 1).append('=')
            if (t.isEmpty()) {
                sb.append('-')
            } else {
                for (c in t) sb.append(letters.getOrElse(c) { '?' })
            }
        }
        log(sb.toString())
        val pal = StringBuilder("colours:")
        for ((i, p) in b.palette.withIndex()) {
            pal.append(' ').append(letters.getOrElse(i) { '?' }).append('=')
                .append(String.format("#%02x%02x%02x", p[0], p[1], p[2]))
        }
        pal.append(" balanced=").append(b.balanced)
        log(pal.toString())
    }

    // ------------------------------------------------------------ overlay UI
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun chip(label: String, color: Int): TextView {
        val t = TextView(this)
        t.text = label
        t.setTextColor(Color.WHITE)
        t.textSize = 14f
        t.gravity = Gravity.CENTER
        t.setPadding(dp(12), dp(8), dp(12), dp(8))
        val bg = GradientDrawable()
        bg.setColor(color)
        bg.cornerRadius = dp(10).toFloat()
        t.background = bg
        val p = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        p.marginEnd = dp(6)
        p.bottomMargin = dp(4)
        t.layoutParams = p
        return t
    }

    private fun setChipColor(t: TextView, color: Int) {
        val bg = GradientDrawable()
        bg.setColor(color)
        bg.cornerRadius = dp(10).toFloat()
        t.background = bg
    }

    private fun hrow(vararg views: View): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        for (v in views) r.addView(v)
        return r
    }

    private fun buildOverlay() {
        val windowManager = wm ?: return
        val p = LinearLayout(this)
        p.orientation = LinearLayout.VERTICAL
        p.setPadding(dp(6), dp(6), dp(6), dp(2))
        val pbg = GradientDrawable()
        pbg.setColor(0xCC202030.toInt())
        pbg.cornerRadius = dp(14).toFloat()
        p.background = pbg

        val status = TextView(this)
        status.text = "Ready"
        status.setTextColor(Color.WHITE)
        status.textSize = 11f
        status.setPadding(dp(4), 0, dp(4), dp(4))
        p.addView(status)

        val handle = chip("\u2261", 0xFF555577.toInt())
        val solve = chip("SOLVE", 0xFF2E9E4F.toInt())
        val auto = chip("AUTO", 0xFF8E44AD.toInt())
        val dry = chip("DRY", 0xFF3A6FD8.toInt())
        val stop = chip("STOP", 0xFFC0392B.toInt())
        val logChip = chip("LOG", 0xFF777777.toInt())
        val kill = chip("KILL AD: ON", 0xFFD68910.toInt())
        val setup = chip("SETUP", 0xFF00838F.toInt())
        val speed = chip("SPEED: " + Speeds.get(this).label.uppercase(Locale.US), 0xFF16A085.toInt())

        val buttons1 = hrow(solve, auto)
        val row1 = hrow(handle, buttons1)
        val row2 = hrow(dry, stop, logChip)
        val row4 = hrow(setup)
        val row3 = hrow(kill, speed)
        p.addView(row1)
        p.addView(row2)
        p.addView(row3)
        p.addView(row4)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.x = dp(8)
        params.y = (resources.displayMetrics.heightPixels * 0.07).toInt()

        setup.setOnClickListener { openEditor() }
        solve.setOnClickListener { start(false, false) }
        auto.setOnClickListener { start(false, true) }
        dry.setOnClickListener { start(true, false) }
        stop.setOnClickListener { cancel = true; say("Stopping...") }
        logChip.setOnClickListener { copyLog() }
        kill.setOnClickListener {
            killAds = !killAds
            kill.text = if (killAds) "KILL AD: ON" else "KILL AD: OFF"
            setChipColor(kill, if (killAds) 0xFFD68910.toInt() else 0xFF555555.toInt())
        }

        speed.setOnClickListener {
            val sp = Speeds.cycle(this)
            speed.text = "SPEED: " + sp.label.uppercase(Locale.US)
            say("Speed: ${sp.label}")
        }

        handle.setOnTouchListener(object : View.OnTouchListener {
            var sx = 0f
            var sy = 0f
            var ox = 0
            var oy = 0
            var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.rawX; sy = e.rawY; ox = params.x; oy = params.y; moved = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - sx
                        val dy = e.rawY - sy
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        if (moved) {
                            params.x = ox + dx.toInt()
                            params.y = oy + dy.toInt()
                            windowManager.updateViewLayout(p, params)
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) toggleCollapsed()
                    }
                }
                return true
            }
        })

        panel = p
        statusView = status
        collapsibles = listOf(status, buttons1, row2, row3, row4)
        windowManager.addView(p, params)
    }

    private fun toggleCollapsed() {
        collapsed = !collapsed
        val vis = if (collapsed) View.GONE else View.VISIBLE
        for (v in collapsibles) v.visibility = vis
    }

    private fun setOverlayVisible(visible: Boolean) {
        main.post { panel?.visibility = if (visible) View.VISIBLE else View.INVISIBLE }
    }

    // ------------------------------------------------------------ layout editor
    /** The app on screen right now: layouts are saved per game. */
    private fun foregroundPackage(): String? {
        val p = rootInActiveWindow?.packageName?.toString()
        return if (usable(p)) p else detectGamePackage()
    }

    private fun openEditor() {
        if (running || editor != null) {
            say("Stop the bot first")
            return
        }
        val pkg = foregroundPackage()
        if (pkg == null) {
            say("Open the game first, then tap SETUP")
            return
        }
        running = true
        Thread {
            val shot = captureHidden(400)
            main.post {
                if (shot == null) {
                    running = false
                    say("Screenshot failed - try SETUP again")
                } else {
                    showEditor(pkg, shot)
                }
            }
        }.start()
    }

    private fun showEditor(pkg: String, shot: Bitmap) {
        val saved = ProfileStore.load(this, pkg)
        val view = Editor(this, shot, saved) { save ->
            if (save) ProfileStore.save(this, pkg, saved)
            closeEditor()
            say(
                if (!save) "Setup cancelled"
                else if (saved.layouts.isEmpty()) "No layouts: using auto-detect"
                else "Saved ${saved.layouts.size} layout(s) for this game"
            )
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE
        )
        params.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        editor = view
        panel?.visibility = View.GONE
        wm?.addView(view, params)
    }

    private fun closeEditor() {
        val view = editor ?: return
        editor = null
        try { wm?.removeView(view) } catch (e: Exception) { }
        panel?.visibility = View.VISIBLE
        running = false
    }

    // ------------------------------------------------------------ run control
    private fun start(dry: Boolean, auto: Boolean) {
        if (running) {
            say("Already running (tap STOP)")
            return
        }
        running = true
        cancel = false
        val pkg = detectGamePackage()
        val front = foregroundPackage()
        profile = front?.let { ProfileStore.load(this, it) }?.takeIf { it.layouts.isNotEmpty() }
        log("=== start dry=$dry auto=$auto killAds=$killAds game=$pkg layouts=${profile?.layouts?.size ?: "auto"} ===")
        val r = Runnable {
            try {
                session(dry, auto, pkg)
            } catch (t: Throwable) {
                say("Error: " + (t.message ?: t.javaClass.simpleName))
            } finally {
                running = false
                setOverlayVisible(true)
            }
        }
        Thread(null, r, "ballsort-bot", 64L * 1024 * 1024).start()
    }

    private fun usable(p: String?): Boolean =
        p != null && p != packageName && p != "com.android.systemui" &&
            !p.contains("inputmethod") && !p.contains("launcher")

    /** The app chosen in the settings screen, otherwise whatever game is on screen. */
    private fun detectGamePackage(): String? {
        GameApp.get(this)?.let { return it }
        val p = rootInActiveWindow?.packageName?.toString()
        if (usable(p)) return p
        try {
            for (w in windows) {
                val pk = w.root?.packageName?.toString()
                if (usable(pk)) return pk
            }
        } catch (e: Exception) {
            log("window scan failed: " + e.message)
        }
        return lastPkg
    }

    private fun sleepCancelable(ms: Long) {
        var left = ms
        while (left > 0 && !cancel) {
            Thread.sleep(minOf(100L, left))
            left -= 100L
        }
    }

    private fun session(dry: Boolean, auto: Boolean, pkg: String?) {
        var fails = 0
        do {
            val res = playLevel(dry)
            if (dry || cancel || res == Res.STOPPED) break
            if (res == Res.FAILED) {
                // AUTO should keep going: the usual cause is the board still loading or a popup.
                fails++
                if (!auto || fails > 3) {
                    if (auto) say("Giving up after 3 failed tries (see LOG)")
                    return
                }
                say("Couldn't play that - retrying ($fails/3)...")
                sleepCancelable(2500)
                continue
            }
            fails = 0
            if (killAds) {
                val target = pkg ?: detectGamePackage()
                if (target == null) {
                    say("Level done, but I don't know which app to restart - pick it in the BallSort app")
                    return
                }
                say("Level done - closing the game to skip the ad...")
                sleepCancelable(Speeds.get(this).adWaitMs)
                if (cancel) break
                if (!restartGame(target)) return
                if (auto) {
                    say("Waiting for the game to load...")
                    sleepCancelable(Config.RELAUNCH_WAIT_MS)
                    // The game may reopen on the level-complete screen: tap Next, if it is there.
                    lookStable(0, Speeds.get(this), 6, 1000, true)
                }
            } else if (auto) {
                say("Next level soon...")
                sleepCancelable(1500)
                lookStable(0, Speeds.get(this), 6, 1000, true)   // tap Next
            }
        } while (auto && !cancel)
        if (cancel) say("Stopped")
    }

    private fun restartGame(pkg: String): Boolean {
        say("Closing the game...")
        performGlobalAction(GLOBAL_ACTION_HOME)
        sleepCancelable(1500)
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        for (n in 1..2) {      // the first kill sometimes loses to the game still shutting down
            try {
                am.killBackgroundProcesses(pkg)
            } catch (e: Exception) {
                log("kill failed: " + e.message)
            }
            sleepCancelable(700)
        }
        val i = packageManager.getLaunchIntentForPackage(pkg)
        if (i == null) {
            say("Can't reopen the game ($pkg)")
            return false
        }
        if (!Settings.canDrawOverlays(this)) {
            log("WARNING: 'Display over other apps' is off - Android may refuse to reopen the game")
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return try {
            startActivity(i)
            say("Game reopened")
            true
        } catch (e: Exception) {
            say("Can't reopen the game - allow 'Display over other apps' in the BallSort app")
            log("launch failed: " + e)
            false
        }
    }

    // ------------------------------------------------------------ playing
    private fun look(capHint: Int, sp: Speed): Look {
        val bmp = captureHidden(sp.shotDelayMs) ?: return Look(false, null)
        val mine = profile
        if (mine != null) return lookWithLayouts(bmp, mine)
        val board = try {
            Vision.read(bmp, capHint)
        } catch (e: Exception) {
            log("read error: " + e)
            null
        }
        val next = try {
            Vision.findNext(bmp)
        } catch (e: Exception) {
            null
        }
        return Look(true, board, next)
    }

    private fun lookWithLayouts(bmp: Bitmap, mine: Profile): Look {
        val w = bmp.width
        val h = bmp.height
        val pix = IntArray(w * h)
        bmp.getPixels(pix, 0, w, 0, 0, w, h)
        return try {
            Look(true, Reader.read(pix, w, h, mine), Reader.findButton(pix, w, h, mine))
        } catch (e: Exception) {
            log("read error: " + e)
            Look(true, null)
        }
    }

    /** Look until the board reads cleanly (the game may still be loading or animating). */
    private fun lookStable(capHint: Int, sp: Speed, attempts: Int, waitMs: Long, tapNext: Boolean = false): Look {
        var last = Look(false, null)
        for (i in 0 until attempts) {
            if (cancel) break
            last = look(capHint, sp)
            val nx = last.next
            if (tapNext && nx != null) {
                say("Level complete - tapping Next...")
                tap(nx.first, nx.second, sp.tapMs)
                sleepCancelable(1800)
                continue
            }
            val b = last.board
            if (last.shotOk && b != null && b.balanced) return last
            if (i < attempts - 1) {
                say("Waiting for the board (${i + 1}/$attempts)...")
                sleepCancelable(waitMs)
            }
        }
        return last
    }

    private fun doMove(board: Board, mv: IntArray, sp: Speed): Boolean {
        val a = board.taps[mv[0]]
        val b = board.taps[mv[1]]
        // Some games move one ball per pair of taps, so a run of n needs n pairs.
        val times = if (profile?.single == true) mv[2] else 1
        for (n in 1..times) {
            if (!tap(a.first, a.second, sp.tapMs)) return false
            Thread.sleep(sp.tapGapMs)
            if (!tap(b.first, b.second, sp.tapMs)) return false
            if (n < times) Thread.sleep(sp.moveWaitMs)
        }
        return true
    }

    /** A harmless tap so the game has focus. Layout mode has no known-safe spot, so skips it. */
    private fun focusTap(board: Board, sp: Speed) {
        if (board.safe.first >= 0) tap(board.safe.first, board.safe.second, sp.tapMs)
    }

    /**
     * Closed loop: plan, play, then re-read the board (every move, or every few moves on the
     * faster speeds). If the board isn't what the plan expected, re-plan from what is really on
     * screen.
     *
     * Levels with hidden "?" balls can't be planned in one go, so there the loop is:
     * pick the best next move for the balls we can see, play it, read again (a ball may have
     * been revealed), repeat. Once nothing is hidden any more it switches to the normal full plan.
     */
    private fun playLevel(dry: Boolean): Res {
        say("Reading board...")
        var sp = Speeds.get(this)
        val l0 = lookStable(0, sp, 10, 1000, !dry)
        if (!l0.shotOk) {
            say("Screenshot failed")
            return Res.FAILED
        }
        var board: Board = l0.board ?: run {
            say("Can't read the board")
            return Res.FAILED
        }
        val levelCap = board.cap
        var plan: List<IntArray> = emptyList()
        var idx = 0
        var expected = ""
        var replans = 0
        var focused = false
        val visited = HashSet<String>()
        var deselects = 0

        while (!cancel) {
            sp = Speeds.get(this)
            logBoard(board)

            // A ball was left selected (lifted above its tube): put it back before doing anything
            // else, otherwise the next tap would drop it somewhere or be ignored.
            if (board.selected < 0) {
                deselects = 0
            } else if (!dry) {
                deselects++
                if (deselects > 5) {
                    say("Can't put the selected ball back")
                    return Res.FAILED
                }
                say("Ball left selected - putting it back...")
                log("lifted ball in tube ${board.selected + 1}; putting it back (try $deselects)")
                // try 1: tap the same tube again; try 2: tap empty space; then alternate
                val tp = if (deselects % 2 == 1) board.taps[board.selected] else board.safe
                tap(tp.first, tp.second, sp.tapMs)
                sleepCancelable(sp.moveWaitMs + 200)
                val again = look(levelCap, sp)
                val rb = again.board
                if (!again.shotOk || rb == null) {
                    say("Board unreadable after putting the ball back")
                    return Res.FAILED
                }
                board = rb
                continue
            }
            if (Solver.isSolved(board.state, board.cap)) {
                say("Level solved")
                return Res.DONE
            }
            if (!board.balanced && !dry) {
                // maybe a ball is mid-animation: look again a few times before giving up
                val again = lookStable(levelCap, sp, 4, 600)
                val rb = again.board
                if (rb != null && rb.balanced) {
                    board = rb
                    continue
                }
                say("Colours unclear - use DRY to check")
                return Res.FAILED
            }

            var projected: List<List<Int>>

            if (board.hasHidden) {
                // ---------------- hidden level: one move at a time
                val hid = board.state.sumOf { t -> t.count { it < 0 } }
                if (dry) {
                    say("OK (hidden level): ${board.state.size} tubes, $hid hidden balls - plays move by move")
                    return Res.DONE
                }
                plan = emptyList()
                idx = 0
                if (!focused) {
                    focusTap(board, sp)
                    sleepCancelable(600)
                    focused = true
                }
                say("Hidden level ($hid left) - thinking...")
                log(HiddenPlanner.describe(board.state, board.cap))
                visited.add(Solver.canonical(board.state))
                val ranked = HiddenPlanner.rank(board.state, board.cap)
                var mv: IntArray? = null
                for (c in ranked) {
                    if (visited.add(Solver.canonical(Solver.applyMove(board.state, c)))) {
                        mv = c
                        break
                    }
                }
                if (mv == null) {
                    say("Stuck - no new move to try")
                    return Res.FAILED
                }
                log("hidden-level move: ${mv[0] + 1}>${mv[1] + 1}")
                say("Move ${mv[0] + 1} > ${mv[1] + 1} ($hid hidden)")
                if (cancel) break
                if (!doMove(board, mv, sp)) {
                    say("Tap failed")
                    return Res.FAILED
                }
                projected = Solver.applyMove(board.state, mv)
            } else {
                // ---------------- everything visible: full plan
                if (plan.isEmpty() || idx >= plan.size || Solver.canonical(board.state) != expected) {
                    if (plan.isNotEmpty()) {
                        replans++
                        log("board differs from the plan - replanning ($replans)")
                        if (replans > Config.MAX_REPLANS) {
                            say("Lost track of the board")
                            return Res.FAILED
                        }
                    }
                    val sol = Solver.solve(board.state, board.cap)
                    if (sol == null) {
                        say("No solution found")
                        return Res.FAILED
                    }
                    plan = sol
                    idx = 0
                    val info = "${board.state.size} tubes, ${board.palette.size} colours, ${sol.size} moves"
                    log("plan: " + sol.joinToString(" ") { "${it[0] + 1}>${it[1] + 1}" })
                    if (dry) {
                        say((if (board.balanced) "OK: " else "WARNING colours: ") + info)
                        return Res.DONE
                    }
                    say("Playing: $info")
                    if (!focused) {
                        focusTap(board, sp)
                        sleepCancelable(600)
                        focused = true
                    }
                } else {
                    replans = 0   // the board matched the plan, so things are on track
                }

                // play up to `verifyEvery` moves before looking at the screen again
                projected = board.state
                var done = 0
                while (idx < plan.size && done < sp.verifyEvery && !cancel) {
                    val mv = plan[idx]
                    say("Move ${idx + 1}/${plan.size}")
                    if (!doMove(board, mv, sp)) {
                        say("Tap failed")
                        return Res.FAILED
                    }
                    projected = Solver.applyMove(projected, mv)
                    idx++
                    done++
                    if (idx < plan.size && done < sp.verifyEvery) Thread.sleep(sp.moveWaitMs)
                }
                if (cancel) break
                expected = Solver.canonical(projected)
            }

            Thread.sleep(sp.moveWaitMs)
            val lk = look(levelCap, sp)
            if (!lk.shotOk) {
                say("Screenshot failed")
                return Res.FAILED
            }
            val nb = lk.board
            // The "Great!" screen dims the board and has button-like shapes that can read as
            // junk, so trust the Next button (or the plan) rather than the board here.
            if (lk.next != null ||
                (Solver.isSolved(projected, board.cap) && (nb == null || !nb.balanced))
            ) {
                say("Level finished")
                return Res.DONE
            }
            if (nb == null) {
                say("Board unreadable mid-level (popup?)")
                return Res.FAILED
            }
            board = nb
        }
        return Res.STOPPED
    }

    // ------------------------------------------------------------ screen + taps
    private fun captureHidden(delayMs: Long): Bitmap? {
        setOverlayVisible(false)
        Thread.sleep(delayMs)
        val b = capture()
        setOverlayVisible(true)
        return b
    }

    private fun capture(): Bitmap? {
        val latch = CountDownLatch(1)
        var result: Bitmap? = null
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                try {
                    val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                    result = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    screenshot.hardwareBuffer.close()
                } catch (e: Exception) {
                }
                latch.countDown()
            }

            override fun onFailure(errorCode: Int) {
                latch.countDown()
            }
        })
        latch.await(5, TimeUnit.SECONDS)
        return result
    }

    private fun tap(x: Int, y: Int, durMs: Long): Boolean {
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durMs))
            .build()
        val latch = CountDownLatch(1)
        var ok = false
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                ok = true
                latch.countDown()
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                latch.countDown()
            }
        }, null)
        if (!accepted) return false
        latch.await(2, TimeUnit.SECONDS)
        return ok
    }
}
