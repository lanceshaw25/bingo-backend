package dev.lshaw.bingo.game;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.random.RandomGenerator;

import static dev.lshaw.bingo.game.GameStatus.FINISHED;
import static dev.lshaw.bingo.game.GameStatus.IN_PROGRESS;
import static dev.lshaw.bingo.game.GameStatus.WAITING_FOR_PLAYERS;

/**
 * One game of Bingo: its players, their cards, the numbers called, and who won.
 *
 * <p>Rules:
 * <ul>
 *   <li>Players join before the game starts. Names must be unique, ignoring case.
 *   <li>A game needs at least one player to start.
 *   <li>The first valid claim wins and finishes the game. Later claims get
 *       {@link ClaimResult.GameNotInProgress}.
 *   <li>An invalid claim during the game is a strike, announced to everyone
 *       ({@link GameEvent.ClaimRejected}). A player who reaches the strike limit is disqualified
 *       ({@link GameEvent.PlayerDisqualified}): they stay in the game but cannot claim or win. If
 *       every player is disqualified, the game ends with no winner ({@link GameEvent.GameEnded}).
 *       Claims before the start or after the end are not strikes.
 *   <li>After all 75 numbers are called, players get a last chance to claim
 *       ({@link #startLastChance}). If no one does, {@link #endLastChance()} gives the win to the
 *       player still in the game whose card had Bingo first, choosing at random among players
 *       who got it with the same number. (By then every card is fully marked, so everyone has Bingo.)
 * </ul>
 *
 * <p>The game has no clock. Something outside it, such as a scheduler, decides when to call
 * {@link #callNextNumber()} and when the last chance starts and ends.
 *
 * <p>Each state change creates a {@link GameEvent} and hands it to the game's
 * {@link GameEventListener} before the method returns. Events are numbered 1, 2, 3, ... per game;
 * {@link GameSnapshot#sequence()} is the number of the last one.
 *
 * <p>Thread-safe: every public method that reads or changes state holds the game's lock, so
 * requests and the number-calling scheduler can use the same game from different threads. The
 * listener is called under the same lock, so events are delivered in the order things happened.
 */
public final class Game {

	/** Wrong claims allowed before a player is disqualified, unless the game is given another limit. */
	public static final int DEFAULT_MAX_STRIKES = 3;

	private final GameId id;
	private final RandomGenerator rng;
	private final NumberCaller caller;
	private final Map<PlayerId, Player> players = new LinkedHashMap<>();
	private final GameEventListener listener;
	private final int maxStrikes;

	private GameStatus status = WAITING_FOR_PLAYERS;
	private PlayerId winner;
	private boolean winClaimed;
	private Instant lastChanceUntil;
	/** The sequence number of the last event, or 0 before the first. */
	private long sequence;

	/**
	 * Creates a game waiting for players. The generator deals cards and orders the calls; pass a
	 * seeded one to get the same game every time.
	 */
	public Game(GameId id, RandomGenerator rng) {
		this(id, rng, GameEventListener.NONE);
	}

	/**
	 * Creates a game waiting for players that reports its events to the listener, starting with
	 * {@link GameEvent.GameCreated} from this constructor.
	 */
	public Game(GameId id, RandomGenerator rng, GameEventListener listener) {
		this(id, rng, listener, DEFAULT_MAX_STRIKES);
	}

	/**
	 * Creates a game waiting for players that reports its events to the listener.
	 *
	 * @param maxStrikes how many wrong claims disqualify a player; at least 1
	 */
	public Game(GameId id, RandomGenerator rng, GameEventListener listener, int maxStrikes) {
		if (maxStrikes < 1) {
			throw new IllegalArgumentException("maxStrikes must be at least 1, but was " + maxStrikes);
		}
		this.id = Objects.requireNonNull(id, "id");
		this.rng = Objects.requireNonNull(rng, "rng");
		this.listener = Objects.requireNonNull(listener, "listener");
		this.maxStrikes = maxStrikes;
		this.caller = new NumberCaller(rng);
		synchronized (this) {
			emit(new GameEvent.GameCreated(id, nextSequence()));
		}
	}

	public GameId id() {
		return id;
	}

	/**
	 * Adds a player and deals them a card.
	 *
	 * @param name the player's display name; leading and trailing spaces are removed
	 * @throws IllegalStateException if the game has already started
	 * @throws IllegalArgumentException if the name is blank or another player already has it
	 */
	public synchronized Player join(String name) {
		Objects.requireNonNull(name, "name");
		requireStatus(WAITING_FOR_PLAYERS, "join");

		String trimmed = name.strip();
		if (trimmed.isEmpty()) {
			throw new IllegalArgumentException("Player name must not be blank");
		}
		for (Player existing : players.values()) {
			if (existing.name().equalsIgnoreCase(trimmed)) {
				throw new IllegalArgumentException("A player named '%s' has already joined".formatted(existing.name()));
			}
		}

		Player player = new Player(PlayerId.random(), trimmed, BingoCard.random(rng));
		players.put(player.id(), player);
		emit(new GameEvent.PlayerJoined(id, nextSequence(), player.id(), player.name()));
		return player;
	}

	/**
	 * Starts the game. No one can join after this.
	 *
	 * @throws IllegalStateException if the game has already started or has no players
	 */
	public synchronized void start() {
		requireStatus(WAITING_FOR_PLAYERS, "start");
		if (players.isEmpty()) {
			throw new IllegalStateException("Cannot start a game with no players");
		}
		status = IN_PROGRESS;
		emit(new GameEvent.GameStarted(id, nextSequence(), playerNames()));
	}

	/**
	 * Calls the next number.
	 *
	 * @throws IllegalStateException if the game is not in progress or all 75 numbers have been called
	 */
	public synchronized int callNextNumber() {
		requireStatus(IN_PROGRESS, "call a number");
		return callAndEmit();
	}

	/**
	 * Calls the next number if the game is in progress and numbers are left; otherwise returns
	 * empty. Checking and calling happen under one lock, so a scheduler cannot call a number just
	 * after a winning claim finishes the game.
	 */
	public synchronized OptionalInt tryCallNextNumber() {
		if (status != IN_PROGRESS || !caller.hasNext()) {
			return OptionalInt.empty();
		}
		return OptionalInt.of(callAndEmit());
	}

	/** Whether there are numbers left to call. */
	public synchronized boolean hasNumbersLeft() {
		return caller.hasNext();
	}

	/**
	 * Announces the last chance to claim, once all numbers have been called and no one has won.
	 * Does nothing if numbers are left, the game is not in progress, or it was already announced.
	 *
	 * @param until when the last chance ends, for clients to show; the caller is responsible for
	 *     calling {@link #endLastChance()} then
	 * @return whether the last chance started
	 */
	public synchronized boolean startLastChance(Instant until) {
		Objects.requireNonNull(until, "until");
		if (status != IN_PROGRESS || caller.hasNext() || lastChanceUntil != null) {
			return false;
		}
		lastChanceUntil = until;
		emit(new GameEvent.LastChance(id, nextSequence(), until));
		return true;
	}

	/**
	 * Ends a game no one claimed: the player still in the game whose card had Bingo first wins.
	 * Ties (players whose first line completed with the same number) are broken at random.
	 *
	 * <p>Does nothing if numbers are left or the game is not in progress, such as when a claim won
	 * during the last chance.
	 *
	 * @return the winner, if this ended the game
	 */
	public synchronized Optional<Player> endLastChance() {
		if (status != IN_PROGRESS || caller.hasNext()) {
			return Optional.empty();
		}
		List<Integer> called = caller.calledNumbers();
		record Candidate(Player player, WinChecker.FirstBingo bingo) {
		}
		List<Candidate> candidates = players.values().stream()
				.filter(p -> !p.disqualified())
				.map(p -> new Candidate(p, WinChecker.firstBingo(p.card(), called)
						// Every square has been called, so every card has Bingo.
						.orElseThrow(() -> new IllegalStateException("No Bingo on a fully called card"))))
				.toList();
		// Not empty: the game ends as soon as the last player is disqualified.
		int earliest = candidates.stream().mapToInt(c -> c.bingo().calledCount()).min().orElseThrow();
		List<Candidate> first = candidates.stream()
				.filter(c -> c.bingo().calledCount() == earliest)
				.toList();
		Candidate chosen = first.get(rng.nextInt(first.size()));

		Player player = chosen.player();
		winner = player.id();
		winClaimed = false;
		status = FINISHED;
		emit(new GameEvent.GameWon(id, nextSequence(), player.id(), player.name(), chosen.bingo().lines(), false));
		return Optional.of(player);
	}

	/**
	 * A player claims Bingo. The claim is checked against the player's card and the numbers called
	 * so far. A valid claim wins and finishes the game. A wrong one is a strike; see the class
	 * description.
	 *
	 * @throws IllegalArgumentException if the player is not in this game
	 */
	public synchronized ClaimResult claimBingo(PlayerId playerId) {
		Objects.requireNonNull(playerId, "playerId");
		Player player = players.get(playerId);
		if (player == null) {
			throw new IllegalArgumentException("Player %s is not in game %s".formatted(playerId, id));
		}
		if (status != IN_PROGRESS) {
			return new ClaimResult.GameNotInProgress(status);
		}
		if (player.disqualified()) {
			return new ClaimResult.Disqualified();
		}

		List<WinningLine> lines = WinChecker.winningLines(player.card(), caller::isCalled);
		if (lines.isEmpty()) {
			return strike(player);
		}
		winner = playerId;
		winClaimed = true;
		status = FINISHED;
		emit(new GameEvent.GameWon(id, nextSequence(), playerId, player.name(), lines, true));
		return new ClaimResult.Won(playerId, lines);
	}

	private ClaimResult.NoBingo strike(Player player) {
		Player struck = player.withStrike(maxStrikes);
		players.put(struck.id(), struck); // replaces the old copy, keeping join order
		int strikesLeft = maxStrikes - struck.strikes();
		emit(new GameEvent.ClaimRejected(id, nextSequence(), struck.id(), struck.name(), struck.strikes(), strikesLeft));
		if (struck.disqualified()) {
			emit(new GameEvent.PlayerDisqualified(id, nextSequence(), struck.id(), struck.name()));
			if (players.values().stream().allMatch(Player::disqualified)) {
				status = FINISHED;
				emit(new GameEvent.GameEnded(id, nextSequence()));
			}
		}
		return new ClaimResult.NoBingo(struck.strikes(), strikesLeft);
	}

	public synchronized GameStatus status() {
		return status;
	}

	public synchronized Optional<Player> player(PlayerId playerId) {
		return Optional.ofNullable(players.get(playerId));
	}

	public synchronized Optional<PlayerId> winner() {
		return Optional.ofNullable(winner);
	}

	/** A consistent copy of the game's state. Later changes to the game do not affect it. */
	public synchronized GameSnapshot snapshot() {
		return new GameSnapshot(id, status, List.copyOf(players.values()), caller.calledNumbers(),
				Optional.ofNullable(winner), winClaimed, Optional.ofNullable(lastChanceUntil), sequence);
	}

	private int callAndEmit() {
		int number = caller.callNext();
		emit(new GameEvent.NumberCalled(id, nextSequence(), number, caller.calledCount()));
		return number;
	}

	private List<String> playerNames() {
		return players.values().stream().map(Player::name).toList();
	}

	private long nextSequence() {
		return ++sequence;
	}

	/** Called with the lock held, after the state change it describes. */
	private void emit(GameEvent event) {
		listener.onEvent(event);
	}

	private void requireStatus(GameStatus required, String action) {
		if (status != required) {
			throw new IllegalStateException("Cannot %s: game %s is %s, not %s".formatted(action, id, status, required));
		}
	}
}
