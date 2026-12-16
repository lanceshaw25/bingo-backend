# Real-Time Bingo: Development Notes

Design, plans, and project history. For running the backend, see
[README.md](README.md). This document covers the whole project,
including the frontend and lanceBot, and lives in `bingo-backend` for
now.

## Overview

A small multiplayer Bingo application built as a practical event-driven
systems project. Bingo is the example domain; the main goal is to
explore Java, Spring Boot, Kafka, React, real-time messaging, and
independently developed clients.

The project should start small and grow in deliberate steps. The game
server owns the rules and authoritative game state. Human players and
automated players use the same public client interface.

## Project goals

-   Build a working multiplayer game that people can join and play
    remotely.
-   Use Java and Spring Boot for the backend.
-   Use Apache Kafka to publish and consume game events.
-   Use React for the browser-based player experience.
-   Eventually build **lanceBot**, an automated player that uses the
    same API and real-time event interface as the React client.
-   Optionally give lanceBot a JavaFX desktop interface later, without
    putting game-playing logic in the UI.
-   Keep the project understandable and demonstrable as a software
    portfolio project.

Bingo is intentionally a simple domain for experimenting with
publish/subscribe messaging. The project does not depend on being a
sophisticated or feature-rich Bingo product.

## High-level architecture

``` text
                         +----------------------+
                         |   Spring Boot server |
                         |                      |
                         | Game API and rules   |
                         | Game state           |
                         | WebSocket endpoint   |
                         +----------+-----------+
                                    |
                         Kafka events / consumers
                                    |
                         +----------v-----------+
                         |        Kafka         |
                         |                      |
                         | Game events          |
                         +----------------------+

              Shared client API and live-event interface
                    /              |              \
                   /               |               \
          +-------v------+  +------v------+  +------v------+
          | React client |  |  lanceBot   |  | JavaFX UI   |
          |              |  | Java core   |  | (optional)  |
          +--------------+  +-------------+  +-------------+
```

The diagram is conceptual. The initial backend can be a **modular
monolith**: one Spring Boot application with clear internal boundaries.
Kafka provides the event pipeline; it does not need to imply multiple
backend services from day one.

### Responsibilities

**Backend (Java / Spring Boot)**

-   Own game creation, joining, lifecycle, and authoritative state.
-   Generate valid Bingo cards and call numbers without repeats.
-   Publish meaningful domain events to Kafka.
-   Consume events where needed and broadcast relevant updates to
    connected clients.
-   Validate player actions and Bingo claims on the server.
-   Provide a way for clients to retrieve the current game state,
    including after reconnecting.

**Kafka**

-   Carry backend game events such as `GameStarted`, `NumberCalled`,
    `PlayerJoined`, `BingoClaimed`, and `GameWon`.
-   Provide a concrete setting for learning producers, consumers,
    topics, keys, consumer groups, delivery behavior, and event payload
    design.
-   Keep event publication behind the backend rather than requiring
    browser clients to connect directly to Kafka.

**React client**

-   Let a person find or join a game.
-   Display the player's card, called numbers, and game status.
-   Receive live updates from the backend.
-   Submit player actions, including a Bingo claim, through the same
    public interface available to other clients.

**lanceBot (future Java application)**

-   Be a separate client application, not code embedded in the game
    server.
-   Join a game through the same API used by React.
-   Receive the same live game events through the client-facing
    real-time interface.
-   Maintain its own local view of its card and called numbers.
-   Detect winning patterns and submit claims through the normal player
    API.
-   Recover after disconnecting by fetching the current game state
    rather than assuming it received every event.

**JavaFX interface (optional future addition)**

-   Present lanceBot's card, called numbers, connection status, and
    decisions.
-   Provide controls to connect, join, start, or stop the bot.
-   Keep the bot's game logic independent of JavaFX so it can also run
    headlessly.

## Client communication

The intended client contract is:

-   **HTTP/REST** for commands and request/response operations, such as
    listing games, joining a game, retrieving state, and submitting a
    claim.
-   **WebSockets** for live server-to-client game updates. This is a
    natural fit for a multiplayer game and leaves room for client
    messages if needed.
-   **Kafka** for backend event distribution.

Server-sent events (SSE) could also support one-way live updates, but
WebSockets are the current preferred direction.

The React client and lanceBot should use the same client-facing API and
event format. They should not need to know how Kafka is implemented
internally.

## Important design principles

1.  **The server is authoritative.** Clients may track state locally for
    responsiveness, but the backend decides which numbers have been
    called and whether a claim is valid.
2.  **One event, many interested clients.** Every player in a game needs
    to see each number called for that game. Kafka consumer-group
    behavior must be designed accordingly; separate player clients
    should not accidentally compete for a single copy of each event.
3.  **Scope events to a game.** Every game event should identify its
    game, and events for one game must not leak into another. A game ID
    is a natural Kafka message key and routing identifier.
4.  **Support reconnects.** A client should be able to retrieve a
    current snapshot of the game and continue after losing its
    connection.
5.  **Keep clients independent.** React, lanceBot, and a possible JavaFX
    UI should all use the same public client contract.
6.  **Keep the first version small.** Avoid premature microservices,
    elaborate event sourcing, Kubernetes, and unnecessary
    infrastructure. Add complexity when it creates a useful learning
    opportunity.
7.  **Use clear event contracts.** Define event names, payloads, IDs,
    timestamps, and versioning deliberately. Avoid making clients depend
    on internal Java classes.

## Repository layout

Each application is an independent Git repository. Locally, all three
are kept side by side in one working directory:

``` text
bingo/
├── bingo-backend/            # Java / Spring Boot / Kafka application; holds this document
├── bingo-frontend/           # React browser application (created with Vite)
└── bingo-lancebot/           # Future Java bot client; JavaFX may be added here
```

Each application should have its own README with its setup and run
instructions.

## Suggested development milestones

### 1. Define the game and build a local UI

-   Use standard US 75-ball Bingo rules.
-   Generate a 5 × 5 card with B, I, N, G, O column ranges and a free
    center square.
-   Support marking a square and detecting a local winning pattern.
-   Use temporary/sample called numbers; no backend is required yet.

### 2. Build the backend game API

-   Create and manage games.
-   Allow players to join.
-   Generate and assign cards.
-   Implement a number caller that never calls the same number twice in
    one game.
-   Expose a current-state endpoint.
-   Test game rules independently of the UI.

### 3. Add Kafka

-   Publish domain events, beginning with `GameStarted` and
    `NumberCalled`.
-   Consume those events in the backend.
-   Use a backend WebSocket handler to broadcast relevant updates to
    players.
-   Ensure events are associated with the correct game.
-   Experiment with consumer groups and delivery/recovery behavior.

### 4. Connect the React client

-   Join a game through the API.
-   Fetch the initial game snapshot.
-   Listen for live updates.
-   Display and mark the player's card.
-   Submit Bingo claims to the server.

### 5. Build lanceBot as a separate client

-   Reuse the same API and WebSocket contract as React.
-   Implement the bot's card tracking and winning-pattern detection.
-   Submit claims just as a human player would.
-   Test with multiple bot instances and human clients.
-   Add reconnect and state-recovery behavior.

### 6. Add optional JavaFX presentation

-   Build a desktop view around the existing bot core.
-   Show the card, called numbers, and bot status.
-   Keep the core usable without a graphical interface.

### 7. Polish and deploy

-   Add persistence if needed for games and player state.
-   Add automated tests, useful logs, and health checks.
-   Containerize the applications and local infrastructure.
-   Deploy a demo that lets multiple people join a game.

## Initial scope and non-goals

For the first playable version:

-   One game mode: standard 75-ball Bingo.
-   Multiple players in a game.
-   One authoritative number caller per game.
-   One card per player.
-   Basic winning patterns and server-side claim validation.
-   Live number updates to all players.

Defer user accounts, chat, payments, tournaments, elaborate statistics,
mobile apps, production-scale clustering, and sophisticated bot
strategies until the core game works.

## Early technical notes

-   A 75-ball card has five columns: B = 1--15, I = 16--30, N = 31--45,
    G = 46--60, and O = 61--75. The center square is free.
-   A number must not be called more than once in a game.
-   A player's local card state is not proof of a win. The server should
    validate a claim against the assigned card and authoritative
    called-number history.
-   A late-joining or reconnecting client needs a state snapshot before
    it can reliably process new live events.
-   If Kafka is partitioned by game ID, events for a given game can be
    kept ordered within a partition. The design should still account for
    consumer behavior and duplicate delivery.
-   Do not expose Kafka credentials or direct Kafka access to browser
    clients.

## Design decisions

-   **Reconnects and missed events.** Every event carries a per-game
    `sequence` (1, 2, 3, ... with no gaps), and so do the snapshot and
    the REST game view. A client subscribes first, fetches the snapshot,
    and drops any event at or below the snapshot's sequence. A gap in
    the sequence means an event was missed; the client fetches the
    snapshot again. See [EVENTS.md](EVENTS.md).
-   **Event order.** `Game` creates each event and hands it to its
    listener while holding its lock, right after the state change, so
    events come out in the order things happened. Events are keyed by
    game ID, so Kafka keeps one game's events in one partition, in
    order.
-   **State and events disagreeing.** The in-memory game is the source
    of truth. The Kafka producer retries a failed send for up to
    `delivery.timeout.ms` (two minutes by default); after that, the
    event is logged and lost, and the game carries on. Clients recover
    through the sequence gap and a fresh snapshot. Guaranteeing
    delivery would take a transactional outbox (events saved in a
    database with the state change, then published by a relay), which
    only makes sense once games are stored in a database.
-   **Live updates to clients.** Clients subscribe over WebSocket using
    STOMP, to `/topic/games/{gameId}`. Each backend instance reads the
    Kafka topic and relays every event to its own in-memory STOMP
    broker. Going through Kafka rather than straight from the game means
    a client connected to one instance gets events for a game running on
    another. Clients cannot publish to `/topic/...`, so they cannot fake
    events.
-   **More than one backend instance.** Kafka shares a group's
    partitions among its members, so instances in one group would each
    see only some games' events. Each instance uses its own consumer
    group (`bingo-backend-<random UUID>`) and starts at the newest event,
    since a new instance has no clients waiting for old ones. A
    restarted instance gets a new group; Kafka cleans up abandoned
    groups after a week. The in-memory broker only knows its own
    instance's clients, which is fine because every instance relays
    every event.
-   **When the numbers run out.** After the 75th number, a
    `LastChance` event opens a final window to claim
    (`bingo.last-chance`). Every card is fully marked by then, so
    everyone has Bingo. If no one claims, the server gives the win to
    whoever's card completed a line first, a fair reward for the player
    who missed their Bingo. Ties are broken at random. `GameWon` says
    whether the win was claimed. `Game` stays free of clocks: the
    service schedules when the last chance ends.
-   **Wrong claims are public, and three strikes and you're out.** A
    claim without Bingo is a strike, and a `ClaimRejected` event tells
    every player, so pressing Bingo just in case costs some
    embarrassment. At `bingo.max-strikes` (3) the player is
    disqualified, not removed: they keep their name and can watch, but
    cannot claim or be awarded the win. Keeping them in the game means
    names stay unique and the history stays readable. If every player
    is disqualified, the game ends with no winner (`GameEnded`) rather
    than calling numbers for nobody. Player IDs are secret, so only a
    player can strike themselves out.
-   **Browser origins.** The React app is served from a different
    origin than the backend (another port in development), so the REST
    API needs CORS and the WebSocket endpoint needs an origin check. One
    setting, `bingo.web.allowed-origins`, drives both, so the two cannot
    drift apart. No cookies are used, so CORS does not allow credentials.
-   **The React client follows a game with a reducer.** The rules in
    [EVENTS.md](EVENTS.md) (hold events until the game view arrives,
    drop those it includes, apply the rest in order, fetch a fresh view
    on a gap or reconnect) live in one pure function of state and
    action, which is unit-tested without a browser or server. The
    STOMP connection and fetches only carry out what it asks for: on a
    gap, the reducer records that it needs a fresh view, and an effect
    fetches one. The browser has no Kafka access and no knowledge of it.
-   **Marks belong to the player.** Marking squares helps the player
    keep track; it is saved in the browser and never sent. The server
    judges a claim only against the numbers it has called. As on a
    paper card, any number can be marked, called or not. A first
    version allowed only called numbers, but then tapping every square
    marked exactly the called ones, which made the card do the
    player's job. The Bingo button is always enabled. Noticing your
    Bingo, and not claiming on a mismarked card, is the game; strikes
    are the cost of guessing. lanceBot will play by the same rules, so
    a bot's edge is speed, which may call for a handicap.
-   **One player per browser.** The client keeps each game's player ID
    in `localStorage`, so a reload offers Rejoin. Every tab in a browser
    shares it, so a second player on the same computer needs a private
    window or another browser. This stands in for user accounts until
    there are some.

## Open design questions

-   **Games live in one instance's memory.** Events reach every
    instance, but REST calls for a game only work on the instance that
    holds it. Running more than one instance for real needs shared game
    state or routing requests by game.

## Known issues

Found while building the React client (milestone 4). Neither blocks
local development; both should be fixed before a public deployment.

-   **SUBSCRIBE gets no receipt.** A STOMP client can add a `receipt`
    header to `SUBSCRIBE` to learn when the subscription is in place,
    but Spring's simple broker does not answer it. Clients therefore
    wait a moment (300 ms) before fetching the game view, as
    `scripts/watch-game.mjs` and the React client do. An event missed in
    that window is caught by the next event's sequence gap, unless no
    next event comes for a while (such as a join before the game
    starts). Fix: send a `RECEIPT` once a subscription is registered,
    for example from a channel interceptor, and have clients wait for
    it.
-   **No STOMP heartbeats.** The server answers `CONNECT` with
    `heart-beat:0,0`, so neither side checks that a quiet connection
    is still alive. A connection that dies silently (a laptop sleeping,
    a phone changing networks) goes unnoticed until the operating
    system gives up on it, and the client does not reconnect until
    then. Fix: give the simple broker a task scheduler and heartbeat
    interval (`enableSimpleBroker(...).setTaskScheduler(...)
    .setHeartbeatValue(...)`); stompjs already asks for 10-second
    heartbeats.

## Working style

Build this incrementally and understand each layer before adding the
next. AI coding tools can help explain, review, and suggest code, but
the goal is to learn the architecture and be able to explain the design
decisions---not simply generate a finished application.

## Deployment

Undecided. Local development and a working multiplayer game come first;
deploying a public demo is a later milestone. The options under
consideration (Azure, OCI, and a temporary AWS deployment for hands-on
experience) are in [CLOUD_DEPLOYMENT.md](CLOUD_DEPLOYMENT.md).

Whatever the choice, the deployment should:

-   Keep costs low, using free tiers where practical and tearing down
    anything that is only there for learning.
-   Keep the frontend, backend, and bot independently deployable.
-   Use Docker so local development and cloud deployment stay
    consistent.
-   Avoid depending on any particular cloud provider, so hosting can
    change without significant application changes.
-   Host the public demo somewhere reliable, not on a home machine.
    Self-hosting (such as elane-server) is fine for development and
    experiments.
