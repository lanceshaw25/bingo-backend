package dev.lshaw.bingo.websocket;

import dev.lshaw.bingo.events.GameEventMessage;
import dev.lshaw.bingo.events.GameEventsConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * Reads game events from Kafka and sends each one to the game's STOMP destination,
 * {@code /topic/games/{gameId}}, where the broker copies it to every subscribed client.
 *
 * <pre>
 * Game ─▶ Kafka publisher ─▶ bingo.game-events ─▶ this relay ─▶ broker ─▶ subscribed clients
 * </pre>
 *
 * <p>Why go through Kafka instead of sending straight from the game? The broker only knows the
 * clients connected to this instance. With more than one instance, a player connected to one
 * instance needs the events for a game running on another; every instance reading the topic
 * makes that work.
 *
 * <p><b>Consumer group.</b> Kafka splits a topic's partitions among the consumers in a group, so
 * that each event is processed once per group. That suits sharing work, but not this: every
 * instance must see every event, because each has its own connected clients. So each instance
 * joins its own group, named with a random suffix ({@code ${random.uuid}} is a new UUID each
 * time the app starts). A restarted instance gets a new group and, with
 * {@code auto-offset-reset: latest}, starts at the newest event. Kafka deletes abandoned groups'
 * saved positions after a week.
 */
@Component
class GameEventRelay {

	/** The listener container's ID, which tests use to wait until it has its partitions. */
	static final String LISTENER_ID = "game-event-relay";

	private static final Logger log = LoggerFactory.getLogger(GameEventRelay.class);

	private final SimpMessagingTemplate messaging;

	GameEventRelay(SimpMessagingTemplate messaging) {
		this.messaging = messaging;
	}

	/** The STOMP destination clients subscribe to for one game's events. */
	static String destination(UUID gameId) {
		return WebSocketConfig.TOPIC_PREFIX + "/games/" + gameId;
	}

	/**
	 * Called by Spring Kafka's listener container, on its own thread, once per message. The
	 * container polls Kafka, deserializes each value into a {@link GameEventMessage}, and calls
	 * this. Messages from one partition arrive one at a time, in order, so one game's events reach
	 * the broker in sequence order.
	 *
	 * <p>{@code convertAndSend} converts the event to JSON and passes it to the broker, which sends
	 * a STOMP {@code MESSAGE} frame to each subscriber. If no one is subscribed, it is dropped.
	 */
	@KafkaListener(id = LISTENER_ID, topics = GameEventsConfig.TOPIC, groupId = "bingo-backend-${random.uuid}")
	void relay(GameEventMessage event) {
		messaging.convertAndSend(destination(event.gameId()), event);
		log.debug("Relayed {} #{} for game {}", event.getClass().getSimpleName(), event.sequence(), event.gameId());
	}
}
