# bingo-backend

Spring Boot backend for Real-Time Bingo. It owns the game rules and
authoritative game state, and publishes game events to Kafka. For
design, plans, and project history, see [DEVELOPMENT.md](DEVELOPMENT.md).
For the REST API that clients use, see [API.md](API.md); for the game
events published to Kafka, see [EVENTS.md](EVENTS.md).

## Requirements

-   Java 25+
-   Docker with Compose (the app starts Kafka from `compose.yaml`)

## Run

``` bash
./mvnw spring-boot:run
```

Once it is running:

-   Swagger UI (browse and try the REST API): <http://localhost:8080/swagger-ui.html>
-   OpenAPI spec: <http://localhost:8080/v3/api-docs>
-   Live game events (STOMP over WebSocket): `ws://localhost:8080/ws`
-   Kafka UI: <http://localhost:8081>

## Demo game

`scripts/demo-game.sh` plays a game against the running app through the
REST API, while `scripts/watch-game.mjs` prints its live WebSocket
events. Ann presses Bingo too early until she is disqualified; nobody
else claims, so when the last chance ends the server gives Bob the win.
It needs `curl`, `jq`, and Node 22+.

Start the app with fast timers, or the game takes about 7 minutes:

``` bash
./mvnw spring-boot:run -Dspring-boot.run.arguments="--bingo.call-interval=200ms --bingo.last-chance=5s"
```

Then, in another terminal:

``` bash
scripts/demo-game.sh          # one line per event
scripts/demo-game.sh --raw    # also every STOMP frame sent and received
```

To watch any game, such as one you are playing in Swagger UI:

``` bash
node scripts/watch-game.mjs <gameId> [--raw]
```

The watcher follows the sync steps in [EVENTS.md](EVENTS.md): it
subscribes, fetches the game view, and drops events the view already
includes, the way a real client should.

## Test

``` bash
./mvnw test
```

Tests share one embedded Kafka broker, so they do not need Docker.
