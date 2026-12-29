# Corridor Coach (Pvbot)

Android assistant for the 9×9 two-player corridor race game shown in the supplied screenshots.

## Implemented
- Kotlin Android application shell (minSdk 26, JDK 17, Android SDK 35).
- Android MediaProjection screen capture with explicit user consent.
- Floating, non-interactive status/recommendation overlay.
- Initial visual localization of the green and orange goal rows and 9×9 board geometry.
- Initial color-based detection of the two player markers and horizontal/vertical wall candidates.
- On-device ML Kit text recognition for the numeric wall counters in the player panels.
- Rule engine with shortest-path search, legal wall placement/path-preservation checks, jump and diagonal move handling.
- Tactical wall evaluation with a one-wall opponent reply lookahead.
- GitHub Actions workflow for unit tests and debug APK artifact.

## Run on Android
1. Download `corridor-coach-debug-apk` from the latest successful run in GitHub Actions.
2. Install `app-debug.apk` on an Android device (Android 8.0+).
3. Open Corridor Coach and grant the “display over other apps” permission.
4. Tap “Включить анализ экрана” and approve Android's screen-capture prompt.
5. Switch to the game. The overlay reports recognition state and, when the board and both markers are unambiguous, a recommended move or wall.

## Recognition and strategy limitations
This is an initial implementation, not yet validated against live gameplay on the target device. The board, marker, wall, and OCR detectors are heuristic and may need calibration for the game's exact art, device scaling, and UI language. Wall placement recommendations are withheld until the user's remaining-wall counter is read. If either player marker is ambiguous, the app does not issue a move recommendation. Verify every suggested action before applying it in a live match.

The engine models the supplied 9×9 layout and Quoridor-like wall geometry. Full rule accuracy, turn detection, player identity calibration, and strategy quality still require testing against complete recordings and real device captures.

## Loss replay regression
A new replay-based regression has been registered from `screen-20261229-120543.mp4`:
- At approximately 02:58, Fichi has 0/10 walls left and is one row from the green goal.
- The opponent has 3/10 walls left, is one row from the orange goal, and the UI indicates the opponent's turn.
- This is an immediate opponent winning threat. The engine must evaluate turn order and remaining moves/walls, not only compare shortest-path distances.
- Exact intermediate wall coordinates must be reconstructed frame-by-frame before this recording can serve as a full deterministic replay fixture.

Tracking issue: https://github.com/fichitech/Pvbot/issues/1

## Build
GitHub Actions runs unit tests and builds a debug APK on pushes to `main` and manual workflow dispatch. JDK 17 and Android SDK 35 are used.
