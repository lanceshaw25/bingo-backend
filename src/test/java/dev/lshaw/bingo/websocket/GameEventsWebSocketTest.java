package dev.lshaw.bingo.websocket;

import com.jayway.jsonpath.JsonPath;
import dev.lshaw.bingo.events.GameEventsConfig;
import dev.lshaw.bingo.game.GameId;
import dev.lshaw.bingo.game.Player;
import dev.lshaw.bingo.service.GameService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.test.utils.ContainerTestUtils;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End to end: a game's events go through Kafka and the relay, and reach a STOMP client over a
 * real WebSocket, the way a browser or lanceBot would get them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "bingo.call-interval=50ms")
// Close this class's context when it is done, while the shared Kafka broker is still up. Its
// games keep calling numbers after the tests; if the context stayed cached until JVM exit, it
// would still be publishing after the broker stopped, and the producer would wait 30 seconds to
// close. (This class's own properties give it its own context anyway, so nothing is lost.)
@DirtiesContext
class GameEventsWebSocketTest {

	@LocalServerPort
	private int port;

	@Autowired
	private GameService games;

	@Autowired
	private KafkaListenerEndpointRegistry listeners;

	private WebSocketStompClient stompClient;

	private ThreadPoolTaskScheduler clientScheduler;

	@BeforeEach
	void setUp() {
		// The relay only gets events published after Kafka assigns it partitions (it starts at the
		// latest offset). Wait for that so no event is published too early.
		ContainerTestUtils.waitForAssignment(listeners.getListenerContainer(GameEventRelay.LISTENER_ID),
				GameEventsConfig.PARTITIONS);

		// The Java STOMP client: a WebSocket client underneath, STOMP frames on top. The client
		// picks a message converter by each frame's content-type; events are application/json.
		// A real client would use a JSON converter to get objects. This test wants the raw JSON,
		// so SimpleMessageConverter hands over the body bytes whatever the content-type.
		stompClient = new WebSocketStompClient(new StandardWebSocketClient());
		stompClient.setMessageConverter(new SimpleMessageConverter());
		// The client's own timers: it sends heartbeats, notices missing ones, and gives up on a
		// receipt that never comes. With a scheduler it asks for 10-second heartbeats by default.
		clientScheduler = new ThreadPoolTaskScheduler();
		clientScheduler.initialize();
		stompClient.setTaskScheduler(clientScheduler);
	}

	@AfterEach
	void tearDown() {
		stompClient.stop();
		clientScheduler.shutdown();
	}

	/** Opens the WebSocket and does the STOMP CONNECT / CONNECTED handshake. */
	private StompSession connect(StompSessionHandlerAdapter handler) throws Exception {
		return stompClient.connectAsync("ws://localhost:" + port + "/ws", handler).get(5, TimeUnit.SECONDS);
	}

	/**
	 * Subscribes, and returns once the subscription is live so the test can make things happen:
	 * SUBSCRIBE asks for a receipt, and the server sends RECEIPT once the broker has registered
	 * it (see {@link SubscribeReceiptInterceptor}).
	 */
	private BlockingQueue<String> subscribe(StompSession session, String destination) throws Exception {
		BlockingQueue<String> received = new LinkedBlockingQueue<>();
		StompHeaders headers = new StompHeaders();
		headers.setDestination(destination);
		headers.setReceipt("sub-receipt");
		CompletableFuture<Void> live = new CompletableFuture<>();
		StompSession.Subscription subscription = session.subscribe(headers, new StompFrameHandler() {
			@Override
			public Type getPayloadType(StompHeaders headers) {
				return byte[].class;
			}

			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
				received.add(new String((byte[]) payload, StandardCharsets.UTF_8));
			}
		});
		subscription.addReceiptTask(() -> live.complete(null));
		live.get(5, TimeUnit.SECONDS);
		return received;
	}

	/**
	 * The next event after {@code seen}, skipping older ones, as a client does with the
	 * {@code sequence} from the game's snapshot (see EVENTS.md). Needed because the game must
	 * exist before a client can subscribe to it, so its GameCreated (#1) may still be on its way
	 * through Kafka when the subscription goes live.
	 */
	private static String nextAfter(long seen, BlockingQueue<String> received) throws InterruptedException {
		while (true) {
			String json = received.poll(5, TimeUnit.SECONDS);
			assertThat(json).as("next event").isNotNull();
			if (JsonPath.<Integer>read(json, "$.sequence") > seen) {
				return json;
			}
		}
	}

	@Test
	void subscriberReceivesTheGamesEventsInOrder() throws Exception {
		StompSession session = connect(new StompSessionHandlerAdapter() {
		});
		GameId game = games.createGame().id();
		BlockingQueue<String> received = subscribe(session, GameEventRelay.destination(game.value()));
		long seen = games.snapshot(game).sequence();

		Player lance = games.join(game, "Lance");
		games.start(game);

		String joined = nextAfter(seen, received);
		assertThat(JsonPath.<String>read(joined, "$.type")).isEqualTo("PlayerJoined");
		assertThat(JsonPath.<Integer>read(joined, "$.sequence")).isEqualTo(2);
		assertThat(JsonPath.<String>read(joined, "$.name")).isEqualTo("Lance");
		String started = nextAfter(2, received);
		assertThat(JsonPath.<String>read(started, "$.type")).isEqualTo("GameStarted");
		for (int sequence = 4; sequence <= 6; sequence++) {
			String called = nextAfter(sequence - 1, received);
			assertThat(JsonPath.<String>read(called, "$.type")).isEqualTo("NumberCalled");
			assertThat(JsonPath.<Integer>read(called, "$.sequence")).isEqualTo(sequence);
			assertThat(JsonPath.<String>read(called, "$.gameId")).isEqualTo(game.toString());
			assertThat(called).doesNotContain(lance.id().toString());
		}
	}

	@Test
	void subscriberOnlyGetsItsOwnGame() throws Exception {
		StompSession session = connect(new StompSessionHandlerAdapter() {
		});
		GameId mine = games.createGame().id();
		GameId other = games.createGame().id();
		BlockingQueue<String> received = subscribe(session, GameEventRelay.destination(mine.value()));

		games.join(other, "Bot");
		games.join(mine, "Lance");

		String event = nextAfter(1, received);
		assertThat(JsonPath.<String>read(event, "$.name")).isEqualTo("Lance");
		Thread.sleep(500);
		received.add(event);
		assertThat(received).allSatisfy(json ->
				assertThat(JsonPath.<String>read(json, "$.gameId")).isEqualTo(mine.toString()));
	}

	@Test
	void serverAgreesToHeartbeats() throws Exception {
		// The client's CONNECT asks for heart-beat:10000,10000, as stompjs does. CONNECTED gives
		// the server's side: how often it will send, and how often it wants to hear from us.
		CompletableFuture<String> heartbeat = new CompletableFuture<>();
		connect(new StompSessionHandlerAdapter() {
			@Override
			public void afterConnected(StompSession session, StompHeaders connected) {
				heartbeat.complete(connected.getFirst("heart-beat"));
			}
		});

		assertThat(heartbeat.get(5, TimeUnit.SECONDS)).isEqualTo("10000,10000");
	}

	@Test
	void clientsCannotSendToAGameTopic() throws Exception {
		GameId game = games.createGame().id();
		String destination = GameEventRelay.destination(game.value());
		StompSession listener = connect(new StompSessionHandlerAdapter() {
		});
		BlockingQueue<String> received = subscribe(listener, destination);

		CompletableFuture<String> error = new CompletableFuture<>();
		StompSession forger = connect(new StompSessionHandlerAdapter() {
			@Override
			public Type getPayloadType(StompHeaders headers) {
				return byte[].class;
			}

			/** Called for frames that are not for a subscription, such as ERROR. */
			@Override
			public void handleFrame(StompHeaders headers, Object payload) {
				error.complete(headers.getFirst("message"));
			}
		});
		String forged = "{\"type\":\"NumberCalled\",\"number\":1}";
		forger.send(destination, forged.getBytes(StandardCharsets.UTF_8));

		assertThat(error.get(5, TimeUnit.SECONDS)).startsWith("Clients cannot send to " + destination);
		Thread.sleep(500);
		assertThat(received).doesNotContain(forged);
	}
}
