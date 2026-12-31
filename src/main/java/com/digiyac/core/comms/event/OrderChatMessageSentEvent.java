package com.digiyac.core.comms.event;

import com.digiyac.core.comms.dto.OrderChatMessageResponse;

import java.util.UUID;

/**
 * Domain event published inside {@code OrderChatService#sendMessage} so WebSocket
 * broadcasts occur strictly after the database transaction commits.
 */
public record OrderChatMessageSentEvent(
        UUID orderId,
        UUID requesterId,
        UUID runnerId,
        OrderChatMessageResponse message
) {
}
