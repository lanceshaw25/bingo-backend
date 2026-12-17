# Game events

The backend publishes every change to a game as a JSON event. Clients
(the browser and lanceBot) receive events over a WebSocket using STOMP.
Internally, events travel through Kafka first. The JSON is the same in
both places.

```
Game ─▶ Kafka topic ─▶ relay ─▶ STOMP broker ─▶ /topic/games/{gameId} ─▶ clients
```

## Receiving events (clients)

1.  Open a WebSocket to `ws://<host>:8080/ws`.
2.  Send a STOMP `CONNECT` frame; the server answers `CONNECTED`.
3.  `SUBSCRIBE` to `/topic/games/{gameId}`, with a `receipt` header
    (any ID, such as `receipt:sub-0`). The server answers `RECEIPT`
    with `receipt-id:sub-0` once the subscription is in place.
4.  Each event arrives as a `MESSAGE` frame with
    `content-type:application/json` and the event as its body.

Only events published after the subscription is in place are
delivered. Follow the steps in
[Using `sequence` to stay in sync](#using-sequence-to-stay-in-sync) to
fill in what came before.

The server sends heartbeats if the client asks for them in `CONNECT`
(`heart-beat:<send>,<receive>`, in milliseconds). It sends one every 10
seconds on an otherwise quiet connection, and expects the same from
the client: a client that asks for heartbeats and then sends nothing
for 30 seconds is disconnected. A client that notices missing
heartbeats knows the connection is dead and can reconnect.
`@stomp/stompjs` and Spring's Java client ask for 10-second heartbeats
by default.

Clients can only receive. A client that `SEND`s to `/topic/...` gets an
`ERROR` frame and is disconnected; only the server publishes game
events. Actions such as joining and claiming use the REST API.

Browsers may only connect from an allowed origin
(`bingo.web.allowed-origins`, by default `http://localhost:*`; the
same list the REST API allows, see [API.md](API.md#browsers-and-cors)).

A STOMP frame on the wire looks like this (`^@` is the NUL byte that
ends every frame):

```
MESSAGE
destination:/topic/games/8a19dd63-6e3c-4b1e-81e7-b64ff793aba4
content-type:application/json
subscription:sub-0
message-id:48e4a0ed-622a-4c6e-aeaf-013602e63826-0
content-length:220

{"type":"NumberCalled","eventId":"7562...","gameId":"8a19...","sequence":5,...}^@
```

## Kafka topic

| | |
|---|---|
| Topic | `bingo.game-events` |
| Partitions | 3 |
| Key | the game ID (string) |
| Value | JSON, described below |
| Headers | none |

Kafka sends every message with the same key to the same partition and
keeps each partition in order. Because the key is the game ID, **one
game's events are always read in the order they happened**. Different
games can be on different partitions and read in parallel.

To watch events locally, run the app and open Kafka UI at
<http://localhost:8081>.

## Common fields

``` json
{
  "type": "NumberCalled",
  "eventId": "acc83945-ef80-4dab-b179-56f2b615d9c1",
  "gameId": "630c69ea-330d-4773-b80a-8586f3584b32",
  "sequence": 4,
  "occurredAt": "2026-11-19T22:42:17.913529820Z",
  "number": 3,
  "column": "B",
  "calledCount": 1
}
```

| Field | Meaning |
|---|---|
| `type` | Which event this is. Decides the other fields. |
| `eventId` | Unique per event. A consumer that sees the same ID twice can drop the duplicate. |
| `gameId` | The game. Same as the message key. |
| `sequence` | 1 for a game's first event, then 2, 3, ... with no gaps. |
| `occurredAt` | When the server published the event (ISO-8601, UTC). |

Player IDs are secret (see [API.md](API.md)), so no event contains one.
Players are identified by name.

## Event types

| `type` | When | Extra fields |
|---|---|---|
| `GameCreated` | A game is created | none |
| `PlayerJoined` | A player joins | `name` |
| `GameStarted` | The game starts | `players`: names, in join order |
| `NumberCalled` | A number is called | `number`, `column` (`B`-`O`), `calledCount` (including this one) |
| `ClaimRejected` | A player claims Bingo without a complete line: a strike | `name`, `strikes` (including this one), `strikesLeft` |
| `PlayerDisqualified` | A player used up their strikes | `name` |
| `LastChance` | All 75 numbers are called and no one has won | `until`: when claims close (ISO-8601, UTC) |
| `GameWon` | Someone wins; the game is finished | `winner` (name), `lines`, `claimed` |
| `GameEnded` | Every player was disqualified; the game is finished with no winner | none |

`ClaimRejected` lets every player see a wrong claim, to discourage
pressing the button just in case. When `strikesLeft` is 0,
`PlayerDisqualified` follows, and if that was the last player still in,
`GameEnded` follows that. Claims before the game starts, after it ends,
or by a disqualified player are not announced. See
[API.md](API.md#claim-bingo).

A game is over after either `GameWon` or `GameEnded`.

`LastChance` comes right after the 75th `NumberCalled`. If no one claims
by `until`, the server ends the game with a `GameWon` that has
`claimed: false`: the win goes to the player whose card completed a line
first among players who are not disqualified, and `lines` are the lines
that completed then. A `GameWon` from a
claim has `claimed: true`, and `lines` are every complete line on the
winner's card, as in the claim response. See
[API.md](API.md#when-the-numbers-run-out).

`GameCreated` is on the Kafka topic, but a WebSocket client will not
normally see it: it can only subscribe once it knows the game's ID, by
which time the game exists.

## Using `sequence` to stay in sync

The REST game view (`GET /api/games/{gameId}`) has the same `sequence`:
the last event its state includes. To start following a game, or to
recover after disconnecting:

1.  Start receiving events, and hold on to them. Wait for the
    `SUBSCRIBE` receipt.
2.  Fetch the game view. Say its `sequence` is 12.
3.  Drop held and new events with `sequence` 12 or lower; they are
    already in the view. Apply 13 and up, in order.

Receiving first means nothing can be missed between the two steps. If a
`sequence` is ever skipped (13 then 15), an event was lost; fetch the
game view again and continue from its `sequence`.

## Delivery

Events are sent asynchronously after the game's state changes. The
Kafka producer retries failed sends for up to two minutes. If Kafka is
unavailable longer than that, the event is logged and lost, and the game
carries on; clients recover with the steps above. The game's state on
the server is always the source of truth.

Each backend instance reads the topic with its own consumer group,
starting from the newest event. For a second or two after an instance
starts, while its consumer connects to Kafka, events are not relayed to
its WebSocket clients. The steps above cover that too.
