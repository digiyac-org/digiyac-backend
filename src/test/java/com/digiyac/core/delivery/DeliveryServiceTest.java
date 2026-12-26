package com.digiyac.core.delivery;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.dto.CompleteDeliveryRequest;
import com.digiyac.core.delivery.dto.ConfirmPickupRequest;
import com.digiyac.core.delivery.dto.CreateDeliveryOrderRequest;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.dto.GeoLocationRequest;
import com.digiyac.core.delivery.dto.OrderCreatedResponse;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import com.digiyac.core.delivery.event.OrderCancelledEvent;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.delivery.port.DeliverySettlementPort;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.delivery.service.DefaultDeliveryPricingAdapter;
import com.digiyac.core.delivery.service.DeliveryService;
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
    void fullEscrowDeliveryLifecycleCompletesWithGeofenceAndOtpAndSettles() {
        OrderCreatedResponse created = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Engineering Block B", "Moremi Hall Gate",
                6.5179, 3.3967, 6.5194, 3.3988,
                "Ada (Friend)", "+2348012345678", "Hostel keys & notes",
                PaymentMode.ESCROW, true
        ));

        UUID orderId = created.order().id();
        assertThat(created.order().status()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(created.pickupCode()).matches("\\d{4}");
        assertThat(created.deliveryOtp()).matches("\\d{4}");
        assertThat(publishedEvents).isEmpty();

        DeliveryOrderResponse ready = deliveryService.confirmEscrowPayment(orderId);
        assertThat(ready.status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(publishedEvents).hasSize(1);

        DeliveryOrderResponse assigned = deliveryService.acceptOrder(orderId, runnerId);
        assertThat(assigned.status()).isEqualTo(OrderStatus.ASSIGNED);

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
    void payEscrowAsRequesterTransitionsToSearchingAndPublishesDispatchEvent() {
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
        assertThat(created.order().status()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(publishedEvents).isEmpty();

        DeliveryOrderResponse paid = sandboxService.payEscrowAsRequester(orderId, senderId);
        assertThat(paid.status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(publishedEvents)
                .hasSize(1)
                .first()
                .isInstanceOf(OrderReadyForDispatchEvent.class);
        OrderReadyForDispatchEvent event = (OrderReadyForDispatchEvent) publishedEvents.get(0);
        assertThat(event.orderId()).isEqualTo(orderId);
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
        assertThatThrownBy(() -> sandboxService.payEscrowAsRequester(orderId, senderId))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.CONFLICT))
                .hasMessageContaining("on-demand");
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(publishedEvents).isEmpty();
    }

    @Test
    void expireStaleOrdersUsesUpdatedAtForPaidEscrowOrdersSoFullSearchWindowApplies() {
        OrderCreatedResponse escrowOrder = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel D",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Esi", "+233244444444", "Charger",
                PaymentMode.ESCROW, true
        ));
        UUID orderId = escrowOrder.order().id();

        // Simulate order created at T=0 (12 minutes ago) and paid at T=12m (now)
        Instant t12 = Instant.now();
        orders.get(orderId).setCreatedAtForTest(t12.minusSeconds(12 * 60L));
        deliveryService.confirmEscrowPayment(orderId);
        publishedEvents.clear();

        // At T=13m (1 minute after payment, 13 minutes after creation): must NOT expire
        DeliveryService atT13 = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.fixed(t12.plusSeconds(60L), ZoneOffset.UTC)
        );
        assertThat(atT13.expireStaleOrders()).isZero();
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(publishedEvents).isEmpty();

        // At T=23m (11 minutes after payment > 10m search timeout): must expire
        DeliveryService atT23 = new DeliveryService(
                orderRepository,
                identityFacade,
                new DefaultDeliveryPricingAdapter(),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add,
                true,
                10L,
                30L,
                Clock.fixed(t12.plusSeconds(11 * 60L), ZoneOffset.UTC)
        );
        assertThat(atT23.expireStaleOrders()).isEqualTo(1);
        assertThat(orders.get(orderId).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(publishedEvents).containsExactly(new OrderCancelledEvent(orderId));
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
        assertThat(publishedEvents).containsExactly(new OrderCancelledEvent(awaitingOrder.order().id()));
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
        deliveryService.confirmEscrowPayment(orderId);
        deliveryService.acceptOrder(orderId, runnerId);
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
        deliveryService.confirmEscrowPayment(freshId);
        deliveryService.acceptOrder(freshId, runnerId);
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
    void cancelAndExpireRefundLockedEscrowAndMarkOrderRefunded() {
        OrderCreatedResponse lockedCancel = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel 1",
                6.5179, 3.3967, 6.5185, 3.3972,
                "Ama", "+233241110001", "Parcel A",
                PaymentMode.ESCROW, true
        ));
        UUID cancelId = lockedCancel.order().id();
        deliveryService.confirmEscrowPayment(cancelId);
        lockedEscrowOrderIds.add(cancelId);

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
        deliveryService.confirmEscrowPayment(expireId);
        lockedEscrowOrderIds.add(expireId);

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
}
