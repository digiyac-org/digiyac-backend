package com.digiyac.core.delivery.event;

import java.util.UUID;

public record OrderCancelledEvent(UUID orderId) {
}
