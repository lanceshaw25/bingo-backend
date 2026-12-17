package dev.lshaw.bingo.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Objects;

/**
 * Settings under {@code bingo.*} in {@code application.yaml}.
 *
 * @param callInterval how long to wait between called numbers ({@code bingo.call-interval})
 * @param lastChance how long players can still claim after the last number is called, before the
 *     win goes to whoever had Bingo first ({@code bingo.last-chance})
 * @param maxStrikes how many strikes (claims without Bingo) disqualify a player
 *     ({@code bingo.max-strikes})
 * @param finishedGameTtl how long a finished game stays, so players can still see the result,
 *     before it is removed ({@code bingo.finished-game-ttl})
 * @param unstartedGameTtl how long a game that nobody starts stays before it is removed
 *     ({@code bingo.unstarted-game-ttl})
 */
@ConfigurationProperties("bingo")
public record BingoProperties(
		@DefaultValue("5s") Duration callInterval,
		@DefaultValue("60s") Duration lastChance,
		@DefaultValue("3") int maxStrikes,
		@DefaultValue("30m") Duration finishedGameTtl,
		@DefaultValue("1h") Duration unstartedGameTtl) {

	public BingoProperties {
		requirePositive(callInterval, "bingo.call-interval");
		requirePositive(lastChance, "bingo.last-chance");
		requirePositive(finishedGameTtl, "bingo.finished-game-ttl");
		requirePositive(unstartedGameTtl, "bingo.unstarted-game-ttl");
		if (maxStrikes < 1) {
			throw new IllegalArgumentException("bingo.max-strikes must be at least 1, but was " + maxStrikes);
		}
	}

	private static void requirePositive(Duration duration, String name) {
		Objects.requireNonNull(duration, name);
		if (duration.isZero() || duration.isNegative()) {
			throw new IllegalArgumentException(name + " must be positive, but was " + duration);
		}
	}
}
