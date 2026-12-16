package com.example.ballsortbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.GestureResultCallback
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class BotService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var panel: LinearLayout? = null
    private var statusView: TextView? = null
    private var buttonRow: LinearLayout? = null
    private var lp: WindowManager.LayoutParams? = null
    private var collapsed = false

    @Volatile private var running = false
    @Volatile private var cancel = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        buildOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        cancel = true
        panel?.let { try { wm?.removeView(it) } catch (e: Exception) {} }
        panel = null
        return super.onUnbind(intent)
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
        t.layoutParams = p
        return t
    }

    private fun buildOverlay() {
        val windowManager = wm ?: return
        val p = LinearLayout(this)
        p.orientation = LinearLayout.VERTICAL
        p.setPadding(dp(6), dp(6), dp(6), dp(6))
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

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL

        val handle = chip("\u2261", 0xFF555577.toInt())
        val solve = chip("SOLVE", 0xFF2E9E4F.toInt())
        val dry = chip("DRY", 0xFF3A6FD8.toInt())
        val stop = chip("STOP", 0xFFC0392B.toInt())
        row.addView(handle)

        val buttons = LinearLayout(this)
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.addView(solve)
        buttons.addView(dry)
        buttons.addView(stop)
        row.addView(buttons)
        p.addView(row)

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
        params.y = (resources.displayMetrics.heightPixels * 0.115).toInt()

        solve.setOnClickListener { start(false) }
        dry.setOnClickListener { start(true) }
        stop.setOnClickListener { cancel = true; say("Stopping...") }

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
        buttonRow = buttons
        lp = params
        windowManager.addView(p, params)
    }

    private fun toggleCollapsed() {
        collapsed = !collapsed
        val vis = if (collapsed) View.GONE else View.VISIBLE
        buttonRow?.visibility = vis
        statusView?.visibility = vis
    }

    private fun say(text: String) {
        main.post { statusView?.text = text }
    }

    private fun setOverlayVisible(visible: Boolean) {
        main.post { panel?.visibility = if (visible) View.VISIBLE else View.INVISIBLE }
    }

    // ------------------------------------------------------------ run control
    private fun start(dry: Boolean) {
        if (running) {
            say("Already running (tap STOP)")
            return
        }
        running = true
        cancel = false
        val r = Runnable {
            try {
                play(dry)
            } catch (t: Throwable) {
                say("Error: " + (t.message ?: t.javaClass.simpleName))
            } finally {
                running = false
                setOverlayVisible(true)
            }
        }
        Thread(null, r, "ballsort-bot", 64L * 1024 * 1024).start()
    }

    private fun play(dry: Boolean) {
        for (pass in 1..Config.MAX_PASSES) {
            say("Reading board...")
            val bmp = captureHidden()
            if (bmp == null) {
                say("Screenshot failed")
                return
            }
            val board = Vision.read(bmp)
            if (board == null) {
                say("Can't read board (finished?)")
                return
            }
            val cap = board.cap
            if (Solver.isSolved(board.state, cap)) {
                say("Solved!")
                return
            }
            if (!board.balanced && !dry) {
                say("Colours unclear - try DRY, then adjust")
                return
            }
            val sol = Solver.solve(board.state, cap)
            if (sol == null) {
                say("No solution found")
                return
            }
            val info = "${board.state.size} tubes, ${board.palette.size} colours, ${sol.size} moves"
            if (dry) {
                say((if (board.balanced) "OK: " else "WARNING colours: ") + info)
                return
            }
            say("Playing: $info")
            tap(board.safe.first, board.safe.second)   // give the game focus
            Thread.sleep(600)
            val periodMs = (1000.0 / Config.MOVES_PER_SEC).toLong()
            for ((n, mv) in sol.withIndex()) {
                if (cancel) {
                    say("Stopped")
                    return
                }
                say("Move ${n + 1}/${sol.size}")
                val t0 = System.currentTimeMillis()
                val a = board.taps[mv[0]]
                val b = board.taps[mv[1]]
                if (!tap(a.first, a.second)) {
                    say("Tap failed")
                    return
                }
                Thread.sleep(Config.TAP_GAP_MS)
                if (!tap(b.first, b.second)) {
                    say("Tap failed")
                    return
                }
                val left = periodMs - (System.currentTimeMillis() - t0)
                if (left > 0) Thread.sleep(left)
            }
            Thread.sleep(1500)   // let the last animation finish, then re-check
        }
        say("Gave up after ${Config.MAX_PASSES} passes")
    }

    // ------------------------------------------------------------ screen + taps
    private fun captureHidden(): Bitmap? {
        setOverlayVisible(false)
        Thread.sleep(250)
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

    private fun tap(x: Int, y: Int): Boolean {
        val path = Path()
        path.moveTo(x.toFloat(), y.toFloat())
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50))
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
