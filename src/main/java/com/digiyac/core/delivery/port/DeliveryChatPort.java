package com.digiyac.core.delivery.port;

import java.util.Optional;
import java.util.UUID;

/**
 * Cross-module read port exposed by {@code delivery} so {@code comms} can authorize in-order chat participants.
 */
public interface DeliveryChatPort {

    Optional<DeliveryChatOrderView> findOrderForChat(UUID orderId);

    Optional<DeliveryChatOrderView> findOrderForChatByTrackingCode(String trackingCode);
}
