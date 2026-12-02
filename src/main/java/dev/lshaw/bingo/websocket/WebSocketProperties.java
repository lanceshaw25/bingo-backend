package dev.lshaw.bingo.websocket;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Settings under {@code bingo.websocket.*} in {@code application.yaml}.
 *
 * @param allowedOrigins web page origins allowed to open a WebSocket, as patterns such as
 *     {@code http://localhost:*} ({@code bingo.websocket.allowed-origins}). A browser sends an
 *     {@code Origin} header with the WebSocket handshake naming the site whose page is connecting;
 *     the server refuses origins not on this list, so other websites cannot connect on a
 *     visitor's behalf. Non-browser clients such as lanceBot send no {@code Origin} and are not
 *     affected.
 */
@ConfigurationProperties("bingo.websocket")
public record WebSocketProperties(@DefaultValue("http://localhost:*") List<String> allowedOrigins) {

	public WebSocketProperties {
		allowedOrigins = List.copyOf(allowedOrigins);
	}
}
