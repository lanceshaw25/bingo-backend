package dev.lshaw.bingo.api;

import dev.lshaw.bingo.game.GameSnapshot;
import dev.lshaw.bingo.game.GameStatus;
import dev.lshaw.bingo.service.GameService.ListedGame;

import java.time.Instant;
import java.util.UUID;

/** A game in the list of games: enough to choose one to join. */
public record GameSummary(UUID id, GameStatus status, int playerCount, int calledCount, Instant createdAt) {

	static GameSummary from(ListedGame listed) {
		GameSnapshot snapshot = listed.game();
		return new GameSummary(
				snapshot.id().value(),
				snapshot.status(),
				snapshot.players().size(),
				snapshot.calledNumbers().size(),
				listed.createdAt());
	}
}
