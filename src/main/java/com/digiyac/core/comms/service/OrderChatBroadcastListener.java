package com.digiyac.core.comms.service;

import com.digiyac.core.comms.event.OrderChatMessageSentEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Broadcasts persisted order chat messages over STOMP strictly after transaction commit,
 * preventing ghost messages on rollback and decoupling {@link OrderChatService} from
 * {@link SimpMessagingTemplate}.
 */
@Component
public class OrderChatBroadcastListener {

    private static final Logger log = LoggerFactory.getLogger(OrderChatBroadcastListener.class);

    private final SimpMessagingTemplate messagingTemplate;

    public OrderChatBroadcastListener(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderChatMessageSent(OrderChatMessageSentEvent event) {
        if (messagingTemplate == null || event == null || event.message() == null) {
            return;
        }
        try {
            messagingTemplate.convertAndSend("/topic/orders/" + event.orderId() + "/chat", event.message());
            if (event.requesterId() != null) {
                messagingTemplate.convertAndSendToUser(event.requesterId().toString(), "/queue/chat", event.message());
            }
            if (event.runnerId() != null && !event.runnerId().equals(event.requesterId())) {
                messagingTemplate.convertAndSendToUser(event.runnerId().toString(), "/queue/chat", event.message());
            }
        } catch (RuntimeException ex) {
            // Message is already committed in PostgreSQL; never fail the caller with 500 on broker hiccup.
            log.warn("Failed to broadcast order chat message {} for order {}: {}",
                    event.message().id(), event.orderId(), ex.getMessage());
        }
    }
}
