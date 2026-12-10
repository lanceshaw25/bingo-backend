package dev.lshaw.bingo.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The REST API answers browsers the way CORS expects. MockMvc plays the browser by sending the
 * {@code Origin} header (and, for a preflight, {@code Access-Control-Request-*}) itself.
 */
// Default settings (bingo.web.allowed-origins = http://localhost:*). Keeping the same annotations
// as OpenApiDocsTest lets Spring reuse that test's application context and embedded broker; a
// property override here would start another of each.
@SpringBootTest
// The app creates its Kafka topic at startup; without a broker it would wait for a timeout.
@EmbeddedKafka
@AutoConfigureMockMvc
class CorsTest {

	private static final String VITE = "http://localhost:5173";

	@Autowired
	MockMvc mvc;

	@Test
	void preflightForAJsonPostFromAnAllowedOriginIsApproved() throws Exception {
		mvc.perform(options("/api/games")
						.header(HttpHeaders.ORIGIN, VITE)
						.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
						.header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type"))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, VITE))
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, containsString("POST")))
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString("content-type")))
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600"))
				.andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
	}

	@Test
	void responsesToAnAllowedOriginCarryCorsHeaders() throws Exception {
		// Any port matches http://localhost:*.
		mvc.perform(get("/api/games").header(HttpHeaders.ORIGIN, "http://localhost:3000"))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000"));
	}

	@Test
	void createExposesTheLocationHeaderToScripts() throws Exception {
		mvc.perform(post("/api/games").header(HttpHeaders.ORIGIN, VITE).contentType(MediaType.APPLICATION_JSON))
				.andExpect(status().isCreated())
				.andExpect(header().exists(HttpHeaders.LOCATION))
				.andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, containsString("Location")));
	}

	@Test
	void otherOriginsAreRefused() throws Exception {
		// Includes other hosts that look local: only localhost is on the default list.
		mvc.perform(options("/api/games")
						.header(HttpHeaders.ORIGIN, "https://evil.example")
						.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
				.andExpect(status().isForbidden())
				.andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
		mvc.perform(get("/api/games").header(HttpHeaders.ORIGIN, "http://127.0.0.1:5173"))
				.andExpect(status().isForbidden());
	}

	@Test
	void methodsTheApiDoesNotUseAreNotApproved() throws Exception {
		mvc.perform(options("/api/games")
						.header(HttpHeaders.ORIGIN, VITE)
						.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "DELETE"))
				.andExpect(status().isForbidden());
	}

	@Test
	void requestsWithoutAnOriginAreUnaffected() throws Exception {
		// curl, lanceBot, and same-origin requests send no Origin header.
		mvc.perform(get("/api/games"))
				.andExpect(status().isOk())
				.andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
	}
}
