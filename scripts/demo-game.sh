#!/usr/bin/env bash
#
# Plays a demo game against a running backend, using only the public REST API, while
# watch-game.mjs prints the live WebSocket events.
#
#   scripts/demo-game.sh [--raw]
#
# The story: Ann and Bob join. Ann keeps pressing Bingo too early and strikes out. Bob never
# claims, so after the last number and the last chance, the server gives Bob the win, since he
# is the only player left.
#
# Run the backend with fast timers first, or the game takes about 7 minutes:
#
#   ./mvnw spring-boot:run -Dspring-boot.run.arguments="--bingo.call-interval=200ms --bingo.last-chance=5s"
#
# --raw is passed to watch-game.mjs to show the STOMP frames too. Set BINGO_URL for a server other
# than http://localhost:8080. Needs curl, jq, and Node 22 or newer.

set -euo pipefail

BASE=${BINGO_URL:-http://localhost:8080}
API="$BASE/api/games"
HERE=$(dirname "$0")

for tool in curl jq node; do
	command -v "$tool" >/dev/null || { echo "This script needs $tool." >&2; exit 1; }
done
curl -sf "$API" >/dev/null || { echo "No backend at $BASE. Start it first (see the top of this script)." >&2; exit 1; }

say() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
post() { curl -sf -X POST -H 'Content-Type: application/json' "$@"; }

say "Create a game and join Ann and Bob"
GAME=$(post "$API" | jq -r .id)
echo "game $GAME"
ANN=$(post "$API/$GAME/players" -d '{"name":"Ann"}' | jq -r .playerId)
post "$API/$GAME/players" -d '{"name":"Bob"}' >/dev/null
echo "Ann's player ID (her secret): $ANN"

say "Start watching the game's live events"
node "$HERE/watch-game.mjs" "$GAME" "$@" &
WATCHER=$!
trap 'kill $WATCHER 2>/dev/null || true' EXIT
sleep 1

say "Start the game"
post "$API/$GAME/start" | jq -c '{status, players}'
sleep 1

say "Ann presses Bingo four times, far too early"
for _ in 1 2 3 4; do
	post "$API/$GAME/players/$ANN/claims" | jq -c .
	sleep 0.3
done

say "Nobody else claims. Waiting for the numbers to run out..."
until [ "$(curl -sf "$API/$GAME" | jq -r .lastChanceUntil)" != null ]; do sleep 1; done
curl -sf "$API/$GAME" | jq -c '{status, lastChanceUntil, called: (.calledNumbers | length)}'

say "...and for the last chance to end"
until [ "$(curl -sf "$API/$GAME" | jq -r .status)" = FINISHED ]; do sleep 1; done
wait "$WATCHER" || true

say "Final game view"
curl -sf "$API/$GAME" | jq -c '{status, winner, winClaimed, disqualified, sequence}'
