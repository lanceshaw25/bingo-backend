package dev.lshaw.bingo.game;

import java.util.List;
import java.util.Objects;

/**
 * The outcome of a player claiming Bingo. Sealed, so a {@code switch} over a result must handle
 * every outcome.
 */
public sealed interface ClaimResult {

	/** The claim was valid and the player won the game. */
	record Won(PlayerId winner, List<WinningLine> lines) implements ClaimResult {
		public Won {
			Objects.requireNonNull(winner, "winner");
			lines = List.copyOf(lines);
		}
	}

	/**
	 * The player's card does not have a complete line, and the player gets a strike. The game
	 * continues; with no strikes left the player is disqualified.
	 *
	 * @param strikes the player's strikes, including this one
	 * @param strikesLeft how many more wrong claims disqualify the player; 0 means this one did
	 */
	record NoBingo(int strikes, int strikesLeft) implements ClaimResult {
	}

	/** The player was disqualified earlier for too many wrong claims and cannot claim. */
	record Disqualified() implements ClaimResult {
	}

	/**
	 * The game was not accepting claims: it had not started, or someone had already won. A player
	 * who claims just after another player wins gets this result.
	 */
	record GameNotInProgress(GameStatus status) implements ClaimResult {
		public GameNotInProgress {
			Objects.requireNonNull(status, "status");
		}
	}
}
