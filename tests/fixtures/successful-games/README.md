# Successful-game visual regression baseline

These fixtures are user-confirmed **wins for Fichi** and are intended as positive reference cases for the Android screen recognizer and Quoridor-like move advisor.

## Board contract

- Board: 9 columns × 9 rows.
- Fichi's target: green row at the top.
- Opponent's target: orange row at the bottom.
- A wall is one segment, horizontal or vertical, spanning two adjacent cell edges.
- Each player starts with 10 wall segments.
- A legal wall must not overlap another wall and must leave at least one route from each pawn to its target.
- The advisor must only recommend an action on Fichi's turn.

## What each successful screenshot must validate

1. Detect the 9×9 grid and normalize cell/edge coordinates.
2. Detect both pawns independently; glow/selection rings must not be mistaken for extra pawns.
3. Detect all visible horizontal and vertical wall segments, including walls placed by the opponent.
4. Read each player's remaining-wall counter independently; do not silently convert an unreadable counter to zero.
5. Rebuild the board from the current frame instead of only applying changes initiated by the local player.
6. Recompute shortest legal paths for both players after every observed move or wall placement.
7. Recommend a pawn move or a legal wall placement only when it is Fichi's turn.
8. Keep the recommendation hidden/marked stale while the opponent is moving or while the board parse is uncertain.

## Strategy regression expectations

- A winning fixture must replay to a state in which Fichi reaches the green target before the opponent reaches the orange target.
- The engine must not assume that a visually short route is reachable through a wall.
- Wall recommendations must be evaluated by the resulting turn-aware race, not just by increasing the opponent's path length.
- Never recommend a wall that blocks every route to either goal.
- If the screenshot is ambiguous, show "не удалось уверенно распознать поле" and withhold the move recommendation rather than inventing a board state.

## Source and limitation

The user supplied screenshots and confirmed that the pictured games were won by Fichi. They are positive visual/strategy references, not complete move-by-move logs. Exact move replay requires screenshots/video frames with timestamps or a recorded sequence of pawn moves and wall placements. Do not treat a single screenshot as proof of the preceding move history.

## Acceptance criteria

- Both players' pawns and walls are detected from a screenshot after either player's turn.
- The detected state remains stable across consecutive frames with no board change.
- A newly placed opponent wall changes the reconstructed wall map even when Fichi did not touch the screen.
- Recommendation coordinates map to the correct cell/edge on the 9×9 board.
- In replayable winning games, the advisor's chosen actions are legal and do not turn a verified win into a forced loss.
