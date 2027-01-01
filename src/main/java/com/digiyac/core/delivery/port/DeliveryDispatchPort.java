package com.digiyac.core.delivery.port;

import java.util.List;
import java.util.UUID;

/**
 * Cross-module read port exposed by {@code delivery} so {@code dispatch} can recover open orders
 * and stream live courier GPS telemetry to active {@code ON_DEMAND} deliveries.
 */
public interface DeliveryDispatchPort {

    List<OpenDispatchOrderView> findSearchingOrdersByUniversity(UUID universityId);

    List<OpenDispatchOrderView> findAllSearchingOrders();

    default List<ActiveRunnerOrderView> findActiveOrdersForRunner(UUID runnerId) {
        return List.of();
    }
}
