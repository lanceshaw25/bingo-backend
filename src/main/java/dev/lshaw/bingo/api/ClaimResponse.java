package dev.lshaw.bingo.api;

import dev.lshaw.bingo.game.ClaimResult;
import dev.lshaw.bingo.game.WinningLine;

import java.util.List;

/**
 * The outcome of a Bingo claim.
 *
 * @param lines the winning lines when the result is {@code WON}; otherwise empty
 * @param strikes for {@code NO_BINGO}, the player's wrong claims including this one; otherwise
 *     {@code null}
 * @param strikesLeft for {@code NO_BINGO}, how many more wrong claims disqualify the player
 *     ({@code 0}: this one did); otherwise {@code null}
 */
public record ClaimResponse(Result result, List<WinningLine> lines, Integer strikes, Integer strikesLeft) {

	public enum Result {
		/** The claim was valid and the player won. */
		WON,
		/** The card has no complete line. That is a strike; the game continues. */
		NO_BINGO,
		/** The player was disqualified earlier for too many wrong claims. */
		DISQUALIFIED,
		/** The game had not started, or someone else had already won. */
		GAME_NOT_IN_PROGRESS
	}

	static ClaimResponse from(ClaimResult result) {
		// ClaimResult is sealed, so the compiler checks that every outcome is handled here.
		return switch (result) {
			case ClaimResult.Won won -> new ClaimResponse(Result.WON, won.lines(), null, null);
			case ClaimResult.NoBingo noBingo ->
					new ClaimResponse(Result.NO_BINGO, List.of(), noBingo.strikes(), noBingo.strikesLeft());
			case ClaimResult.Disqualified _ -> new ClaimResponse(Result.DISQUALIFIED, List.of(), null, null);
			case ClaimResult.GameNotInProgress _ -> new ClaimResponse(Result.GAME_NOT_IN_PROGRESS, List.of(), null, null);
		};
	}
}
