package dev.lshaw.bingo.service;

import dev.lshaw.bingo.game.ClaimResult;
import dev.lshaw.bingo.game.Column;
import dev.lshaw.bingo.game.Game;
import dev.lshaw.bingo.game.GameEventListener;
import dev.lshaw.bingo.game.GameId;
import dev.lshaw.bingo.game.GameSnapshot;
import dev.lshaw.bingo.game.GameStatus;
import dev.lshaw.bingo.game.Player;
import dev.lshaw.bingo.game.PlayerId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.random.RandomGenerator;

/**
 * Holds every game and runs its timers: calling each game's numbers, ending the last chance to
 * claim once the numbers run out, and removing games that are over (see
 * {@link #removeExpiredGames()}).
 *
 * <p>Games are kept in memory, so they are lost when the server restarts. Game rules live in
 * {@link Game}; this class finds the right game, delegates to it, and schedules number calls.
 *
 * <p>Every game reports its events to the {@link GameEventListener} given here, which publishes
 * them to Kafka in the running app.
 */
@Service
public class GameService {

	private static final Logger log = LoggerFactory.getLogger(GameService.class);

	private final Map<GameId, Game> games = new ConcurrentHashMap<>();
	/**
	 * When each game was created and, once it is over, finished. {@link Game} has no clock, so
	 * the service keeps the times; they order the list of games and decide when games are removed.
	 */
	private final Map<GameId, Instant> createdAt = new ConcurrentHashMap<>();
	private final Map<GameId, Instant> finishedAt = new ConcurrentHashMap<>();
	/** The repeating number-calling task for each game that is being called. */
	private final Map<GameId, ScheduledFuture<?>> callingTasks = new ConcurrentHashMap<>();
	/** The task that ends each game's last chance to claim, while it is open. */
	private final Map<GameId, ScheduledFuture<?>> lastChanceTasks = new ConcurrentHashMap<>();

	private final TaskScheduler scheduler;
	private final RandomGenerator rng;
	private final Duration callInterval;
	private final Duration lastChance;
	private final int maxStrikes;
	private final Duration finishedGameTtl;
	private final Duration unstartedGameTtl;
	private final GameEventListener events;

	/**
	 * @param scheduler runs the games' timers. The app has two schedulers (see
	 *     {@code GameConfig#gameScheduler}), so this names the game one.
	 */
	public GameService(@Qualifier(GameConfig.GAME_SCHEDULER) TaskScheduler scheduler, RandomGenerator rng, BingoProperties properties,
			GameEventListener events) {
		this.scheduler = scheduler;
		this.rng = rng;
		this.callInterval = properties.callInterval();
		this.lastChance = properties.lastChance();
		this.maxStrikes = properties.maxStrikes();
		this.finishedGameTtl = properties.finishedGameTtl();
		this.unstartedGameTtl = properties.unstartedGameTtl();
		this.events = events;
	}

	/** Creates a game that is waiting for players. */
	public GameSnapshot createGame() {
		Game game = new Game(GameId.random(), rng, events, maxStrikes);
		// GameCreated was sent from the constructor, just before this put. A client reacting to it
		// could in theory ask for the game first and get a 404, but Kafka's round trip makes that
		// very unlikely.
		createdAt.put(game.id(), now());
		games.put(game.id(), game);
		log.info("Created game {}", game.id());
		return game.snapshot();
	}

	/** A game in the list of games, with when it was created. */
	public record ListedGame(GameSnapshot game, Instant createdAt) {
	}

	/** Every game, newest first. */
	public List<ListedGame> games() {
		return games.values().stream()
				.map(game -> new ListedGame(game.snapshot(), createdAt.get(game.id())))
				// A game being created or removed this instant may be missing its time; skip it.
				.filter(listed -> listed.createdAt() != null)
				.sorted(Comparator.comparing(ListedGame::createdAt).reversed())
				.toList();
	}

	/** @throws GameNotFoundException if there is no such game */
	public GameSnapshot snapshot(GameId gameId) {
		return find(gameId).snapshot();
	}

	/**
	 * @throws GameNotFoundException if there is no such game
	 * @see Game#join(String)
	 */
	public Player join(GameId gameId, String name) {
		Player player = find(gameId).join(name);
		log.info("Player {} ({}) joined game {}", player.name(), player.id(), gameId);
		return player;
	}

	/**
	 * @throws GameNotFoundException if there is no such game
	 * @throws PlayerNotFoundException if the game has no such player
	 */
	public Player player(GameId gameId, PlayerId playerId) {
		return find(gameId).player(playerId).orElseThrow(() -> new PlayerNotFoundException(gameId, playerId));
	}

	/**
	 * Starts the game and begins calling numbers, the first one {@code bingo.call-interval} from now.
	 *
	 * @throws GameNotFoundException if there is no such game
	 * @see Game#start()
	 */
	public void start(GameId gameId) {
		find(gameId).start();
		Instant firstCall = scheduler.getClock().instant().plus(callInterval);
		callingTasks.put(gameId, scheduler.scheduleWithFixedDelay(() -> callNextNumber(gameId), firstCall, callInterval));
		log.info("Started game {}; calling a number every {}", gameId, callInterval);
	}

	/**
	 * A player claims Bingo. If the claim finishes the game (a win, or the last player still in
	 * being disqualified), this also stops the game's timers.
	 *
	 * @throws GameNotFoundException if there is no such game
	 * @throws PlayerNotFoundException if the game has no such player
	 * @see Game#claimBingo(PlayerId)
	 */
	public ClaimResult claimBingo(GameId gameId, PlayerId playerId) {
		Game game = find(gameId);
		// Players are never removed, so this check cannot go stale before the claim below.
		if (game.player(playerId).isEmpty()) {
			throw new PlayerNotFoundException(gameId, playerId);
		}
		ClaimResult result = game.claimBingo(playerId);
		switch (result) {
			case ClaimResult.Won won -> log.info("Player {} won game {} with {}", playerId, gameId, won.lines());
			case ClaimResult.NoBingo(int strikes, int strikesLeft) when strikesLeft == 0 ->
					log.info("Player {} disqualified from game {} after {} wrong claims", playerId, gameId, strikes);
			default -> {
			}
		}
		if (game.status() == GameStatus.FINISHED) {
			stopCalling(gameId);
			cancelLastChance(gameId);
			finishedAt.putIfAbsent(gameId, now());
		}
		return result;
	}

	/**
	 * Run by the scheduler for each game. After the last number it stops itself and opens the
	 * last chance right away, rather than one interval later.
	 */
	private void callNextNumber(GameId gameId) {
		Game game = games.get(gameId);
		OptionalInt number = game == null ? OptionalInt.empty() : game.tryCallNextNumber();
		if (number.isEmpty()) {
			stopCalling(gameId);
			return;
		}
		int n = number.getAsInt();
		log.info("Game {} called {}-{}", gameId, Column.forNumber(n), n);
		if (!game.hasNumbersLeft()) {
			stopCalling(gameId);
			startLastChance(game);
		}
	}

	private void startLastChance(Game game) {
		Instant until = scheduler.getClock().instant().plus(lastChance);
		// False if a claim won since the last number was called; then there is nothing to end.
		if (game.startLastChance(until)) {
			lastChanceTasks.put(game.id(), scheduler.schedule(() -> endLastChance(game), until));
			log.info("Game {} called every number; last chance to claim until {}", game.id(), until);
		}
	}

	/** Run by the scheduler when a game's last chance ends. */
	private void endLastChance(Game game) {
		lastChanceTasks.remove(game.id());
		game.endLastChance().ifPresent(winner ->
				log.info("No one claimed game {}; {} ({}) had Bingo first and wins", game.id(), winner.name(), winner.id()));
		if (game.status() == GameStatus.FINISHED) {
			finishedAt.putIfAbsent(game.id(), now());
		}
	}

	/**
	 * Removes games that are over, so the list of games (and the memory they use) does not grow
	 * forever: finished games {@code bingo.finished-game-ttl} after they finished, and games nobody
	 * started {@code bingo.unstarted-game-ttl} after they were created. Games in progress are left
	 * alone; they always finish, after the last number and the last chance.
	 *
	 * <p>{@code @Scheduled} has Spring run this every minute, so a game goes up to a minute after
	 * its time. A removed game is simply gone: asking for it gives 404, like a game that never was.
	 * No event is sent; players still on the game's page keep what they see.
	 */
	@Scheduled(fixedDelay = 1, initialDelay = 1, timeUnit = TimeUnit.MINUTES)
	public void removeExpiredGames() {
		Instant now = now();
		for (Game game : games.values()) {
			GameId id = game.id();
			boolean expired = switch (game.status()) {
				case FINISHED -> isOlderThan(finishedAt.get(id), finishedGameTtl, now);
				case WAITING_FOR_PLAYERS -> isOlderThan(createdAt.get(id), unstartedGameTtl, now);
				case IN_PROGRESS -> false;
			};
			// A game that starts between the check and here is removed anyway; its number calls
			// stop on their own once they find the game gone (see callNextNumber).
			if (expired && games.remove(id, game)) {
				createdAt.remove(id);
				finishedAt.remove(id);
				log.info("Removed game {} ({})", id, game.status());
			}
		}
	}

	private static boolean isOlderThan(Instant time, Duration ttl, Instant now) {
		return time != null && !time.plus(ttl).isAfter(now);
	}

	private Instant now() {
		return scheduler.getClock().instant();
	}

	private void cancelLastChance(GameId gameId) {
		ScheduledFuture<?> task = lastChanceTasks.remove(gameId);
		if (task != null) {
			task.cancel(false);
		}
	}

	private void stopCalling(GameId gameId) {
		ScheduledFuture<?> task = callingTasks.remove(gameId);
		if (task != null) {
			task.cancel(false);
			log.info("Stopped calling numbers for game {}", gameId);
		}
	}

	private Game find(GameId gameId) {
		Game game = games.get(gameId);
		if (game == null) {
			throw new GameNotFoundException(gameId);
		}
		return game;
	}
}
