package dev.lshaw.bingo.game;

import java.util.Objects;

/**
 * A player in a game, the card they were dealt, and their wrong claims.
 *
 * <p>Immutable: when a player gets a strike, the game replaces them with an updated copy. A
 * {@code Player} you hold shows the player as they were when you got it.
 *
 * @param strikes how many times the player claimed Bingo without a complete line
 * @param disqualified whether the player has used up their strikes. A disqualified player stays
 *     in the game and can watch, but cannot claim or win.
 */
public record Player(PlayerId id, String name, BingoCard card, int strikes, boolean disqualified) {

	public Player {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(card, "card");
		if (name.isBlank()) {
			throw new IllegalArgumentException("Player name must not be blank");
		}
		if (strikes < 0) {
			throw new IllegalArgumentException("Strikes must not be negative, but was " + strikes);
		}
	}

	/** A new player with no strikes. */
	public Player(PlayerId id, String name, BingoCard card) {
		this(id, name, card, 0, false);
	}

	/** This player with one more strike, disqualified if that reaches {@code maxStrikes}. */
	Player withStrike(int maxStrikes) {
		int total = strikes + 1;
		return new Player(id, name, card, total, total >= maxStrikes);
	}
}
