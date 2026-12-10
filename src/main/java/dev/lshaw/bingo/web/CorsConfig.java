package dev.lshaw.bingo.web;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Lets pages from the allowed origins call the REST API from a browser.
 *
 * <p><b>Why this is needed.</b> Browsers follow the same-origin policy: JavaScript on a page from
 * {@code http://localhost:5173} (the Vite dev server) may send a request to
 * {@code http://localhost:8080}, but the browser will not let the script read the response
 * unless the server says that origin is allowed. CORS (Cross-Origin Resource Sharing) is how the
 * server says so, with {@code Access-Control-Allow-*} response headers. Without it, a malicious
 * site could use a visitor's browser to read from servers that trust that visitor.
 *
 * <p><b>Preflight.</b> Our {@code POST}s send {@code Content-Type: application/json}, which
 * browsers treat as non-simple. Before sending one, the browser asks first with an
 * {@code OPTIONS} request naming the method and headers it wants to use. Spring answers it from
 * the rules below, without calling the controller; if the answer does not allow the request, the
 * browser never sends it. The browser caches the answer for {@code maxAge}.
 *
 * <p>curl, lanceBot, and other non-browser clients ignore all of this. CORS protects browser
 * users; it does not keep anyone out of the API.
 */
@Configuration
@EnableConfigurationProperties(WebProperties.class)
class CorsConfig implements WebMvcConfigurer {

	private final WebProperties properties;

	CorsConfig(WebProperties properties) {
		this.properties = properties;
	}

	@Override
	public void addCorsMappings(CorsRegistry registry) {
		registry.addMapping("/api/**")
				// Patterns (rather than exact origins) so http://localhost:* matches any port.
				.allowedOriginPatterns(properties.allowedOrigins().toArray(String[]::new))
				.allowedMethods("GET", "POST")
				.allowedHeaders(HttpHeaders.CONTENT_TYPE)
				// Scripts can read only a few "safe" response headers unless more are listed.
				// Create and join return the new resource's URL in Location.
				.exposedHeaders(HttpHeaders.LOCATION)
				// No cookies or other credentials: player IDs travel in the URL.
				.allowCredentials(false)
				.maxAge(3600);
	}
}
