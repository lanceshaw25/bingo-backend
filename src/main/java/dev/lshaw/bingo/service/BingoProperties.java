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
 */
@ConfigurationProperties("bingo")
public record BingoProperties(
		@DefaultValue("5s") Duration callInterval,
		@DefaultValue("60s") Duration lastChance) {

	public BingoProperties {
		requirePositive(callInterval, "bingo.call-interval");
		requirePositive(lastChance, "bingo.last-chance");
	}

	private static void requirePositive(Duration duration, String name) {
		Objects.requireNonNull(duration, name);
		if (duration.isZero() || duration.isNegative()) {
			throw new IllegalArgumentException(name + " must be positive, but was " + duration);
		}
	}
}
