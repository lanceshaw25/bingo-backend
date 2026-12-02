package dev.lshaw.bingo.websocket;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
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
 *   <li>Send {@code SUBSCRIBE} with {@code destination:/topic/games/{gameId}}.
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
@EnableConfigurationProperties(WebSocketProperties.class)
class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

	/** The URL path clients open a WebSocket to. */
	static final String ENDPOINT = "/ws";

	/** Destinations starting with this are handled by the broker: clients subscribe to them. */
	static final String TOPIC_PREFIX = "/topic";

	private final WebSocketProperties properties;

	WebSocketConfig(WebSocketProperties properties) {
		this.properties = properties;
	}

	/**
	 * The HTTP endpoint that accepts WebSocket handshakes. After the upgrade, everything on the
	 * connection is STOMP frames.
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
	 *   <li>{@code setApplicationDestinationPrefixes("/app")}: frames a client {@code SEND}s to
	 *       {@code /app/...} would go to {@code @MessageMapping} methods in our code, like REST
	 *       controllers for STOMP. Clients use REST for actions today, so nothing listens there yet.
	 * </ul>
	 */
	@Override
	public void configureMessageBroker(MessageBrokerRegistry registry) {
		registry.enableSimpleBroker(TOPIC_PREFIX);
		registry.setApplicationDestinationPrefixes("/app");
	}

	/**
	 * The {@code clientInboundChannel} carries every frame clients send, before it reaches the
	 * broker or a {@code @MessageMapping} method. Interceptors here can inspect or reject frames.
	 */
	@Override
	public void configureClientInboundChannel(ChannelRegistration registration) {
		registration.interceptors(new ServerOnlyTopicsInterceptor());
	}
}
