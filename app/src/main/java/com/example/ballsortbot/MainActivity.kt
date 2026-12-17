package com.example.ballsortbot

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var info: TextView
    private lateinit var speedGroup: RadioGroup
    private lateinit var gameInfo: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(pad, pad * 2, pad, pad)

        info = TextView(this)
        info.textSize = 16f
        root.addView(info)

        val b1 = Button(this)
        b1.text = "Open Accessibility settings"
        b1.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        root.addView(b1)

        val b2 = Button(this)
        b2.text = "App info (restricted settings)"
        b2.setOnClickListener {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            i.data = Uri.parse("package:$packageName")
            startActivity(i)
        }
        root.addView(b2)

        val b3 = Button(this)
        b3.text = "Allow 'Display over other apps'"
        b3.setOnClickListener {
            val i = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            i.data = Uri.parse("package:$packageName")
            startActivity(i)
        }
        root.addView(b3)

        val b4 = Button(this)
        b4.text = "Choose the game app (for KILL AD)"
        b4.setOnClickListener { pickGame() }
        root.addView(b4)

        gameInfo = TextView(this)
        gameInfo.textSize = 13f
        root.addView(gameInfo)

        val speedTitle = TextView(this)
        speedTitle.text = "\nSpeed"
        speedTitle.textSize = 18f
        root.addView(speedTitle)

        val group = RadioGroup(this)
        group.orientation = RadioGroup.VERTICAL
        val current = Speeds.index(this)
        for ((i, sp) in Speeds.all.withIndex()) {
            val rb = RadioButton(this)
            rb.id = 1000 + i
            rb.text = sp.label + " - " + sp.blurb
            rb.textSize = 14f
            group.addView(rb)
            if (i == current) rb.isChecked = true
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            Speeds.set(this, checkedId - 1000)
        }
        speedGroup = group
        root.addView(group)

        val speedNote = TextView(this)
        speedNote.textSize = 12f
        speedNote.text = "You can also change the speed while playing with the SPEED button " +
            "on the floating panel. Faster = less waiting between taps; if the game misses taps, " +
            "go one step slower."
        root.addView(speedNote)

        val help = TextView(this)
        help.textSize = 14f
        help.text = "\nSteps:\n" +
            "1. Accessibility settings > Installed apps > BallSort Bot > turn on.\n" +
            "   If it is greyed out: App info > top-right menu > Allow restricted settings, then retry.\n" +
            "2. Open your ball sort game. Floating buttons appear:\n" +
            "   SOLVE = read board and play it\n" +
            "   DRY = read and solve only (no taps)\n" +
            "   STOP = abort a running solve\n" +
            "   AUTO = keep going level after level\n" +
            "   SPEED = cycle Slow / Normal / Fast / Turbo / Max\n" +
            "   the handle = drag to move, tap to collapse/expand\n" +
            "   Hidden ('?') levels are played one move at a time: the bot re-reads the board after every move because each move can reveal a ball.\n" +
            "3. Use DRY first to check the status line says tubes/colours look right.\n" +
            "4. 'Display over other apps' is only needed so the app can reopen the game after closing it (KILL AD).\n" +
            "5. LOG copies the run log to the clipboard so you can paste it into chat.\n" +
            "\nOTHER GAMES (SETUP)\n" +
            "Open the game on a fresh level and tap SETUP on the panel:\n" +
            "- TUBE: drag a box over one tube's ball area, then tap the other tubes to copy it.\n" +
            "- BALLS -/+: balls per tube. MOVE: nudge squares so each sits on a ball.\n" +
            "- EMPTY: tap a few empty positions. HIDDEN: tap a '?' ball if the game has them.\n" +
            "- GROUP/TAP or 1 BALL/TAP: how the game moves matching balls.\n" +
            "- TEST, then SAVE. Use NEW for each different tube arrangement."
        root.addView(help)

        val scroll = ScrollView(this)
        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refreshGame()
        speedGroup.check(1000 + Speeds.index(this))   // the overlay's SPEED button may have changed it
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )?.contains(packageName) == true
        val overlay = Settings.canDrawOverlays(this)
        info.text = (if (enabled) "Accessibility: ON (floating buttons should be visible).\n"
        else "Accessibility: OFF - enable it in Accessibility settings.\n") +
            (if (overlay) "Display over other apps: allowed." else "Display over other apps: NOT allowed (needed to reopen the game).")
    }

    private fun refreshGame() {
        val pkg = GameApp.get(this)
        val name = if (pkg == null) null else try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        gameInfo.text = if (name == null) "Game app: auto-detect (pick it here if KILL AD says it can't tell which app)"
        else "Game app: $name"
    }

    private fun pickGame() {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { Pair(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
        val names = (listOf<CharSequence>("Auto-detect") + apps.map { it.first }).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Which app is the game?")
            .setItems(names) { _, which ->
                GameApp.set(this, if (which == 0) null else apps[which - 1].second)
                refreshGame()
            }
            .show()
    }
}
