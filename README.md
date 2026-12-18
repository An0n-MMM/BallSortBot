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

## Other sorting games (SETUP)
Without a setup the bot auto-detects the original game, as before. For any other game:

1. Open it on a **fresh level** and tap **SETUP**. The screen freezes with a toolbar.
2. **TUBE**: drag a box around one tube's ball area (bottom of the lowest ball to the top of
   the highest position). Tap the other tubes, empty ones too, to copy the box.
3. **BALLS -/+** sets balls per tube. **SQUARE -/+** and **MOVE** put each square on a ball.
4. **EMPTY**: tap two or three empty positions. **HIDDEN**: tap a "?" ball, if the game has them.
5. **GROUP/TAP** / **1 BALL/TAP**: whether one move carries all matching top balls, or one.
6. **TEST**: each square shows a letter (colour), `-` (empty) or `?`. Then **SAVE**.
7. A level with a different arrangement: **SETUP** again, **NEW**. The bot picks the layout
   that reads correctly.
8. **BUTTON** (optional): on the win screen or menu, open SETUP and mark Next / Play so AUTO
   can carry on. Then **SAVE**.

Layouts are saved per game. **REMOVE** every layout and SAVE to go back to auto-detect.
If you play several games, leave "game app" on Auto-detect so KILL AD reopens the right one.

Rules assumed: move only onto the same colour or into an empty tube, all tubes in a level hold
the same number, and each colour fills exactly one tube. Balls, blocks or water layers work if
each position has a distinct flat colour under its square. Games with different rules will not.

## Selected tubes, start screens and stuck levels
* A raised tube or lifted ball is spotted by comparing the space above each tube with how it
  looked at the start of the level, then tapped again to put it down. Press SOLVE with
  nothing selected. Draw boxes to just the top ball position, not the whole glass.
* After every move the bot waits until the screen stops moving. For very slow pours raise
  **PAUSE** in SETUP.
* **START** (SETUP, on the game's opening screen): pressed after the game is reopened.
* **RESET** (SETUP, during a level): the game's restart button.
* **STUCK** chip on the panel, when a level can't be solved: STOP (stay put), EXIT (close the
  game), RESET+EXIT, or RETRY (reset, reopen, try again, up to 5 times).

## WAIT time
**WAIT: AUTO** watches the screen until each animation finishes. For speed, use **-** / **+**
(50 ms steps, or tap the WAIT chip to flip between AUTO and your time). The bot then taps the
next move after exactly that long, without screenshots, and checks the board once at the end.
If it sees missed moves it replans and says to try WAIT +; after three misses it falls back to
AUTO for that level. Start around 800 and go down until misses appear, then up two steps.
SPEED still sets the gap between the two taps of one move. Hidden levels also wait the set
time, then take one screenshot per move.

## Tubes that move, appear or disappear
The bot learns the tube outline from your boxes and searches the screen for it, so shifted
rows and extra tubes are picked up. To switch this on, open **SETUP** on a level where the
boxes line up and tap **SAVE**. **FIND** in SETUP does the same search on demand: box two tubes
(one empty, one full), tap FIND, check the result. All tubes must look alike and hold the same
number; a short bonus tube isn't supported. If a tube is added while the bot is stopped, just
press SOLVE again.

**Updating from the first build:** uninstall the old app once. This version ships a fixed signing
key, so later builds install over it.
