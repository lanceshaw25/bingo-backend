package dev.lshaw.bingo.game;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A consistent, immutable copy of a game's state at one moment.
 *
 * <p>This is the server's full view, including every player's card. The API layer decides what
 * each client is allowed to see.
 *
 * @param winClaimed whether the winner claimed Bingo, rather than being awarded the win when
 *     the last chance ran out; false while there is no winner
 * @param lastChanceUntil when the last chance to claim ends, once all numbers have been called
 * @param sequence the sequence number of the last {@link GameEvent} included in this snapshot.
 *     A client that also receives events can ignore any event at or below it.
 */
public record GameSnapshot(
		GameId id,
		GameStatus status,
		List<Player> players,
		List<Integer> calledNumbers,
		Optional<PlayerId> winner,
		boolean winClaimed,
		Optional<Instant> lastChanceUntil,
		long sequence) {

	public GameSnapshot {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(winner, "winner");
		Objects.requireNonNull(lastChanceUntil, "lastChanceUntil");
		players = List.copyOf(players);
		calledNumbers = List.copyOf(calledNumbers);
	}
}
