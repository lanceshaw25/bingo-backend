package dev.lshaw.bingo.web;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Settings under {@code bingo.web.*} in {@code application.yaml}.
 *
 * @param allowedOrigins origins of web pages allowed to use this server from a browser, as
 *     patterns such as {@code http://localhost:*} ({@code bingo.web.allowed-origins}). An origin
 *     is the scheme, host, and port of the site a page came from. The same list applies to the
 *     REST API (see {@link CorsConfig}) and to WebSocket handshakes, since a browser client needs
 *     both. Non-browser clients such as lanceBot are not affected: origin checks are a browser
 *     protection.
 */
@ConfigurationProperties("bingo.web")
public record WebProperties(@DefaultValue("http://localhost:*") List<String> allowedOrigins) {

	public WebProperties {
		allowedOrigins = List.copyOf(allowedOrigins);
	}
}
