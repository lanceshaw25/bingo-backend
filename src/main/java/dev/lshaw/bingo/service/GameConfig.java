package dev.lshaw.bingo.service;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.security.SecureRandom;
import java.util.random.RandomGenerator;

/**
 * Beans the game service needs.
 *
 * <p>{@code @EnableScheduling} turns on {@code @Scheduled} methods, such as
 * {@link GameService#removeExpiredGames()}.
 */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(BingoProperties.class)
class GameConfig {

	/**
	 * Deals cards and orders calls for every game. {@link SecureRandom} is unpredictable, so a
	 * client cannot work out upcoming numbers, and it is safe to share between threads.
	 */
	/**
	 * The scheduler that runs the games: calling numbers, ending last chances, and
	 * {@code @Scheduled} methods (which look for a scheduler named {@value #GAME_SCHEDULER}).
	 *
	 * <p>Spring Boot normally creates this itself, but only if the app has no scheduler at all,
	 * and Spring's WebSocket support defines one for the STOMP broker
	 * ({@code messageBrokerTaskScheduler}, which sends heartbeats). Without this bean the games
	 * would quietly share the broker's threads, and a game task held up (say, sending to Kafka
	 * while it is down, which can block for {@code max.block.ms}) would delay heartbeats until
	 * clients dropped their connections. With it, each has its own threads.
	 *
	 * <p>Boot's builder applies the {@code spring.task.scheduling.*} settings in
	 * {@code application.yaml}: the pool size and the {@code game-} thread name prefix.
	 */
	@Bean(GAME_SCHEDULER)
	ThreadPoolTaskScheduler gameScheduler(ThreadPoolTaskSchedulerBuilder builder) {
		return builder.build();
	}

	/** The game scheduler's bean name; {@code @Scheduled} uses the scheduler with this name. */
	static final String GAME_SCHEDULER = "taskScheduler";

	@Bean
	RandomGenerator gameRandom() {
		return new SecureRandom();
	}
}
