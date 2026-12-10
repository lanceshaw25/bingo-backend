package dev.lshaw.bingo.game;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/** The events a {@link Game} reports to its listener, and their sequence numbers. */
class GameEventsTest {

	private final List<GameEvent> events = new ArrayList<>();
	private Game game;

	@BeforeEach
	void setUp() {
		game = new Game(GameId.random(), new Random(1), events::add);
	}

	private void callUntilBingo(Player player) {
		while (!WinChecker.hasBingo(player.card(), game.snapshot().calledNumbers()::contains)) {
			game.callNextNumber();
		}
	}

	private GameEvent lastEvent() {
		return events.getLast();
	}

	@Test
	void creatingAGameIsEventOne() {
		assertThat(events).containsExactly(new GameEvent.GameCreated(game.id(), 1));
		assertThat(game.snapshot().sequence()).isEqualTo(1);
	}

	@Test
	void aWholeGameEmitsEventsInOrderWithConsecutiveSequences() {
		Player lance = game.join("Lance");
		game.join("Bot");
		game.start();
		callUntilBingo(lance);
		ClaimResult.Won won = (ClaimResult.Won) game.claimBingo(lance.id());

		int numbersCalled = game.snapshot().calledNumbers().size();
		assertThat(events).hasSize(4 + numbersCalled + 1);
		assertThat(events).extracting(GameEvent::sequence)
				.containsExactlyElementsOf(LongStream.rangeClosed(1, events.size()).boxed().toList());
		assertThat(events.subList(0, 4)).extracting(e -> e.getClass().getSimpleName())
				.containsExactly("GameCreated", "PlayerJoined", "PlayerJoined", "GameStarted");
		assertThat(events.subList(4, 4 + numbersCalled)).allMatch(e -> e instanceof GameEvent.NumberCalled);
		assertThat(lastEvent()).isEqualTo(new GameEvent.GameWon(game.id(), events.size(), lance.id(), "Lance", won.lines(), true));
		assertThat(game.snapshot().sequence()).isEqualTo(events.size());
	}

	@Test
	void playerJoinedCarriesTheTrimmedName() {
		Player player = game.join("  Lance ");
		assertThat(lastEvent()).isEqualTo(new GameEvent.PlayerJoined(game.id(), 2, player.id(), "Lance"));
	}

	@Test
	void gameStartedListsPlayersInJoinOrder() {
		game.join("Lance");
		game.join("Bot");
		game.start();
		assertThat(lastEvent()).isEqualTo(new GameEvent.GameStarted(game.id(), 4, List.of("Lance", "Bot")));
	}

	@Test
	void numberCalledCarriesTheNumberAndCount() {
		game.join("Lance");
		game.start();
		int first = game.callNextNumber();
		int second = game.tryCallNextNumber().orElseThrow();

		assertThat(events.subList(3, 5)).containsExactly(
				new GameEvent.NumberCalled(game.id(), 4, first, 1),
				new GameEvent.NumberCalled(game.id(), 5, second, 2));
	}

	@Test
	void snapshotSequenceMatchesTheLastEvent() {
		game.join("Lance");
		game.start();
		game.callNextNumber();
		assertThat(game.snapshot().sequence()).isEqualTo(lastEvent().sequence()).isEqualTo(4);
	}

	@Test
	void rejectedActionsEmitNothing() {
		assertThatIllegalStateException().isThrownBy(game::start);
		assertThatIllegalStateException().isThrownBy(game::callNextNumber);
		assertThat(game.tryCallNextNumber()).isEmpty();
		Player lance = game.join("Lance");
		assertThatIllegalArgumentException().isThrownBy(() -> game.join("LANCE"));
		assertThatIllegalArgumentException().isThrownBy(() -> game.join(" "));
		assertThat(game.claimBingo(lance.id())).isInstanceOf(ClaimResult.GameNotInProgress.class);
		assertThat(game.startLastChance(Instant.EPOCH)).isFalse();
		assertThat(game.endLastChance()).isEmpty();

		assertThat(events).extracting(e -> e.getClass().getSimpleName())
				.containsExactly("GameCreated", "PlayerJoined");
	}

	@Test
	void claimWithoutBingoIsAnnounced() {
		Player lance = game.join("Lance");
		game.start();
		game.callNextNumber();

		assertThat(game.claimBingo(lance.id())).isInstanceOf(ClaimResult.NoBingo.class);
		assertThat(lastEvent()).isEqualTo(new GameEvent.ClaimRejected(game.id(), 5, lance.id(), "Lance", 1, 2));
		assertThat(game.snapshot().sequence()).isEqualTo(5);
	}

	@Test
	void lastChanceThenAnAwardedWin() {
		Player lance = game.join("Lance");
		game.start();
		while (game.hasNumbersLeft()) {
			game.callNextNumber();
		}
		Instant until = Instant.parse("2026-01-01T00:00:30Z");
		game.startLastChance(until);
		long lastChanceSequence = lastEvent().sequence();
		game.endLastChance();

		var first = WinChecker.firstBingo(lance.card(), game.snapshot().calledNumbers()).orElseThrow();
		assertThat(events.subList(events.size() - 2, events.size())).containsExactly(
				new GameEvent.LastChance(game.id(), lastChanceSequence, until),
				new GameEvent.GameWon(game.id(), lastChanceSequence + 1, lance.id(), "Lance", first.lines(), false));
		assertThat(events).extracting(GameEvent::sequence)
				.containsExactlyElementsOf(LongStream.rangeClosed(1, events.size()).boxed().toList());
	}

	@Test
	void nothingAfterTheGameIsWon() {
		Player lance = game.join("Lance");
		Player bot = game.join("Bot");
		game.start();
		callUntilBingo(lance);
		game.claimBingo(lance.id());
		int count = events.size();

		assertThat(game.tryCallNextNumber()).isEmpty();
		assertThat(game.claimBingo(bot.id())).isInstanceOf(ClaimResult.GameNotInProgress.class);
		assertThat(events).hasSize(count);
	}

	@Test
	void listenerIsCalledWhileHoldingTheGamesLock() {
		List<Boolean> heldLock = new ArrayList<>();
		Game[] holder = new Game[1];
		holder[0] = new Game(GameId.random(), new Random(1), event -> {
			if (holder[0] != null) {
				heldLock.add(Thread.holdsLock(holder[0]));
			}
		});
		Game locked = holder[0];
		locked.join("Lance");
		locked.start();
		locked.callNextNumber();

		assertThat(heldLock).hasSize(3).containsOnly(true);
	}

	@Test
	void strikingOutTheLastPlayerDisqualifiesThemAndEndsTheGame() {
		Player lance = game.join("Lance");
		game.start(); // events 1-3
		for (int i = 0; i < 3; i++) {
			game.claimBingo(lance.id());
		}

		assertThat(events.subList(3, events.size())).containsExactly(
				new GameEvent.ClaimRejected(game.id(), 4, lance.id(), "Lance", 1, 2),
				new GameEvent.ClaimRejected(game.id(), 5, lance.id(), "Lance", 2, 1),
				new GameEvent.ClaimRejected(game.id(), 6, lance.id(), "Lance", 3, 0),
				new GameEvent.PlayerDisqualified(game.id(), 7, lance.id(), "Lance"),
				new GameEvent.GameEnded(game.id(), 8));

		game.claimBingo(lance.id());
		assertThat(events).as("nothing after the game ends").hasSize(8);
	}

	@Test
	void claimsByADisqualifiedPlayerAreNotAnnounced() {
		Player lance = game.join("Lance");
		game.join("Bot");
		game.start();
		for (int i = 0; i < 3; i++) {
			game.claimBingo(lance.id());
		}
		int count = events.size();

		assertThat(game.claimBingo(lance.id())).isInstanceOf(ClaimResult.Disqualified.class);
		assertThat(events).hasSize(count);
		assertThat(lastEvent()).isInstanceOf(GameEvent.PlayerDisqualified.class);
	}
}
