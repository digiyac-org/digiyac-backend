package com.digiyac.core.delivery.event;

import java.util.UUID;

/**
 * Published after an assigned courier releases an ON_DEMAND delivery before arriving at pickup
 * so dispatch atomically clears stale offers, excludes the releasing courier from immediate
 * re-offers, and broadcasts a fresh wave only after the database transaction commits.
 */
public record OrderReleasedByRunnerEvent(
        UUID orderId,
        UUID runnerId,
        OrderReadyForDispatchEvent dispatchEvent
) {
}
