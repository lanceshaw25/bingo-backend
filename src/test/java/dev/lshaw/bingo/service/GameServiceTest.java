package dev.lshaw.bingo.service;

import dev.lshaw.bingo.game.ClaimResult;
import dev.lshaw.bingo.game.GameEventListener;
import dev.lshaw.bingo.game.GameId;
import dev.lshaw.bingo.game.GameSnapshot;
import dev.lshaw.bingo.game.GameStatus;
import dev.lshaw.bingo.game.Player;
import dev.lshaw.bingo.game.PlayerId;
import dev.lshaw.bingo.game.WinChecker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GameServiceTest {

	private static final Duration INTERVAL = Duration.ofSeconds(3);
	private static final Duration LAST_CHANCE = Duration.ofSeconds(30);
	private static final Duration FINISHED_TTL = Duration.ofMinutes(30);
	private static final Duration UNSTARTED_TTL = Duration.ofHours(1);

	private ManualTaskScheduler scheduler;
	private GameService service;

	@BeforeEach
	void setUp() {
		scheduler = new ManualTaskScheduler();
		service = new GameService(scheduler, new Random(1), properties(INTERVAL, LAST_CHANCE, 3), GameEventListener.NONE);
	}

	private static BingoProperties properties(Duration callInterval, Duration lastChance, int maxStrikes) {
		return new BingoProperties(callInterval, lastChance, maxStrikes, FINISHED_TTL, UNSTARTED_TTL);
	}

	private GameId startedGameWith(String... names) {
		GameId id = service.createGame().id();
		for (String name : names) {
			service.join(id, name);
		}
		service.start(id);
		return id;
	}

	private int calledCount(GameId id) {
		return service.snapshot(id).calledNumbers().size();
	}

	/** Lets the scheduler call numbers until the player's card has a complete line. */
	private void tickUntilBingo(GameId id, Player player) {
		while (!WinChecker.hasBingo(player.card(), service.snapshot(id).calledNumbers()::contains)) {
			scheduler.tick();
		}
	}

	// --- Creating and finding games ---

	@Test
	void createdGameIsWaitingForPlayers() {
		GameSnapshot created = service.createGame();
		assertThat(created.status()).isEqualTo(GameStatus.WAITING_FOR_PLAYERS);
		assertThat(service.snapshot(created.id())).isEqualTo(created);
	}

	@Test
	void gamesListsEveryGameNewestFirst() {
		GameId older = service.createGame().id();
		scheduler.advance(Duration.ofSeconds(1));
		GameId newer = service.createGame().id();

		assertThat(service.games()).extracting(listed -> listed.game().id()).containsExactly(newer, older);
		assertThat(service.games()).extracting(GameService.ListedGame::createdAt)
				.containsExactly(ManualTaskScheduler.NOW.plusSeconds(1), ManualTaskScheduler.NOW);
	}

	// --- Removing games that are over ---

	/** A game that ends at once: its only player strikes out before any number is called. */
	private GameId finishedGame() {
		GameId id = startedGameWith("Lance");
		PlayerId lance = service.snapshot(id).players().getFirst().id();
		for (int i = 0; i < 3; i++) {
			service.claimBingo(id, lance);
		}
		assertThat(service.snapshot(id).status()).isEqualTo(GameStatus.FINISHED);
		return id;
	}

	@Test
	void unstartedGameIsRemovedAfterItsTimeToLive() {
		GameId id = service.createGame().id();

		scheduler.advance(UNSTARTED_TTL.minusSeconds(1));
		service.removeExpiredGames();
		assertThat(service.snapshot(id).status()).isEqualTo(GameStatus.WAITING_FOR_PLAYERS);

		scheduler.advance(Duration.ofSeconds(1));
		service.removeExpiredGames();
		assertThatThrownBy(() -> service.snapshot(id)).isInstanceOf(GameNotFoundException.class);
		assertThat(service.games()).isEmpty();
	}

	@Test
	void finishedGameIsRemovedTimeToLiveAfterItFinished() {
		scheduler.advance(Duration.ofHours(5)); // a long-running game: only the finish time counts
		GameId id = finishedGame();

		scheduler.advance(FINISHED_TTL.minusSeconds(1));
		service.removeExpiredGames();
		assertThat(service.snapshot(id).status()).isEqualTo(GameStatus.FINISHED);

		scheduler.advance(Duration.ofSeconds(1));
		service.removeExpiredGames();
		assertThatThrownBy(() -> service.snapshot(id)).isInstanceOf(GameNotFoundException.class);
	}

	@Test
	void gameFinishedByTheLastChanceIsRemovedTimeToLiveAfterward() {
		GameId id = startedGameWith("Lance");
		scheduler.tick(75); // every number, then the last chance opens
		scheduler.advance(LAST_CHANCE);
		scheduler.tick(); // the last chance ends: Lance wins unclaimed
		assertThat(service.snapshot(id).status()).isEqualTo(GameStatus.FINISHED);

		scheduler.advance(FINISHED_TTL.minusSeconds(1));
		service.removeExpiredGames();
		assertThat(service.snapshot(id).status()).isEqualTo(GameStatus.FINISHED);

		scheduler.advance(Duration.ofSeconds(1));
		service.removeExpiredGames();
		assertThatThrownBy(() -> service.snapshot(id)).isInstanceOf(GameNotFoundException.class);
	}

	@Test
	void gameInProgressIsNeverRemoved() {
		GameId id = startedGameWith("Lance");
		scheduler.advance(Duration.ofDays(1));
		service.removeExpiredGames();
		assertThat(service.snapshot(id).status()).isEqualTo(GameStatus.IN_PROGRESS);
	}

	@Test
	void unknownGameIsNotFound() {
		GameId missing = GameId.random();
		assertThatThrownBy(() -> service.snapshot(missing)).isInstanceOf(GameNotFoundException.class);
		assertThatThrownBy(() -> service.join(missing, "Lance")).isInstanceOf(GameNotFoundException.class);
		assertThatThrownBy(() -> service.start(missing)).isInstanceOf(GameNotFoundException.class);
		assertThatThrownBy(() -> service.claimBingo(missing, null)).isInstanceOf(GameNotFoundException.class);
	}

	@Test
	void gameNotFoundNamesTheGame() {
		GameId missing = GameId.random();
		assertThatThrownBy(() -> service.snapshot(missing))
				.isInstanceOfSatisfying(GameNotFoundException.class, e -> assertThat(e.gameId()).isEqualTo(missing))
				.hasMessageContaining(missing.toString());
	}

	// --- Delegating to the game ---

	@Test
	void joinAddsThePlayer() {
		GameId id = service.createGame().id();
		Player lance = service.join(id, "Lance");
		assertThat(service.snapshot(id).players()).containsExactly(lance);
	}

	@Test
	void playerFindsAPlayerInTheGame() {
		GameId id = service.createGame().id();
		Player lance = service.join(id, "Lance");
		assertThat(service.player(id, lance.id())).isEqualTo(lance);
	}

	@Test
	void unknownPlayerIsNotFound() {
		GameId id = startedGameWith("Lance");
		PlayerId stranger = PlayerId.random();
		assertThatThrownBy(() -> service.player(id, stranger)).isInstanceOf(PlayerNotFoundException.class);
		assertThatThrownBy(() -> service.claimBingo(id, stranger))
				.isInstanceOfSatisfying(PlayerNotFoundException.class, e -> {
					assertThat(e.gameId()).isEqualTo(id);
					assertThat(e.playerId()).isEqualTo(stranger);
				});
	}

	@Test
	void gameRuleErrorsPassThrough() {
		GameId id = service.createGame().id();
		assertThatIllegalArgumentException().isThrownBy(() -> service.join(id, " "));
		assertThatIllegalStateException().isThrownBy(() -> service.start(id)); // no players
	}

	// --- Calling numbers ---

	@Test
	void startSchedulesCallingOneIntervalFromNow() {
		GameId id = startedGameWith("Lance");

		assertThat(scheduler.tasks()).singleElement().satisfies(task -> {
			assertThat(task.startTime()).isEqualTo(ManualTaskScheduler.NOW.plus(INTERVAL));
			assertThat(task.delay()).isEqualTo(INTERVAL);
		});
		assertThat(calledCount(id)).as("nothing called until the first interval passes").isZero();
	}

	@Test
	void eachTickCallsOneNumber() {
		GameId id = startedGameWith("Lance");
		scheduler.tick(3);
		assertThat(calledCount(id)).isEqualTo(3);
	}

	@Test
	void failedStartSchedulesNothing() {
		GameId id = service.createGame().id();
		assertThatIllegalStateException().isThrownBy(() -> service.start(id));
		assertThat(scheduler.tasks()).isEmpty();
	}

	@Test
	void afterTheLastNumberCallingStopsAndTheLastChanceOpens() {
		GameId id = startedGameWith("Lance");
		scheduler.tick(75);

		assertThat(calledCount(id)).isEqualTo(75);
		assertThat(service.snapshot(id).status()).as("still open for claims").isEqualTo(GameStatus.IN_PROGRESS);
		Instant until = ManualTaskScheduler.NOW.plus(LAST_CHANCE);
		assertThat(service.snapshot(id).lastChanceUntil()).contains(until);
		assertThat(scheduler.activeTasks()).as("only the end of the last chance").singleElement().satisfies(task -> {
			assertThat(task.isOneShot()).isTrue();
			assertThat(task.startTime()).isEqualTo(until);
		});
	}

	@Test
	void whenTheLastChanceEndsUnclaimedTheEarliestBingoWins() {
		GameId id = service.createGame().id();
		Player ann = service.join(id, "Ann");
		Player bob = service.join(id, "Bob");
		service.start(id);
		scheduler.tick(75);
		List<Integer> called = service.snapshot(id).calledNumbers();
		int annAt = WinChecker.firstBingo(ann.card(), called).orElseThrow().calledCount();
		int bobAt = WinChecker.firstBingo(bob.card(), called).orElseThrow().calledCount();
		assertThat(annAt).as("this seed has no tie").isNotEqualTo(bobAt);

		scheduler.tick();

		GameSnapshot finished = service.snapshot(id);
		assertThat(finished.status()).isEqualTo(GameStatus.FINISHED);
		assertThat(finished.winner()).contains(annAt < bobAt ? ann.id() : bob.id());
		assertThat(finished.winClaimed()).isFalse();
		assertThat(scheduler.activeTasks()).isEmpty();
	}

	@Test
	void winningClaimDuringTheLastChanceCancelsIt() {
		GameId id = service.createGame().id();
		Player lance = service.join(id, "Lance");
		service.start(id);
		scheduler.tick(75);

		assertThat(service.claimBingo(id, lance.id())).isInstanceOf(ClaimResult.Won.class);
		assertThat(scheduler.activeTasks()).isEmpty();
		assertThat(service.snapshot(id).winClaimed()).isTrue();
	}

	@Test
	void eachGameHasItsOwnCalling() {
		GameId a = startedGameWith("Ann");
		GameId b = startedGameWith("Bob");
		scheduler.tick(2);

		assertThat(scheduler.activeTasks()).hasSize(2);
		assertThat(calledCount(a)).isEqualTo(2);
		assertThat(calledCount(b)).isEqualTo(2);
	}

	// --- Claiming ---

	@Test
	void winningClaimStopsCalling() {
		GameId id = service.createGame().id();
		Player lance = service.join(id, "Lance");
		service.start(id);
		tickUntilBingo(id, lance);

		assertThat(service.claimBingo(id, lance.id())).isInstanceOf(ClaimResult.Won.class);
		assertThat(scheduler.activeTasks()).isEmpty();

		int calledAtWin = calledCount(id);
		scheduler.tick();
		assertThat(calledCount(id)).isEqualTo(calledAtWin);
	}

	@Test
	void losingClaimKeepsCalling() {
		GameId id = service.createGame().id();
		Player lance = service.join(id, "Lance");
		service.start(id);
		scheduler.tick();

		assertThat(service.claimBingo(id, lance.id())).isInstanceOf(ClaimResult.NoBingo.class);
		assertThat(scheduler.activeTasks()).hasSize(1);
	}

	@Test
	void winningOneGameDoesNotStopAnother() {
		GameId a = service.createGame().id();
		Player ann = service.join(a, "Ann");
		service.start(a);
		GameId b = startedGameWith("Bob");

		tickUntilBingo(a, ann);
		service.claimBingo(a, ann.id());

		int bCalls = calledCount(b);
		scheduler.tick();
		assertThat(calledCount(b)).isEqualTo(bCalls + 1);
	}

	@Test
	void disqualifyingEveryoneEndsTheGameAndStopsCalling() {
		GameId id = service.createGame().id();
		Player lance = service.join(id, "Lance");
		service.start(id);
		for (int i = 0; i < 3; i++) {
			assertThat(service.claimBingo(id, lance.id())).isInstanceOf(ClaimResult.NoBingo.class);
		}

		assertThat(service.snapshot(id).status()).isEqualTo(GameStatus.FINISHED);
		assertThat(service.snapshot(id).winner()).isEmpty();
		assertThat(scheduler.activeTasks()).isEmpty();
	}

	@Test
	void disqualifyingOnePlayerKeepsTheGameGoing() {
		GameId id = service.createGame().id();
		Player lance = service.join(id, "Lance");
		service.join(id, "Bot");
		service.start(id);
		for (int i = 0; i < 3; i++) {
			service.claimBingo(id, lance.id());
		}

		assertThat(service.player(id, lance.id()).disqualified()).isTrue();
		assertThat(scheduler.activeTasks()).hasSize(1);
	}

	// --- Properties ---

	@Test
	void durationsMustBePositive() {
		assertThatIllegalArgumentException().isThrownBy(() -> properties(Duration.ZERO, LAST_CHANCE, 3));
		assertThatIllegalArgumentException().isThrownBy(() -> properties(Duration.ofSeconds(-1), LAST_CHANCE, 3));
		assertThatIllegalArgumentException().isThrownBy(() -> properties(INTERVAL, Duration.ZERO, 3))
				.withMessageContaining("bingo.last-chance");
		assertThatIllegalArgumentException().isThrownBy(() -> properties(INTERVAL, LAST_CHANCE, 0))
				.withMessageContaining("bingo.max-strikes");
		assertThatIllegalArgumentException()
				.isThrownBy(() -> new BingoProperties(INTERVAL, LAST_CHANCE, 3, Duration.ZERO, UNSTARTED_TTL))
				.withMessageContaining("bingo.finished-game-ttl");
		assertThatIllegalArgumentException()
				.isThrownBy(() -> new BingoProperties(INTERVAL, LAST_CHANCE, 3, FINISHED_TTL, Duration.ZERO))
				.withMessageContaining("bingo.unstarted-game-ttl");
	}
}
