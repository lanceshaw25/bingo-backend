package dev.lshaw.bingo.websocket;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.broker.AbstractBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;

/**
 * Answers a {@code SUBSCRIBE} that asks for a receipt with a STOMP {@code RECEIPT} frame, once
 * the broker has registered the subscription.
 *
 * <p>Why a client wants this: EVENTS.md has it subscribe first, then fetch the game view. If it
 * fetched the view before the subscription was in place, an event in between would be in neither.
 * A client adds a {@code receipt:<id>} header to {@code SUBSCRIBE} and fetches the view when
 * {@code RECEIPT} with {@code receipt-id:<id>} comes back. Spring's simple broker answers a
 * receipt only on {@code DISCONNECT}, so this class adds it for {@code SUBSCRIBE}.
 *
 * <p>How: the {@code clientInboundChannel} hands each frame to its handlers on a thread pool. An
 * {@link ExecutorChannelInterceptor} is told {@link #afterMessageHandled after each handler has
 * handled it}. When that handler is the broker, the subscription is now registered, so the
 * receipt can go out on the {@code clientOutboundChannel}, which carries frames to clients.
 * Any event published after that reaches the client.
 */
class SubscribeReceiptInterceptor implements ExecutorChannelInterceptor {

	@Override
	public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
			Exception ex) {
		if (ex != null || !(handler instanceof AbstractBrokerMessageHandler broker)) {
			return;
		}
		StompHeaderAccessor stomp = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (stomp == null || !StompCommand.SUBSCRIBE.equals(stomp.getCommand()) || stomp.getReceipt() == null) {
			return;
		}
		StompHeaderAccessor receipt = StompHeaderAccessor.create(StompCommand.RECEIPT);
		receipt.setReceiptId(stomp.getReceipt());
		receipt.setSessionId(stomp.getSessionId()); // which client connection to send it on
		broker.getClientOutboundChannel().send(MessageBuilder.createMessage(new byte[0], receipt.getMessageHeaders()));
	}
}
