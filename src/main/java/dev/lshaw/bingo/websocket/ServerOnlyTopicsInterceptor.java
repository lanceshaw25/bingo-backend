package dev.lshaw.bingo.websocket;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;

/**
 * Rejects STOMP {@code SEND} frames from clients to {@code /topic/...}.
 *
 * <p>Spring's simple broker accepts a client's {@code SEND} to any destination it handles and
 * passes it to every subscriber. Without this check, any client could send a fake
 * {@code NumberCalled} to everyone in a game. Only the server publishes game events.
 *
 * <p>Registered on the {@code clientInboundChannel}, which carries every frame clients send.
 * {@link #preSend} sees each one before it is delivered; throwing stops it, and Spring answers
 * the client with a STOMP {@code ERROR} frame and closes the connection.
 */
class ServerOnlyTopicsInterceptor implements ChannelInterceptor {

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		// Spring keeps the STOMP command and headers (destination, subscription id, ...) in the
		// message's headers; the accessor gives typed access to them.
		StompHeaderAccessor stomp = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (stomp != null && StompCommand.SEND.equals(stomp.getCommand()) && isTopic(stomp.getDestination())) {
			throw new MessageDeliveryException(message,
					"Clients cannot send to " + stomp.getDestination() + "; only the server publishes there");
		}
		return message;
	}

	private static boolean isTopic(String destination) {
		String prefix = WebSocketConfig.TOPIC_PREFIX;
		return destination != null && (destination.equals(prefix) || destination.startsWith(prefix + "/"));
	}
}
