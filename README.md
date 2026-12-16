# BallSort Bot

Floating SOLVE / DRY / STOP buttons for a ball-sort game. Uses an Accessibility
Service to take screenshots and tap, so no root, ADB or "draw over other apps"
permission is needed.

## Build
Push this folder to a GitHub repo (keep the `.github` folder). The "Build APK"
workflow runs on every push (or Actions > Build APK > Run workflow). Download
`BallSortBot-debug-apk` from the run's Artifacts, unzip, install `app-debug.apk`.

## Install notes (Samsung)
- Auto Blocker blocks installing APKs: turn it off while installing.
- If Accessibility is greyed out: Settings > Apps > BallSort Bot > top-right menu
  > Allow restricted settings.
- Settings > Accessibility > Installed apps > BallSort Bot > On.

## Speed
Open the app and pick Slow / Normal / Fast / Turbo / Max, or tap the SPEED chip
on the floating panel (it can be changed while a level is running). Slower
presets wait longer between taps and re-read the board after every move; Turbo
and Max play several moves between screenshots on normal levels (hidden levels
always re-read after every move). If the game misses taps, go one step slower.
The numbers for each preset are in `Speed.kt`.

## Hidden ("?") levels
When some balls are hidden, the bot plays one move at a time: it imagines the
hidden balls (every colour has exactly as many balls as a full tube), picks the
move that keeps the level solvable in most imagined worlds, plays it, reads the
board again (the move may reveal a ball) and repeats. When nothing is hidden any
more it switches to a normal full solve. This cannot be perfect - some hidden
levels need luck. If the status says "Stuck", use Undo (or add a tube) in the
game and press SOLVE again: it re-reads whatever is on screen.

## Finished tubes
A completed tube gets a coloured cap in the game. The reader ignores flat,
thin shapes like that, so caps are not mistaken for an extra ball.

## Tuning
Constants live in `Vision.kt` (`Config`): board region, colour tolerance,
the colour of the "?" discs (`HIDDEN_R/G/B`), replans, ad wait.

## Buttons
SOLVE = play one level (re-reads the board after every move and re-plans if
something went wrong); AUTO = keep going level after level; DRY = read + solve
only; STOP; LOG = copy the run log to the clipboard; KILL AD = after a level is
solved, wait a few seconds, press Home, kill the game's process and reopen it.

## Level-complete screen
The bot recognises the yellow "Next" button on the "Great!" screen. It ends a level as soon as
that screen appears (so the dimmed board isn't misread as "Colours unclear"), and in AUTO it taps
Next - after the game reopens (KILL AD) or straight away (KILL AD off).
