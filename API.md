# Bingo REST API

The HTTP contract shared by every client: the React frontend, lanceBot,
and anything else. For live updates as they happen, subscribe over
WebSocket; see [EVENTS.md](EVENTS.md).

All requests and responses are JSON. IDs are UUIDs.

The running server also describes itself: the OpenAPI spec is at
`/v3/api-docs`, and Swagger UI at `/swagger-ui.html` lets you try each
endpoint from the browser. This document covers the concepts the spec
does not, such as why player IDs are secret.

## Player IDs are secret

Joining a game returns a `playerId`. It is the only thing that lets a
client fetch that player's card or claim Bingo for them, so treat it
like a password:

-   The public game view lists players by **name only**, never by ID.
-   Keep the ID in the client that joined. Use it to reconnect.

This is a stand-in for real authentication, which is not built yet.

## Browsers and CORS

A web page may only call the API from an allowed origin (the scheme,
host, and port the page was loaded from). The list is
`bingo.web.allowed-origins`, by default `http://localhost:*`, so the
Vite dev server can call the backend on another port. The same list
controls WebSocket connections.

For an allowed origin, the server adds CORS headers so the browser lets
the page read the response, including the `Location` header from create
and join. For `POST`s with a JSON body, the browser first checks with
an `OPTIONS` "preflight" request; the server answers it without running
the endpoint. Pages from other origins are refused by the browser.

Clients that are not browsers, such as lanceBot and curl, are not
affected.

## Endpoints

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/games` | Create a game |
| `GET` | `/api/games` | List games |
| `GET` | `/api/games/{gameId}` | Public game state |
| `POST` | `/api/games/{gameId}/players` | Join a game |
| `GET` | `/api/games/{gameId}/players/{playerId}` | Your card (after reconnecting) |
| `POST` | `/api/games/{gameId}/start` | Start the game |
| `POST` | `/api/games/{gameId}/players/{playerId}/claims` | Claim Bingo |

### Create a game

`POST /api/games` → `201 Created`, with a `Location` header for the new
game. The body is a [game](#game).

### List games

`GET /api/games` → `200 OK`

``` json
[
  {"id": "51e4cb87-...", "status": "WAITING_FOR_PLAYERS", "playerCount": 2, "calledCount": 0,
   "createdAt": "2026-12-16T21:25:47.055Z"}
]
```

Newest first. Games do not stay forever: a finished game is removed 30
minutes after it finished, and a game nobody starts is removed an hour
after it was created (`bingo.finished-game-ttl` and
`bingo.unstarted-game-ttl`). After that, asking for the game or its
players gives `404`. A game in progress is never removed; it always
finishes after the last number and the last chance.

### Get a game

`GET /api/games/{gameId}` → `200 OK`, a [game](#game).

### Join a game

`POST /api/games/{gameId}/players`

``` json
{"name": "Lance"}
```

→ `201 Created`, with a `Location` header for the player. The body is a
[player](#player), including the `playerId` to keep.

Names are trimmed and must be unique in the game, ignoring case. Players
can only join before the game starts.

### Get your player

`GET /api/games/{gameId}/players/{playerId}` → `200 OK`, a
[player](#player). Use this to get your card back after reconnecting.

### Start a game

`POST /api/games/{gameId}/start` → `200 OK`, the [game](#game), now
`IN_PROGRESS`. The game needs at least one player. Anyone can start a
game for now.

The server then calls a number every `bingo.call-interval` (5 seconds by
default), starting one interval after the start.

### When the numbers run out

After the 75th number, players get a last chance to claim, for
`bingo.last-chance` (60 seconds by default). The game view's
`lastChanceUntil` says when it ends. Claims work as usual meanwhile.

If no one claims in time, the server ends the game itself. By then every
card is fully marked, so everyone has Bingo. The win goes to the player
whose card completed a line first (with the fewest numbers called). If
several players completed their first line with the same number, one of
them is picked at random. The game view then shows `winClaimed: false`.

### Claim Bingo

`POST /api/games/{gameId}/players/{playerId}/claims` (no body) → `200 OK`

``` json
{"result": "WON", "lines": ["ROW_3", "DIAGONAL_UP"], "strikes": null, "strikesLeft": null}
```

| `result` | Meaning |
|---|---|
| `WON` | Valid claim. You won and the game is finished. `lines` lists your complete lines. |
| `NO_BINGO` | Your card has no complete line yet. That is a strike; see below. |
| `DISQUALIFIED` | You were disqualified earlier and cannot claim. |
| `GAME_NOT_IN_PROGRESS` | The game has not started, or it has ended. |

The server checks the claim against your card and the numbers it has
called. It does not use anything the client has marked.

**Strikes.** Each `NO_BINGO` is a strike, and every player is told (a
`ClaimRejected` event). The response says how many you have:

``` json
{"result": "NO_BINGO", "lines": [], "strikes": 2, "strikesLeft": 1}
```

When `strikesLeft` reaches 0 you are disqualified
(`bingo.max-strikes`, 3 by default). You stay in the game and can
watch, but you cannot claim, and you cannot be awarded the win when the
numbers run out. If every player is disqualified, the game ends with no
winner. Claims before the game starts or after it ends are not strikes.
`strikes` and `strikesLeft` are `null` for the other results.

Line names: `ROW_1`-`ROW_5` (top to bottom), `COLUMN_B`, `COLUMN_I`,
`COLUMN_N`, `COLUMN_G`, `COLUMN_O`, `DIAGONAL_DOWN` (top left to bottom
right), and `DIAGONAL_UP` (bottom left to top right).

## Response types

### Game

``` json
{
  "id": "51e4cb87-a77a-4e86-9b57-52002ac308aa",
  "status": "IN_PROGRESS",
  "players": ["Lance", "Bot"],
  "calledNumbers": [70, 72, 30],
  "disqualified": [],
  "winner": null,
  "winClaimed": null,
  "lastChanceUntil": null,
  "sequence": 7
}
```

-   `status`: `WAITING_FOR_PLAYERS`, then `IN_PROGRESS`, then `FINISHED`.
-   `calledNumbers`: in the order they were called. The last one is the
    most recent.
-   `disqualified`: names of players disqualified for too many wrong
    claims. They are still listed in `players`.
-   `winner`: the winner's name, or `null`. A `FINISHED` game has no
    winner if every player was disqualified.
-   `winClaimed`: `true` if the winner claimed Bingo, `false` if no one
    claimed and the server awarded the win (see
    [When the numbers run out](#when-the-numbers-run-out)), `null` while
    there is no winner.
-   `lastChanceUntil`: once all 75 numbers have been called, when the
    last chance to claim ends (ISO-8601, UTC); otherwise `null`.
-   `sequence`: the number of the last game event this state includes.
    Live events carry the same number; see [EVENTS.md](EVENTS.md).

### Player

``` json
{
  "playerId": "d971fc99-2258-4381-9308-78af20419ab4",
  "name": "Lance",
  "card": [
    [12, 18, 41, 60, 75],
    [15, 27, 35, 55, 64],
    [ 2, 26,  0, 58, 65],
    [ 8, 25, 40, 52, 70],
    [ 5, 23, 38, 57, 66]
  ],
  "strikes": 0,
  "disqualified": false
}
```

`card` is five rows, top to bottom. Each row is B, I, N, G, O from left
to right. `0` is the free center square.

`strikes` counts your wrong claims; `disqualified` is `true` once they
reach the limit. See [Claim Bingo](#claim-bingo).

## Errors

Errors use the standard problem format (RFC 9457), with content type
`application/problem+json`:

``` json
{
  "status": 409,
  "title": "Not allowed in the game's current state",
  "detail": "Cannot join: game 51e4cb87-... is IN_PROGRESS, not WAITING_FOR_PLAYERS",
  "instance": "/api/games/51e4cb87-.../players"
}
```

| Status | When |
|---|---|
| `400 Bad Request` | Malformed ID or body, missing or blank name, duplicate name |
| `404 Not Found` | No such game, or no such player in the game |
| `409 Conflict` | The game's status does not allow it: joining after the start, starting twice, starting with no players |
