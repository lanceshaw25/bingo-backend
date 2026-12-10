package dev.lshaw.bingo.game;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Something that happened in a game. A {@link Game} creates these as its state changes and hands
 * them to its {@link GameEventListener}.
 *
 * <p>Every event has a {@link #sequence()}: 1 for the first event in a game, then 2, 3, and so on,
 * with no gaps. A {@link GameSnapshot} carries the sequence of the last event it includes, so a
 * client that gets a snapshot can tell which events it already has.
 *
 * <p>These are internal: they may carry player IDs, which must never reach other clients. Code
 * that publishes events decides what goes out.
 */
public sealed interface GameEvent {

	GameId gameId();

	long sequence();

	record GameCreated(GameId gameId, long sequence) implements GameEvent {
		public GameCreated {
			Objects.requireNonNull(gameId, "gameId");
		}
	}

	record PlayerJoined(GameId gameId, long sequence, PlayerId playerId, String name) implements GameEvent {
		public PlayerJoined {
			Objects.requireNonNull(gameId, "gameId");
			Objects.requireNonNull(playerId, "playerId");
			Objects.requireNonNull(name, "name");
		}
	}

	/** @param players the players' names, in the order they joined */
	record GameStarted(GameId gameId, long sequence, List<String> players) implements GameEvent {
		public GameStarted {
			Objects.requireNonNull(gameId, "gameId");
			players = List.copyOf(players);
		}
	}

	/** @param calledCount how many numbers have been called, including this one */
	record NumberCalled(GameId gameId, long sequence, int number, int calledCount) implements GameEvent {
		public NumberCalled {
			Objects.requireNonNull(gameId, "gameId");
		}
	}

	/**
	 * All 75 numbers have been called and no one has won. Players can still claim until
	 * {@code until}; then the win goes to whoever had Bingo first.
	 */
	record LastChance(GameId gameId, long sequence, Instant until) implements GameEvent {
		public LastChance {
			Objects.requireNonNull(gameId, "gameId");
			Objects.requireNonNull(until, "until");
		}
	}

	/**
	 * A player claimed Bingo without a complete line and got a strike. Announced to discourage
	 * guessing.
	 *
	 * @param strikes the player's strikes, including this one
	 * @param strikesLeft how many more wrong claims disqualify the player; 0 means this one did,
	 *     and {@link PlayerDisqualified} follows
	 */
	record ClaimRejected(GameId gameId, long sequence, PlayerId playerId, String name, int strikes, int strikesLeft)
			implements GameEvent {
		public ClaimRejected {
			Objects.requireNonNull(gameId, "gameId");
			Objects.requireNonNull(playerId, "playerId");
			Objects.requireNonNull(name, "name");
		}
	}

	/** A player used up their strikes. They stay in the game but cannot claim or win. */
	record PlayerDisqualified(GameId gameId, long sequence, PlayerId playerId, String name) implements GameEvent {
		public PlayerDisqualified {
			Objects.requireNonNull(gameId, "gameId");
			Objects.requireNonNull(playerId, "playerId");
			Objects.requireNonNull(name, "name");
		}
	}

	/** The game finished with no winner, because every player was disqualified. */
	record GameEnded(GameId gameId, long sequence) implements GameEvent {
		public GameEnded {
			Objects.requireNonNull(gameId, "gameId");
		}
	}

	/**
	 * @param lines the winning lines: those complete when the winner claimed, or, for a win
	 *     awarded at the end of the last chance, those that completed first
	 * @param claimed true if the winner claimed Bingo; false if no one claimed in time and the
	 *     win was awarded to the player who had Bingo first
	 */
	record GameWon(GameId gameId, long sequence, PlayerId winnerId, String winnerName, List<WinningLine> lines,
			boolean claimed) implements GameEvent {
		public GameWon {
			Objects.requireNonNull(gameId, "gameId");
			Objects.requireNonNull(winnerId, "winnerId");
			Objects.requireNonNull(winnerName, "winnerName");
			lines = List.copyOf(lines);
		}
	}
}
