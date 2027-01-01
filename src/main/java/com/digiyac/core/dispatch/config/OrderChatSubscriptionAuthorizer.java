package com.digiyac.core.dispatch.config;

import com.digiyac.core.identity.UserRole;

import java.util.UUID;

/**
 * Optional authorization hook for STOMP order-scoped chat and live tracking topic subscriptions.
 */
@FunctionalInterface
public interface OrderChatSubscriptionAuthorizer {

    boolean canAccessOrderChat(UUID userId, UserRole role, UUID orderId);

    default boolean canAccessOrderTracking(UUID userId, UserRole role, UUID orderId) {
        return canAccessOrderChat(userId, role, orderId);
    }
}
