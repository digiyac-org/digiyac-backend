package com.digiyac.core.delivery;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.dto.CompleteDeliveryRequest;
import com.digiyac.core.delivery.dto.ConfirmPickupRequest;
import com.digiyac.core.delivery.dto.CreateDeliveryOrderRequest;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.dto.DisputeOrderRequest;
import com.digiyac.core.delivery.dto.GeoLocationRequest;
import com.digiyac.core.delivery.dto.OrderCreatedResponse;
import com.digiyac.core.delivery.dto.PublicTrackingResponse;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderCancelledEvent;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.delivery.event.OrderReleasedByRunnerEvent;
import com.digiyac.core.delivery.event.OrderTrackingStateChangedEvent;
import com.digiyac.core.delivery.port.ActiveRunnerOrderView;
import com.digiyac.core.delivery.port.DeliverySettlementPort;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.delivery.service.DefaultDeliveryPricingAdapter;
import com.digiyac.core.delivery.service.DeliveryService;
import com.digiyac.core.geo.CourierTelemetry;
import com.digiyac.core.geo.CourierTelemetryPort;
import com.digiyac.core.geo.NearbyRunner;
import com.digiyac.core.geo.RunnerPresencePort;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.RunnerEligibility;
import com.digiyac.core.identity.TransportMode;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeliveryServiceTest {

    private UUID campusId;
    private UUID senderId;
    private UUID runnerId;

    private Map<UUID, DeliveryOrderEntity> orders;
    private Set<UUID> failOnSaveAndFlushIds;
    private List<Object> publishedEvents;
    private List<UUID> settledOrderIds;
    private Set<UUID> lockedEscrowOrderIds;
    private List<UUID> refundedOrderIds;
    private Set<UUID> cashBlockedRunnerIds;
    private boolean runnerSuspended;
    private DeliveryOrderRepository orderRepository;
    private IdentityFacade identityFacade;
    private DeliverySettlementPort settlementPort;
    private DeliveryService deliveryService;

    @BeforeEach
    void setUp() {
        campusId = UUID.randomUUID();
        senderId = UUID.randomUUID();
        runnerId = UUID.randomUUID();

        orders = new HashMap<>();
        failOnSaveAndFlushIds = new HashSet<>();
        publishedEvents = new ArrayList<>();
        settledOrderIds = new ArrayList<>();
        lockedEscrowOrderIds = new HashSet<>();
        refundedOrderIds = new ArrayList<>();
        cashBlockedRunnerIds = new HashSet<>();
        runnerSuspended = false;

        orderRepository = (DeliveryOrderRepository) Proxy.newProxyInstance(
                DeliveryOrderRepository.class.getClassLoader(),
                new Class<?>[]{DeliveryOrderRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        DeliveryOrderEntity e = (DeliveryOrderEntity) args[0];
                        if (e.getId() == null) e.setIdForTest(UUID.randomUUID());
                        orders.put(e.getId(), e);
                        yield e;
                    }
                    case "saveAndFlush" -> {
                        DeliveryOrderEntity e = (DeliveryOrderEntity) args[0];
                        if (failOnSaveAndFlushIds.contains(e.getId())) {
                            throw new ObjectOptimisticLockingFailureException(DeliveryOrderEntity.class, e.getId());
                        }
                        if (e.getId() == null) e.setIdForTest(UUID.randomUUID());
                        orders.put(e.getId(), e);
                        yield e;
                    }
                    case "findById" -> Optional.ofNullable(orders.get((UUID) args[0]));
                    case "findByTrackingCode" -> orders.values().stream()
                            .filter(o -> o.getTrackingCode().equals(args[0]))
                            .findFirst();
                    case "findByRunnerIdAndStatusInOrderByCreatedAtDesc" -> {
                        UUID targetRunnerId = (UUID) args[0];
                        @SuppressWarnings("unchecked")
                        java.util.Collection<OrderStatus> statuses = (java.util.Collection<OrderStatus>) args[1];
                        yield orders.values().stream()
                                .filter(o -> targetRunnerId.equals(o.getRunnerId()) && statuses.contains(o.getStatus()))
                                .toList();
                    }
                    case "findByRunnerIdAndFulfillmentModeAndStatusInOrderByCreatedAtDesc" -> {
                        UUID targetRunnerId = (UUID) args[0];
                        FulfillmentMode mode = (FulfillmentMode) args[1];
                        @SuppressWarnings("unchecked")
                        java.util.Collection<OrderStatus> statuses = (java.util.Collection<OrderStatus>) args[2];
                        yield orders.values().stream()
                                .filter(o -> targetRunnerId.equals(o.getRunnerId())
                                        && o.getFulfillmentMode() == mode
                                        && statuses.contains(o.getStatus()))
                                .toList();
                    }
                    case "findByFulfillmentModeAndStatusAndUpdatedAtBefore" -> {
                        FulfillmentMode mode = (FulfillmentMode) args[0];
                        OrderStatus status = (OrderStatus) args[1];
                        Instant cutoff = (Instant) args[2];
                        yield orders.values().stream()
                                .filter(o -> o.getFulfillmentMode() == mode
                                        && o.getStatus() == status
                                        && o.getUpdatedAt().isBefore(cutoff))
                                .toList();
                    }
                    case "findByFulfillmentModeAndStatusAndCreatedAtBefore" -> {
                        FulfillmentMode mode = (FulfillmentMode) args[0];
                        OrderStatus status = (OrderStatus) args[1];
                        Instant cutoff = (Instant) args[2];
                        yield orders.values().stream()
                                .filter(o -> o.getFulfillmentMode() == mode
                                        && o.getStatus() == status
                                        && o.getCreatedAt().isBefore(cutoff))
                                .toList();
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        identityFacade = new IdentityFacade() {
            @Override
            public UserSummary requireActiveUser(UUID userId) {
                return new UserSummary(userId, campusId, "Customer", "+233240000000", "c@example.com", UserRole.CUSTOMER, AccountTier.STANDARD, false);
            }

            @Override
            public RunnerEligibility verifyEligibleRunner(UUID id, UUID uniId) {
                if (!id.equals(runnerId)) {
                    throw DomainException.forbidden("Runner KYC is not approved");
                }
                if (runnerSuspended) {
                    throw DomainException.forbidden("Runner account is suspended");
                }
                return new RunnerEligibility(id, uniId, 1, TransportMode.BICYCLE);
            }
        };

        settlementPort = new DeliverySettlementPort() {
            @Override
            public void settleCompletedOrder(UUID orderId, UUID rId, PaymentMode mode, Money fee, int bps) {
                settledOrderIds.add(orderId);
            }

            @Override
            public boolean refundEscrowIfLocked(UUID orderId, UUID requesterId, Money deliveryFee) {
                if (lockedEscrowOrderIds.remove(orderId)) {
                    refundedOrderIds.add(orderId);
                    return true;
                }
                return false;
            }

            @Override
            public boolean isEscrowLocked(UUID orderId) {
                return lockedEscrowOrderIds.contains(orderId);
            }

            @Override
            public boolean isCourierBlockedFromCashOrders(UUID rId, String currency) {
                return cashBlockedRunnerIds.contains(rId);
            }
        };

        deliveryService = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add
        );
    }

    @Test
    void fullEscrowDeliveryLifecycleMatchesRunnerBeforeTakingEscrowAndCompletesWithGeofenceAndOtp() {
        OrderCreatedResponse created = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Engineering Block B", "Moremi Hall Gate",
                6.5179, 3.3967, 6.5194, 3.3988,
                "Ada (Friend)", "+2348012345678", "Hostel keys & notes",
                PaymentMode.ESCROW, true
        ));

        UUID orderId = created.order().id();
        assertThat(created.order().status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(created.order().fulfillmentMode()).isEqualTo(FulfillmentMode.ON_DEMAND);
        assertThat(created.pickupCode()).matches("\\d{4}");
        assertThat(created.deliveryOtp()).matches("\\d{4}");
        assertThat(publishedEvents).hasSize(1).first().isInstanceOf(OrderReadyForDispatchEvent.class);
        publishedEvents.clear();

        // Courier accepts first -> moves to AWAITING_PAYMENT with runnerId matched, visible in courier active list
        DeliveryOrderResponse matched = deliveryService.acceptOrder(orderId, runnerId);
        assertThat(matched.status()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(matched.runnerId()).isEqualTo(runnerId);
        assertThat(deliveryService.myActiveRunnerOrders(runnerId))
                .extracting(DeliveryOrderResponse::id)
                .containsExactly(orderId);

        // Courier cannot arrive at pickup before sender confirms escrow payment
        assertThatThrownBy(() -> deliveryService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(6.51795, 3.39675)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT))
                .hasMessageContaining("ASSIGNED");

        // Sender confirms escrow payment -> moves to ASSIGNED and unlocks pickup
        DeliveryOrderResponse assigned = deliveryService.confirmEscrowPayment(orderId);
        lockedEscrowOrderIds.add(orderId);
        assertThat(assigned.status()).isEqualTo(OrderStatus.ASSIGNED);
        assertThat(assigned.runnerId()).isEqualTo(runnerId);

        assertThatThrownBy(() -> deliveryService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(6.5194, 3.3988)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("50m");

        DeliveryOrderResponse arrivedPickup = deliveryService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(6.51795, 3.39675));
        assertThat(arrivedPickup.status()).isEqualTo(OrderStatus.ARRIVED_PICKUP);

        DeliveryOrderResponse inTransit = deliveryService.confirmPickup(
                orderId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac/photo.jpg", created.pickupCode()));
        assertThat(inTransit.status()).isEqualTo(OrderStatus.IN_TRANSIT);

        DeliveryOrderResponse atDropoff = deliveryService.arriveAtDropoff(
                orderId, runnerId, new GeoLocationRequest(6.51942, 3.39882));
        assertThat(atDropoff.arrivedDropoffAt()).isNotNull();

        DeliveryOrderResponse delivered = deliveryService.completeDelivery(
                orderId, runnerId, new CompleteDeliveryRequest(created.deliveryOtp()));
        assertThat(delivered.status()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(settledOrderIds).containsExactly(orderId);
    }

    @Test
    void payOnDeliveryStartsSearchingImmediatelyAndLocksOtpAfterFiveWrongAttempts() {
        OrderCreatedResponse created = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel C",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Tunde (Friend)", "+2348099", "Lunch pack",
                PaymentMode.PAY_ON_DELIVERY, true
        ));

        UUID orderId = created.order().id();
        assertThat(created.order().status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);

        assertThatThrownBy(() -> deliveryService.acceptOrder(orderId, senderId))
                .isInstanceOf(DomainException.class);

        deliveryService.acceptOrder(orderId, runnerId);
        deliveryService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(6.5179, 3.3967));
        deliveryService.confirmPickup(orderId, runnerId, new ConfirmPickupRequest("https://cdn/p.jpg", created.pickupCode()));

        String wrongOtp = created.deliveryOtp().equals("0000") ? "9999" : "0000";
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> deliveryService.completeDelivery(orderId, runnerId, new CompleteDeliveryRequest(wrongOtp)))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        assertThatThrownBy(() -> deliveryService.completeDelivery(orderId, runnerId, new CompleteDeliveryRequest(created.deliveryOtp())))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("locked");
        assertThat(settledOrderIds).isEmpty();
    }

    @Test
    void payEscrowAsRequesterRequiresCourierMatchFirstAndTransitionsToAssigned() {
        DeliveryService sandboxService = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.systemUTC()
        );
        OrderCreatedResponse created = sandboxService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel A",
                6.5179, 3.3967, 6.5194, 3.3988,
                "Kofi", "+233241111111", "Textbooks",
                PaymentMode.ESCROW, true
        ));
        UUID orderId = created.order().id();
        assertThat(created.order().status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);

        // Cannot pay escrow before a courier accepts
        assertThatThrownBy(() -> sandboxService.payEscrowAsRequester(orderId, senderId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT))
                .hasMessageContaining("after a courier accepts");

        sandboxService.acceptOrder(orderId, runnerId);
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        publishedEvents.clear();

        DeliveryOrderResponse paid = sandboxService.payEscrowAsRequester(orderId, senderId);
        assertThat(paid.status()).isEqualTo(OrderStatus.ASSIGNED);
        assertThat(paid.runnerId()).isEqualTo(runnerId);
        assertThat(publishedEvents).anyMatch(OrderAssignedEvent.class::isInstance);
        assertThat(publishedEvents).anyMatch(OrderTrackingStateChangedEvent.class::isInstance);
    }

    @Test
    void payEscrowAsRequesterRejectsDifferentUserDisabledSandboxOrNonOnDemandOrder() {
        DeliveryService sandboxService = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.systemUTC()
        );
        OrderCreatedResponse created = sandboxService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel A",
                6.5179, 3.3967, 6.5194, 3.3988,
                "Kofi", "+233241111111", "Textbooks",
                PaymentMode.ESCROW, true
        ));
        UUID orderId = created.order().id();
        sandboxService.acceptOrder(orderId, runnerId);
        publishedEvents.clear();
        UUID otherUserId = UUID.randomUUID();

        assertThatThrownBy(() -> sandboxService.payEscrowAsRequester(orderId, otherUserId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN))
                .hasMessageContaining("requester");
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(publishedEvents).isEmpty();

        // 6-arg constructor must fail closed with sandboxCheckoutEnabled = false
        assertThatThrownBy(() -> deliveryService.payEscrowAsRequester(orderId, senderId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN))
                .hasMessageContaining("disabled");
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(publishedEvents).isEmpty();

        orders.get(orderId).attachCorridorTrip(UUID.randomUUID(), ParcelSize.SMALL_BOX, runnerId);
        // Unpaid corridor drafts stay hidden from courier active list until paid
        assertThat(deliveryService.myActiveRunnerOrders(runnerId)).isEmpty();
        assertThatThrownBy(() -> sandboxService.payEscrowAsRequester(orderId, senderId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT))
                .hasMessageContaining("on-demand");
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(publishedEvents).isEmpty();
    }

    @Test
    void expireStaleOrdersUsesUpdatedAtForMatchedEscrowOrdersSoFullPaymentWindowApplies() {
        OrderCreatedResponse escrowOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel D",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Esi", "+233244444444", "Charger",
                PaymentMode.ESCROW, true
        ));
        UUID orderId = escrowOrder.order().id();

        // Simulate order created at T=0 (12 minutes ago) and matched by courier at T=12m (now)
        Instant t12 = Instant.now();
        orders.get(orderId).setCreatedAtForTest(t12.minusSeconds(12 * 60L));
        deliveryService.acceptOrder(orderId, runnerId);
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        publishedEvents.clear();

        // At T=37m (25 minutes after match < 30m payment timeout, even though 37m after creation): must NOT expire
        DeliveryService atT37 = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.fixed(t12.plusSeconds(25 * 60L), ZoneOffset.UTC)
        );
        assertThat(atT37.expireStaleOrders()).isZero();
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(publishedEvents).isEmpty();

        // At T=45m (33 minutes after match > 30m payment timeout): must expire and emit terminal tracking clear
        DeliveryService atT45 = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.fixed(t12.plusSeconds(33 * 60L), ZoneOffset.UTC)
        );
        assertThat(atT45.expireStaleOrders()).isEqualTo(1);
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(publishedEvents).contains(new OrderCancelledEvent(orderId));
        assertThat(publishedEvents).anyMatch(e -> e instanceof OrderTrackingStateChangedEvent ev
                && ev.orderId().equals(orderId) && ev.isTerminal());
    }

    @Test
    void expireStaleOrdersSkipsOptimisticLockingFailureWithoutRollingBackOtherStaleOrders() {
        OrderCreatedResponse firstOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel E",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Kwame", "+233245555555", "Books",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        OrderCreatedResponse secondOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel F",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Abena", "+233246666666", "Food",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        publishedEvents.clear();

        // Simulate concurrent runner acceptance causing optimistic lock failure on firstOrder
        failOnSaveAndFlushIds.add(firstOrder.order().id());

        DeliveryService fifteenMinutesLater = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.fixed(Instant.now().plusSeconds(15 * 60L), ZoneOffset.UTC)
        );

        int expiredCount = fifteenMinutesLater.expireStaleOrders();
        assertThat(expiredCount).isEqualTo(1);
        assertThat(orders.get(secondOrder.order().id()).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(publishedEvents).containsExactly(new OrderCancelledEvent(secondOrder.order().id()));
    }

    @Test
    void expireStaleOrdersCancelsStaleSearchingAndAwaitingPaymentOrdersAndLeavesRecentUntouched() {
        OrderCreatedResponse searchingOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel B",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Ama", "+233242222222", "Parcel 1",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        OrderCreatedResponse awaitingOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel C",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Yaw", "+233243333333", "Parcel 2",
                PaymentMode.ESCROW, true
        ));
        deliveryService.acceptOrder(awaitingOrder.order().id(), runnerId);
        publishedEvents.clear();

        // 2 minutes later: neither order is stale (timeouts are 10m search, 30m payment)
        DeliveryService twoMinutesLater = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.fixed(Instant.now().plusSeconds(120), ZoneOffset.UTC)
        );
        assertThat(twoMinutesLater.expireStaleOrders()).isZero();
        assertThat(orders.get(searchingOrder.order().id()).getStatus()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(orders.get(awaitingOrder.order().id()).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(publishedEvents).isEmpty();

        // 15 minutes later: SEARCHING_RUNNER (>10m) expires, AWAITING_PAYMENT (<30m) remains untouched
        DeliveryService fifteenMinutesLater = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.fixed(Instant.now().plusSeconds(15 * 60), ZoneOffset.UTC)
        );
        assertThat(fifteenMinutesLater.expireStaleOrders()).isEqualTo(1);
        assertThat(orders.get(searchingOrder.order().id()).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orders.get(awaitingOrder.order().id()).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(publishedEvents).containsExactly(new OrderCancelledEvent(searchingOrder.order().id()));

        // 35 minutes later: AWAITING_PAYMENT (>30m) expires as well
        publishedEvents.clear();
        DeliveryService thirtyFiveMinutesLater = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.fixed(Instant.now().plusSeconds(35 * 60), ZoneOffset.UTC)
        );
        assertThat(thirtyFiveMinutesLater.expireStaleOrders()).isEqualTo(1);
        assertThat(orders.get(awaitingOrder.order().id()).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(publishedEvents).hasSize(2);
        assertThat(publishedEvents).contains(new OrderCancelledEvent(awaitingOrder.order().id()));
        assertThat(publishedEvents).anyMatch(e -> e instanceof OrderTrackingStateChangedEvent ev
                && ev.orderId().equals(awaitingOrder.order().id()) && ev.isTerminal());
    }

    @Test
    void corridorTripEscrowConfirmationTransitionsToAssignedWithoutDispatchBroadcastAndBlocksLocalAccept() {
        OrderCreatedResponse created = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "KNUST Gate", "UG Legon",
                6.6745, -1.5716, 5.6506, -0.1962,
                "Kwesi", "+233247777777", "Inter-city parcel",
                PaymentMode.ESCROW, true
        ));
        UUID orderId = created.order().id();
        UUID travelerId = UUID.randomUUID();
        orders.get(orderId).attachCorridorTrip(UUID.randomUUID(), ParcelSize.SMALL_BOX, travelerId);
        publishedEvents.clear();

        DeliveryOrderResponse confirmed = deliveryService.confirmEscrowPayment(orderId);
        assertThat(confirmed.status()).isEqualTo(OrderStatus.ASSIGNED);
        assertThat(confirmed.runnerId()).isEqualTo(travelerId);
        assertThat(publishedEvents).isEmpty();

        assertThatThrownBy(() -> deliveryService.acceptOrder(orderId, runnerId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT))
                .hasMessageContaining("Corridor trip");
    }

    @Test
    void acceptOrderBlocksCashBlockedCourierForCashDeliveryOnlyAndEnforcesPickupPinLockoutAndDropoffArrival() {
        OrderCreatedResponse cashOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel C",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Kojo", "+233249990001", "Lunch",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        cashBlockedRunnerIds.add(runnerId);

        assertThatThrownBy(() -> deliveryService.acceptOrder(cashOrder.order().id(), runnerId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN))
                .hasMessageContaining("Cash deliveries are locked");

        OrderCreatedResponse escrowOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel Z",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Abena", "+233249990002", "Notes",
                PaymentMode.ESCROW, true
        ));
        UUID orderId = escrowOrder.order().id();
        deliveryService.acceptOrder(orderId, runnerId);
        deliveryService.confirmEscrowPayment(orderId);
        deliveryService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(6.5179, 3.3967));

        assertThatThrownBy(() -> deliveryService.confirmPickup(
                orderId, runnerId, new ConfirmPickupRequest("javascript:alert(1)", escrowOrder.pickupCode())))
                .isInstanceOf(IllegalArgumentException.class);

        String wrongPickupPin = escrowOrder.pickupCode().equals("0000") ? "9999" : "0000";
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> deliveryService.confirmPickup(
                    orderId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac.gh/p.jpg", wrongPickupPin)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> deliveryService.confirmPickup(
                orderId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac.gh/p.jpg", escrowOrder.pickupCode())))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("locked");

        // Fresh order proves completeDelivery requires arriveAtDropoff and blocks suspended runners
        OrderCreatedResponse fresh = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel Y",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Abena", "+233249990003", "Book",
                PaymentMode.ESCROW, true
        ));
        UUID freshId = fresh.order().id();
        deliveryService.acceptOrder(freshId, runnerId);
        deliveryService.confirmEscrowPayment(freshId);
        deliveryService.arriveAtPickup(freshId, runnerId, new GeoLocationRequest(6.5179, 3.3967));
        deliveryService.confirmPickup(freshId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac.gh/p.jpg", fresh.pickupCode()));

        assertThatThrownBy(() -> deliveryService.completeDelivery(
                freshId, runnerId, new CompleteDeliveryRequest(fresh.deliveryOtp())))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("drop-off");

        runnerSuspended = true;
        assertThatThrownBy(() -> deliveryService.arriveAtDropoff(
                freshId, runnerId, new GeoLocationRequest(6.5180, 3.3968)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("suspended");
    }

    @Test
    void cancelAndExpireRefundLockedEscrowWhenCourierReleasedAfterFunding() {
        OrderCreatedResponse lockedCancel = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel 1",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Ama", "+233241110001", "Parcel A",
                PaymentMode.ESCROW, true
        ));
        UUID cancelId = lockedCancel.order().id();
        deliveryService.acceptOrder(cancelId, runnerId);
        deliveryService.confirmEscrowPayment(cancelId);
        lockedEscrowOrderIds.add(cancelId);
        // Courier releases after escrow funded -> order returns to SEARCHING_RUNNER with escrow locked
        deliveryService.releaseOrder(cancelId, runnerId);

        DeliveryOrderResponse cancelled = deliveryService.cancelOrder(
                cancelId, new AuthenticatedUser(senderId, UserRole.CUSTOMER, campusId, "+233240000000"));
        assertThat(cancelled.status()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(refundedOrderIds).contains(cancelId);

        OrderCreatedResponse lockedExpire = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel 2",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Yaw", "+233241110002", "Parcel B",
                PaymentMode.ESCROW, true
        ));
        UUID expireId = lockedExpire.order().id();
        deliveryService.acceptOrder(expireId, runnerId);
        deliveryService.confirmEscrowPayment(expireId);
        lockedEscrowOrderIds.add(expireId);
        deliveryService.releaseOrder(expireId, runnerId);

        DeliveryService later = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                false,
                10L,
                30L,
                Clock.fixed(Instant.now().plusSeconds(15 * 60L), ZoneOffset.UTC)
        );
        assertThat(later.expireStaleOrders()).isEqualTo(1);
        assertThat(orders.get(expireId).getStatus()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(refundedOrderIds).contains(expireId);
    }

    @Test
    void createOrderRequiresAndPersistsProhibitedItemsAttestation() {
        assertThatThrownBy(() -> deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel A",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Ama", "+233241110009", "Unconfirmed parcel",
                PaymentMode.ESCROW,
                false
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("prohibited items");
        assertThat(orders).isEmpty();

        OrderCreatedResponse created = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel A",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Ama", "+233241110009", "Confirmed books",
                PaymentMode.ESCROW,
                true
        ));
        assertThat(created.order().prohibitedItemsConfirmed()).isTrue();
        assertThat(created.order().prohibitedItemsConfirmedAt()).isNotNull();
        assertThat(orders.get(created.order().id()).getProhibitedItemsConfirmedBy()).isEqualTo(senderId);
    }

    @Test
    void trackByCodeExposesLiveCourierOnlyForActiveOnlineOnDemandAndStripsTerminalStaleOrCorridor() {
        Instant now = Instant.parse("2026-12-31T14:00:00Z");
        Map<UUID, CourierTelemetry> telemetryStore = new HashMap<>();
        Set<UUID> onlineRunners = new HashSet<>(Set.of(runnerId));
        CourierTelemetryPort telemetryPort = new CourierTelemetryPort() {
            @Override
            public void recordTelemetry(UUID rId, CourierTelemetry telemetry) {
                telemetryStore.put(rId, telemetry);
            }

            @Override
            public Optional<CourierTelemetry> findLatestTelemetry(UUID rId) {
                return Optional.ofNullable(telemetryStore.get(rId));
            }

            @Override
            public void clearTelemetry(UUID rId) {
                telemetryStore.remove(rId);
            }
        };
        RunnerPresencePort presencePort = new RunnerPresencePort() {
            @Override public void markOnline(UUID u, UUID r, double lat, double lng) { onlineRunners.add(r); }
            @Override public void markOffline(UUID u, UUID r) { onlineRunners.remove(r); }
            @Override public boolean isOnline(UUID r) { return onlineRunners.contains(r); }
            @Override public List<NearbyRunner> findNearbyOnlineRunners(UUID u, double lat, double lng, double rad, int lim) { return List.of(); }
        };

        DeliveryService trackedService = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                telemetryPort,
                presencePort,
                90L,
                Clock.fixed(now, ZoneOffset.UTC)
        );

        telemetryStore.put(runnerId, new CourierTelemetry(4.9085, -1.7565, 135.0, 6.5, "BIKE", now));

        OrderCreatedResponse created = trackedService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "TTU Main Gate", "Market Circle",
                4.9091, -1.7564, 4.9001, -1.7660,
                "Ama", "+233241119999", "Laptop bag",
                PaymentMode.ESCROW, true
        ));
        UUID orderId = created.order().id();
        String code = created.order().trackingCode();

        // SEARCHING_RUNNER & AWAITING_PAYMENT must never leak courier coordinates before escrow is funded
        assertThat(trackedService.trackByCode(code).liveCourier()).isNull();
        trackedService.acceptOrder(orderId, runnerId);
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(trackedService.trackByCode(code).liveCourier()).isNull();

        // confirmEscrowPayment -> ASSIGNED -> TO_PICKUP + emits OrderTrackingStateChangedEvent
        trackedService.confirmEscrowPayment(orderId);
        lockedEscrowOrderIds.add(orderId);
        PublicTrackingResponse assignedTrack = trackedService.trackByCode(code);
        assertThat(assignedTrack.liveCourier()).isNotNull();
        assertThat(assignedTrack.liveCourier().leg()).isEqualTo("TO_PICKUP");
        assertThat(assignedTrack.liveCourier().lat()).isEqualTo(4.9085);
        assertThat(assignedTrack.liveCourier().headingDegrees()).isEqualTo(135.0);
        assertThat(publishedEvents).anyMatch(e -> e instanceof OrderTrackingStateChangedEvent ev
                && ev.orderId().equals(orderId) && ev.status() == OrderStatus.ASSIGNED);

        List<ActiveRunnerOrderView> activeForRunner = trackedService.findActiveOrdersForRunner(runnerId);
        assertThat(activeForRunner).hasSize(1);
        assertThat(activeForRunner.getFirst().orderId()).isEqualTo(orderId);

        // Offline courier or stale telemetry (> 90s) returns liveCourier = null
        onlineRunners.remove(runnerId);
        assertThat(trackedService.trackByCode(code).liveCourier()).isNull();
        onlineRunners.add(runnerId);
        telemetryStore.put(runnerId, new CourierTelemetry(4.9085, -1.7565, 135.0, 6.5, "BIKE", now.minusSeconds(95)));
        assertThat(trackedService.trackByCode(code).liveCourier()).isNull();
        telemetryStore.put(runnerId, new CourierTelemetry(4.9085, -1.7565, 135.0, 6.5, "BIKE", now));

        // ARRIVED_PICKUP -> AT_PICKUP
        trackedService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(4.9091, -1.7564));
        assertThat(trackedService.trackByCode(code).liveCourier().leg()).isEqualTo("AT_PICKUP");

        // IN_TRANSIT -> TO_DROPOFF
        trackedService.confirmPickup(orderId, runnerId,
                new ConfirmPickupRequest("https://cdn.digiyac.gh/p.jpg", created.pickupCode()));
        assertThat(trackedService.trackByCode(code).liveCourier().leg()).isEqualTo("TO_DROPOFF");
        assertThat(trackedService.trackByCode(code).liveCourier().etaMinutes()).isPositive();

        // Arrived at dropoff (courier positioned near dropoff) -> AT_DROPOFF with 0 min ETA
        telemetryStore.put(runnerId, new CourierTelemetry(4.90015, -1.76605, 135.0, 0.2, "BIKE", now));
        trackedService.arriveAtDropoff(orderId, runnerId, new GeoLocationRequest(4.9001, -1.7660));
        PublicTrackingResponse arrivedDropoffTrack = trackedService.trackByCode(code);
        assertThat(arrivedDropoffTrack.liveCourier().leg()).isEqualTo("AT_DROPOFF");
        assertThat(arrivedDropoffTrack.liveCourier().etaMinutes()).isZero();

        // DELIVERED -> liveCourier MUST be strictly null even though courier telemetry is still in Redis!
        trackedService.completeDelivery(orderId, runnerId, new CompleteDeliveryRequest(created.deliveryOtp()));
        assertThat(telemetryStore).containsKey(runnerId);
        assertThat(trackedService.trackByCode(code).liveCourier()).isNull();
        assertThat(trackedService.findActiveOrdersForRunner(runnerId)).isEmpty();
        assertThat(publishedEvents).anyMatch(e -> e instanceof OrderTrackingStateChangedEvent ev
                && ev.orderId().equals(orderId) && ev.status() == OrderStatus.DELIVERED && ev.isTerminal());

        // DISPUTED order strictly strips liveCourier
        OrderCreatedResponse disputed = trackedService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "TTU Main Gate", "Market Circle",
                4.9091, -1.7564, 4.9001, -1.7660,
                "Esi", "+233241118888", "Parcel",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        trackedService.acceptOrder(disputed.order().id(), runnerId);
        trackedService.arriveAtPickup(disputed.order().id(), runnerId, new GeoLocationRequest(4.9091, -1.7564));
        trackedService.confirmPickup(disputed.order().id(), runnerId,
                new ConfirmPickupRequest("https://cdn.digiyac.gh/p2.jpg", disputed.pickupCode()));
        assertThat(trackedService.trackByCode(disputed.order().trackingCode()).liveCourier()).isNotNull();
        trackedService.disputeOrder(
                disputed.order().id(),
                new AuthenticatedUser(senderId, UserRole.CUSTOMER, campusId, "+233240000000"),
                new DisputeOrderRequest("Damaged box")
        );
        assertThat(trackedService.trackByCode(disputed.order().trackingCode()).liveCourier()).isNull();

        // CANCELLED / REFUNDED orders strictly return liveCourier = null
        OrderCreatedResponse cancelled = trackedService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "TTU Main Gate", "Market Circle",
                4.9091, -1.7564, 4.9001, -1.7660,
                "Kojo", "+233241117777", "Charger",
                PaymentMode.ESCROW, true
        ));
        trackedService.acceptOrder(cancelled.order().id(), runnerId);
        trackedService.confirmEscrowPayment(cancelled.order().id());
        lockedEscrowOrderIds.add(cancelled.order().id());
        trackedService.releaseOrder(cancelled.order().id(), runnerId);
        DeliveryOrderResponse refunded = trackedService.cancelOrder(
                cancelled.order().id(),
                new AuthenticatedUser(senderId, UserRole.CUSTOMER, campusId, "+233240000000")
        );
        assertThat(refunded.status()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(trackedService.trackByCode(cancelled.order().trackingCode()).liveCourier()).isNull();

        OrderCreatedResponse plainCancelled = trackedService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "TTU Main Gate", "Market Circle",
                4.9091, -1.7564, 4.9001, -1.7660,
                "Kojo", "+233241117778", "Notebook",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        DeliveryOrderResponse cancelledResp = trackedService.cancelOrder(
                plainCancelled.order().id(),
                new AuthenticatedUser(senderId, UserRole.CUSTOMER, campusId, "+233240000000")
        );
        assertThat(cancelledResp.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(trackedService.trackByCode(plainCancelled.order().trackingCode()).liveCourier()).isNull();

        // CORRIDOR_TRIP order NEVER leaks traveler GPS via REST or findActiveOrdersForRunner
        OrderCreatedResponse corridor = trackedService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Takoradi", "Accra",
                4.9091, -1.7564, 4.9091, -1.7564,
                "Yaw", "+233241116666", "Inter-city bag",
                PaymentMode.ESCROW, true
        ));
        orders.get(corridor.order().id()).attachCorridorTrip(UUID.randomUUID(), ParcelSize.SMALL_BOX, runnerId);
        trackedService.confirmEscrowPayment(corridor.order().id());
        assertThat(orders.get(corridor.order().id()).getStatus()).isEqualTo(OrderStatus.ASSIGNED);
        assertThat(trackedService.trackByCode(corridor.order().trackingCode()).liveCourier()).isNull();
        assertThat(trackedService.findActiveOrdersForRunner(runnerId)).isEmpty();
    }

    @Test
    void expireStaleOrdersExpiresAbandonedPrePickupOnDemandOrdersAndProtectsFreshInTransitAndCorridor() {
        OrderCreatedResponse staleAssignedCash = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel A",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Ama", "+233241112201", "Lunch",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        deliveryService.acceptOrder(staleAssignedCash.order().id(), runnerId);

        OrderCreatedResponse staleAssignedEscrow = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel B",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Kojo", "+233241112202", "Books",
                PaymentMode.ESCROW, true
        ));
        UUID assignedEscrowId = staleAssignedEscrow.order().id();
        deliveryService.acceptOrder(assignedEscrowId, runnerId);
        deliveryService.confirmEscrowPayment(assignedEscrowId);
        lockedEscrowOrderIds.add(assignedEscrowId);

        OrderCreatedResponse staleArrivedEscrow = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel C",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Esi", "+233241112203", "Charger",
                PaymentMode.ESCROW, true
        ));
        UUID arrivedEscrowId = staleArrivedEscrow.order().id();
        deliveryService.acceptOrder(arrivedEscrowId, runnerId);
        deliveryService.confirmEscrowPayment(arrivedEscrowId);
        lockedEscrowOrderIds.add(arrivedEscrowId);
        deliveryService.arriveAtPickup(arrivedEscrowId, runnerId, new GeoLocationRequest(6.5179, 3.3967));

        OrderCreatedResponse inTransitEscrow = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel D",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Yaw", "+233241112204", "Parcel in transit",
                PaymentMode.ESCROW, true
        ));
        UUID inTransitId = inTransitEscrow.order().id();
        deliveryService.acceptOrder(inTransitId, runnerId);
        deliveryService.confirmEscrowPayment(inTransitId);
        lockedEscrowOrderIds.add(inTransitId);
        deliveryService.arriveAtPickup(inTransitId, runnerId, new GeoLocationRequest(6.5179, 3.3967));
        deliveryService.confirmPickup(
                inTransitId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac.gh/p.jpg", inTransitEscrow.pickupCode()));

        OrderCreatedResponse corridorAssigned = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Takoradi", "Accra",
                4.9091, -1.7564, 5.6037, -0.1870,
                "Abena", "+233241112205", "Inter-city bag",
                PaymentMode.ESCROW, true
        ));
        UUID corridorId = corridorAssigned.order().id();
        orders.get(corridorId).attachCorridorTrip(UUID.randomUUID(), ParcelSize.SMALL_BOX, runnerId);
        deliveryService.confirmEscrowPayment(corridorId);
        lockedEscrowOrderIds.add(corridorId);

        // Pre-pickup ESCROW order whose escrow is not locked stays CANCELLED (not REFUNDED)
        OrderCreatedResponse unlockedEscrowAssigned = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel E",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Kofi", "+233241112206", "Folder",
                PaymentMode.ESCROW, true
        ));
        UUID unlockedEscrowId = unlockedEscrowAssigned.order().id();
        deliveryService.acceptOrder(unlockedEscrowId, runnerId);
        deliveryService.confirmEscrowPayment(unlockedEscrowId);

        // Optimistic-lock contention during pre-pickup expiry skips safely without publishing events
        OrderCreatedResponse contendingAssigned = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel F",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Ekow", "+233241112207", "Keys",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        UUID contendingId = contendingAssigned.order().id();
        deliveryService.acceptOrder(contendingId, runnerId);
        failOnSaveAndFlushIds.add(contendingId);

        // DELIVERED and DISPUTED orders must never expire
        OrderCreatedResponse deliveredOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel G",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Mansa", "+233241112208", "Delivered parcel",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        UUID deliveredId = deliveredOrder.order().id();
        deliveryService.acceptOrder(deliveredId, runnerId);
        deliveryService.arriveAtPickup(deliveredId, runnerId, new GeoLocationRequest(6.5179, 3.3967));
        deliveryService.confirmPickup(
                deliveredId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac.gh/p.jpg", deliveredOrder.pickupCode()));
        deliveryService.arriveAtDropoff(deliveredId, runnerId, new GeoLocationRequest(6.5180, 3.3968));
        deliveryService.completeDelivery(deliveredId, runnerId, new CompleteDeliveryRequest(deliveredOrder.deliveryOtp()));

        OrderCreatedResponse disputedOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library", "Hostel H",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Nana", "+233241112209", "Disputed parcel",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        UUID disputedId = disputedOrder.order().id();
        deliveryService.acceptOrder(disputedId, runnerId);
        deliveryService.arriveAtPickup(disputedId, runnerId, new GeoLocationRequest(6.5179, 3.3967));
        deliveryService.confirmPickup(
                disputedId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac.gh/p.jpg", disputedOrder.pickupCode()));
        deliveryService.disputeOrder(
                disputedId,
                new AuthenticatedUser(senderId, UserRole.CUSTOMER, campusId, "+233240000000"),
                new DisputeOrderRequest("Missing item")
        );

        publishedEvents.clear();

        // 45 minutes later (< 60m pickup timeout): nothing expires
        DeliveryService fortyFiveMinutesLater = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                false,
                10L,
                30L,
                60L,
                Clock.fixed(Instant.now().plusSeconds(45 * 60L), ZoneOffset.UTC)
        );
        assertThat(fortyFiveMinutesLater.expireStaleOrders()).isZero();
        assertThat(publishedEvents).isEmpty();

        // 65 minutes later (> 60m pickup timeout): only non-contending ON_DEMAND ASSIGNED & ARRIVED_PICKUP expire
        DeliveryService sixtyFiveMinutesLater = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                false,
                10L,
                30L,
                60L,
                Clock.fixed(Instant.now().plusSeconds(65 * 60L), ZoneOffset.UTC)
        );
        assertThat(sixtyFiveMinutesLater.expireStaleOrders()).isEqualTo(4);

        assertThat(orders.get(staleAssignedCash.order().id()).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orders.get(staleAssignedCash.order().id()).getRunnerId()).isEqualTo(runnerId);
        assertThat(orders.get(assignedEscrowId).getStatus()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(orders.get(arrivedEscrowId).getStatus()).isEqualTo(OrderStatus.REFUNDED);
        assertThat(orders.get(unlockedEscrowId).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(refundedOrderIds).containsExactlyInAnyOrder(assignedEscrowId, arrivedEscrowId);

        // IN_TRANSIT, CORRIDOR_TRIP, DELIVERED, and DISPUTED orders must never auto-expire
        assertThat(orders.get(inTransitId).getStatus()).isEqualTo(OrderStatus.IN_TRANSIT);
        assertThat(orders.get(corridorId).getStatus()).isEqualTo(OrderStatus.ASSIGNED);
        assertThat(orders.get(deliveredId).getStatus()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(orders.get(disputedId).getStatus()).isEqualTo(OrderStatus.DISPUTED);

        assertThat(publishedEvents).contains(
                new OrderCancelledEvent(staleAssignedCash.order().id()),
                new OrderCancelledEvent(assignedEscrowId),
                new OrderCancelledEvent(arrivedEscrowId),
                new OrderCancelledEvent(unlockedEscrowId)
        );
        assertThat(publishedEvents).doesNotContain(new OrderCancelledEvent(contendingId));
        assertThat(publishedEvents)
                .filteredOn(OrderTrackingStateChangedEvent.class::isInstance)
                .map(OrderTrackingStateChangedEvent.class::cast)
                .allMatch(OrderTrackingStateChangedEvent::isTerminal)
                .extracting(OrderTrackingStateChangedEvent::orderId)
                .containsExactlyInAnyOrder(
                        staleAssignedCash.order().id(), assignedEscrowId, arrivedEscrowId, unlockedEscrowId);
    }

    @Test
    void releaseOrderReturnsAssignedOnDemandOrderToDispatchWithoutRefundingEscrowAndEnforcesGuards() {
        OrderCreatedResponse created = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library Gate", "Main Gate",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Ama", "+233241113301", "Documents",
                PaymentMode.ESCROW, true
        ));
        UUID orderId = created.order().id();

        // SEARCHING_RUNNER (unassigned) rejects release with 403 (not assigned courier)
        assertThatThrownBy(() -> deliveryService.releaseOrder(orderId, runnerId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        // Courier accepts -> AWAITING_PAYMENT; courier can release even before sender pays escrow!
        DeliveryOrderResponse awaitingEscrow = deliveryService.acceptOrder(orderId, runnerId);
        assertThat(awaitingEscrow.status()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        DeliveryOrderResponse releasedUnpaid = deliveryService.releaseOrder(orderId, runnerId);
        assertThat(releasedUnpaid.status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(releasedUnpaid.runnerId()).isNull();

        // Courier accepts again & sender funds escrow -> ASSIGNED
        deliveryService.acceptOrder(orderId, runnerId);
        deliveryService.confirmEscrowPayment(orderId);
        lockedEscrowOrderIds.add(orderId);
        publishedEvents.clear();

        // Non-assigned runner cannot release someone else's order
        UUID otherRunner = UUID.randomUUID();
        assertThatThrownBy(() -> deliveryService.releaseOrder(orderId, otherRunner))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));

        // Suspended assigned runner is rejected with 403
        runnerSuspended = true;
        assertThatThrownBy(() -> deliveryService.releaseOrder(orderId, runnerId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.FORBIDDEN));
        runnerSuspended = false;

        // Optimistic-lock failure on saveAndFlush propagates before any event is published
        failOnSaveAndFlushIds.add(orderId);
        assertThatThrownBy(() -> deliveryService.releaseOrder(orderId, runnerId))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(publishedEvents).isEmpty();
        failOnSaveAndFlushIds.remove(orderId);
        // Restore entity state after simulated rollback on in-memory map
        orders.get(orderId).assignRunner(runnerId);

        // Assigned runner releases back to SEARCHING_RUNNER with refreshed updatedAt and escrow intact
        Instant releasedAt = Instant.now().plusSeconds(300);
        DeliveryService releaseService = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                false,
                10L,
                30L,
                60L,
                Clock.fixed(releasedAt, ZoneOffset.UTC)
        );
        DeliveryOrderResponse released = releaseService.releaseOrder(orderId, runnerId);
        assertThat(released.status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(released.runnerId()).isNull();
        assertThat(orders.get(orderId).getUpdatedAt()).isEqualTo(releasedAt);
        assertThat(refundedOrderIds).doesNotContain(orderId);

        assertThat(publishedEvents).hasSize(2);
        assertThat(publishedEvents.get(0)).isInstanceOfSatisfying(OrderReleasedByRunnerEvent.class, ev -> {
            assertThat(ev.orderId()).isEqualTo(orderId);
            assertThat(ev.runnerId()).isEqualTo(runnerId);
            assertThat(ev.dispatchEvent()).isNotNull();
            assertThat(ev.dispatchEvent().orderId()).isEqualTo(orderId);
        });
        assertThat(publishedEvents.get(1)).isInstanceOfSatisfying(OrderTrackingStateChangedEvent.class, ev -> {
            assertThat(ev.orderId()).isEqualTo(orderId);
            assertThat(ev.status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
            assertThat(ev.runnerId()).isNull();
        });

        // Once accepted again (with escrow already locked -> straight to ASSIGNED) and arrived at pickup, release is blocked with 409
        DeliveryOrderResponse reaccepted = deliveryService.acceptOrder(orderId, runnerId);
        assertThat(reaccepted.status()).isEqualTo(OrderStatus.ASSIGNED);
        deliveryService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(6.5179, 3.3967));
        assertThatThrownBy(() -> deliveryService.releaseOrder(orderId, runnerId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT))
                .hasMessageContaining("before arriving at pickup");

        deliveryService.confirmPickup(
                orderId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac.gh/p.jpg", created.pickupCode()));
        assertThatThrownBy(() -> deliveryService.releaseOrder(orderId, runnerId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));

        deliveryService.arriveAtDropoff(orderId, runnerId, new GeoLocationRequest(6.5180, 3.3968));
        deliveryService.completeDelivery(orderId, runnerId, new CompleteDeliveryRequest(created.deliveryOtp()));
        assertThatThrownBy(() -> deliveryService.releaseOrder(orderId, runnerId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));

        // DISPUTED order also blocks release with 409 CONFLICT
        OrderCreatedResponse disputed = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library Gate", "Main Gate",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Esi", "+233241113303", "Parcel",
                PaymentMode.PAY_ON_DELIVERY, true
        ));
        UUID disputedId = disputed.order().id();
        deliveryService.acceptOrder(disputedId, runnerId);
        deliveryService.arriveAtPickup(disputedId, runnerId, new GeoLocationRequest(6.5179, 3.3967));
        deliveryService.confirmPickup(
                disputedId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac.gh/p.jpg", disputed.pickupCode()));
        deliveryService.disputeOrder(
                disputedId,
                new AuthenticatedUser(senderId, UserRole.CUSTOMER, campusId, "+233240000000"),
                new DisputeOrderRequest("Damaged")
        );
        assertThatThrownBy(() -> deliveryService.releaseOrder(disputedId, runnerId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));

        // Corridor trip in ASSIGNED cannot be released to on-demand dispatch
        OrderCreatedResponse corridor = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Takoradi", "Accra",
                4.9091, -1.7564, 5.6037, -0.1870,
                "Kojo", "+233241113302", "Inter-city parcel",
                PaymentMode.ESCROW, true
        ));
        UUID corridorId = corridor.order().id();
        orders.get(corridorId).attachCorridorTrip(UUID.randomUUID(), ParcelSize.SMALL_BOX, runnerId);
        deliveryService.confirmEscrowPayment(corridorId);
        assertThatThrownBy(() -> deliveryService.releaseOrder(corridorId, runnerId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT))
                .hasMessageContaining("Corridor trip");
    }

    @Test
    void inFlightEscrowConfirmationAfterCourierReleaseAndSenderCancelDuringAwaitingPaymentWorkSafely() {
        // 1. Sender cancels while ON_DEMAND AWAITING_PAYMENT (courier matched, unpaid) -> CANCELLED + terminal tracking event
        OrderCreatedResponse unpaidMatched = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library Gate", "Main Gate",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Ama", "+233241114401", "Unpaid matched cancel",
                PaymentMode.ESCROW, true
        ));
        UUID unpaidId = unpaidMatched.order().id();
        deliveryService.acceptOrder(unpaidId, runnerId);
        publishedEvents.clear();

        DeliveryOrderResponse cancelledUnpaid = deliveryService.cancelOrder(
                unpaidId, new AuthenticatedUser(senderId, UserRole.CUSTOMER, campusId, "+233240000000"));
        assertThat(cancelledUnpaid.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(publishedEvents).contains(new OrderCancelledEvent(unpaidId));
        assertThat(publishedEvents).anyMatch(e -> e instanceof OrderTrackingStateChangedEvent ev
                && ev.orderId().equals(unpaidId) && ev.isTerminal());

        // 2. Admin strict confirmEscrowPaymentStrict rejects unmatched SEARCHING_RUNNER
        OrderCreatedResponse inFlightOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Library Gate", "Main Gate",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Kojo", "+233241114402", "In-flight MoMo race",
                PaymentMode.ESCROW, true
        ));
        UUID inFlightId = inFlightOrder.order().id();
        assertThatThrownBy(() -> deliveryService.confirmEscrowPaymentStrict(inFlightId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT));

        // 3. Courier accepts -> AWAITING_PAYMENT -> Courier releases -> SEARCHING_RUNNER, then in-flight Paystack completes
        deliveryService.acceptOrder(inFlightId, runnerId);
        deliveryService.releaseOrder(inFlightId, runnerId);
        publishedEvents.clear();

        Instant paidAt = Instant.now().plusSeconds(600);
        DeliveryService raceService = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                false,
                10L,
                30L,
                60L,
                Clock.fixed(paidAt, ZoneOffset.UTC)
        );
        DeliveryOrderResponse confirmedAfterRelease = raceService.confirmEscrowPayment(inFlightId);
        lockedEscrowOrderIds.add(inFlightId);
        assertThat(confirmedAfterRelease.status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(orders.get(inFlightId).getUpdatedAt()).isEqualTo(paidAt);
        // Must NOT emit premature OrderAssignedEvent or duplicate OrderReadyForDispatchEvent
        assertThat(publishedEvents).isEmpty();

        // Replacement courier accepting afterward goes straight to ASSIGNED without charging sender twice
        DeliveryOrderResponse replacementAccepted = deliveryService.acceptOrder(inFlightId, runnerId);
        assertThat(replacementAccepted.status()).isEqualTo(OrderStatus.ASSIGNED);
        assertThat(replacementAccepted.runnerId()).isEqualTo(runnerId);
    }
}
