package com.digiyac.core.comms.dto;

import com.digiyac.core.comms.ChatParticipantRole;
import com.digiyac.core.comms.entity.OrderChatMessageEntity;

import java.time.Instant;
import java.util.UUID;

public record OrderChatMessageResponse(
        UUID id,
        UUID orderId,
        String trackingCode,
        UUID senderId,
        String senderName,
        ChatParticipantRole senderRole,
        String body,
        Instant createdAt
) {
    public static OrderChatMessageResponse from(OrderChatMessageEntity entity, String trackingCode) {
        return new OrderChatMessageResponse(
                entity.getId(),
                entity.getOrderId(),
                trackingCode,
                entity.getSenderId(),
                entity.getSenderName(),
                entity.getSenderRole(),
                entity.getBody(),
                entity.getCreatedAt()
        );
    }
}
