package com.digiyac.core.delivery.port;

import java.util.List;
import java.util.UUID;

/**
 * Cross-module read port exposed by {@code delivery} so {@code dispatch} can recover and re-wave open orders.
 */
public interface DeliveryDispatchPort {

    List<OpenDispatchOrderView> findSearchingOrdersByUniversity(UUID universityId);

    List<OpenDispatchOrderView> findAllSearchingOrders();
}
