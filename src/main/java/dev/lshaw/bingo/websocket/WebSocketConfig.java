package dev.lshaw.bingo.websocket;

import dev.lshaw.bingo.web.WebProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * Sets up STOMP over WebSocket.
 *
 * <p>How a client uses it:
 * <ol>
 *   <li>Open a WebSocket to {@value #ENDPOINT}. This is an HTTP request that the server
 *       "upgrades" to a WebSocket (HTTP status 101).
 *   <li>Send a STOMP {@code CONNECT} frame over it; the server answers {@code CONNECTED}.
 *   <li>Send {@code SUBSCRIBE} with {@code destination:/topic/games/{gameId}} and, optionally,
 *       {@code receipt:<id>}; the server answers {@code RECEIPT} once the subscription is live
 *       (see {@link SubscribeReceiptInterceptor}).
 *   <li>Receive a {@code MESSAGE} frame for each event in that game.
 * </ol>
 *
 * <p>{@link EnableWebSocketMessageBroker} turns on Spring's STOMP support: it parses STOMP frames
 * arriving on WebSockets, routes them by destination, and gives the app a
 * {@code SimpMessagingTemplate} for sending messages to a destination. ("Simp" is Spring's name
 * for Simple Messaging Protocols such as STOMP.)
 */
@Configuration
@EnableWebSocketMessageBroker
class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

	/** The URL path clients open a WebSocket to. */
	static final String ENDPOINT = "/ws";

	/** Destinations starting with this are handled by the broker: clients subscribe to them. */
	static final String TOPIC_PREFIX = "/topic";

	/**
	 * How often each side must send something, in milliseconds: a frame or, on a quiet
	 * connection, a heartbeat (a bare newline). Matches the stompjs client's default.
	 */
	static final long HEARTBEAT_MS = 10_000;

	private final WebProperties properties;

	private final TaskScheduler heartbeatScheduler;

	/**
	 * {@code messageBrokerTaskScheduler} is a scheduler Spring's STOMP support defines for the
	 * broker. It is built from this very configuration, so asking for it directly would be a
	 * cycle; {@code @Lazy} injects a stand-in that finds the real one on first use, by which time
	 * it exists.
	 */
	WebSocketConfig(WebProperties properties,
			@Lazy @Qualifier("messageBrokerTaskScheduler") TaskScheduler heartbeatScheduler) {
		this.properties = properties;
		this.heartbeatScheduler = heartbeatScheduler;
	}

	/**
	 * The HTTP endpoint that accepts WebSocket handshakes. After the upgrade, everything on the
	 * connection is STOMP frames.
	 *
	 * <p>A browser sends an {@code Origin} header with the handshake, naming the site whose page is
	 * connecting. Origins not in {@code bingo.web.allowed-origins} get a 403, so other websites
	 * cannot connect on a visitor's behalf. (This is the WebSocket counterpart of CORS for the
	 * REST API; see {@code CorsConfig}.)
	 *
	 * <p>No SockJS fallback: that emulates WebSockets over plain HTTP for very old browsers and
	 * proxies, which we do not need.
	 */
	@Override
	public void registerStompEndpoints(StompEndpointRegistry registry) {
		registry.addEndpoint(ENDPOINT)
				.setAllowedOriginPatterns(properties.allowedOrigins().toArray(String[]::new));
	}

	/**
	 * Where frames go once they arrive.
	 *
	 * <ul>
	 *   <li>{@code enableSimpleBroker("/topic")}: an in-memory broker. It remembers which
	 *       connection subscribed to which {@code /topic/...} destination, and copies each message
	 *       sent to a destination to every subscriber. It lives in this app's memory, so it only
	 *       knows the clients connected to this instance; that is why events travel between
	 *       instances through Kafka. (Spring can instead relay to an external broker such as
	 *       RabbitMQ; we do not need that.)
	 *   <li>Heartbeats: in {@code CONNECT} a client says how often it can send and wants to receive
	 *       heartbeats; {@code CONNECTED} carries the server's side. With a scheduler and
	 *       {@link #HEARTBEAT_MS}, the broker sends a heartbeat when it has sent nothing else for
	 *       that long, and closes a connection it has heard nothing from for three times that long.
	 *       The client does the same, so a connection that died silently (a laptop asleep, a phone
	 *       changing networks) is noticed within seconds and the client reconnects. Without them
	 *       ({@code heart-beat:0,0}) nobody notices until the operating system gives up.
	 *   <li>{@code setApplicationDestinationPrefixes("/app")}: frames a client {@code SEND}s to
	 *       {@code /app/...} would go to {@code @MessageMapping} methods in our code, like REST
	 *       controllers for STOMP. Clients use REST for actions today, so nothing listens there yet.
	 * </ul>
	 */
	@Override
	public void configureMessageBroker(MessageBrokerRegistry registry) {
		registry.enableSimpleBroker(TOPIC_PREFIX)
				.setTaskScheduler(heartbeatScheduler)
				.setHeartbeatValue(new long[] {HEARTBEAT_MS, HEARTBEAT_MS}); // {send, receive}
		registry.setApplicationDestinationPrefixes("/app");
	}

	/**
	 * The {@code clientInboundChannel} carries every frame clients send, before it reaches the
	 * broker or a {@code @MessageMapping} method. Interceptors here can inspect or reject frames,
	 * or act once they have been handled.
	 */
	@Override
	public void configureClientInboundChannel(ChannelRegistration registration) {
		registration.interceptors(new ServerOnlyTopicsInterceptor(), new SubscribeReceiptInterceptor());
	}
}
