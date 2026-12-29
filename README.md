# Corridor Coach (Pvbot)

Android assistant for a two-player 9×9 corridor race game. The project is being built in stages: first a deterministic rules/search engine and tests, then screen capture/recognition, tactical overlay, and APK packaging.

## Current scope
- 9×9 board model and pathfinding
- Legal horizontal/vertical wall placement with path-preservation checks
- Tactical move evaluation and opponent-response search
- Android app shell and automated debug APK build

## Important
The game screenshots suggest Quoridor-like rules, but the exact rules for diagonal movement, jumping, wall length/placement, and turn order must be verified against a complete match recording before the engine can be considered game-accurate. Screen recognition and overlay guidance are planned and are not yet implemented.

## Build
Open in Android Studio with JDK 17 and Android SDK 35, or use the GitHub Actions workflow to build the debug APK.
