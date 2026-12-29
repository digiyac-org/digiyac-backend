package com.digiyac.core.comms.dto;

import com.digiyac.core.delivery.OrderStatus;

import java.util.List;
import java.util.UUID;

public record OrderChatThreadResponse(
        UUID orderId,
        String trackingCode,
        OrderStatus orderStatus,
        boolean canSend,
        List<OrderChatMessageResponse> messages
) {
}
