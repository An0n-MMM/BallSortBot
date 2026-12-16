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

## Tuning
Constants live in `Vision.kt` (`Config`): board region, colour tolerance,
moves per second, tap gap.
