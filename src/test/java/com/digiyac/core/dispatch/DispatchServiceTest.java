package com.digiyac.core.dispatch;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderCancelledEvent;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.delivery.event.OrderReleasedByRunnerEvent;
import com.digiyac.core.delivery.event.OrderTrackingStateChangedEvent;
import com.digiyac.core.delivery.port.ActiveRunnerOrderView;
import com.digiyac.core.delivery.port.DeliveryDispatchPort;
import com.digiyac.core.delivery.port.OpenDispatchOrderView;
import com.digiyac.core.dispatch.dto.DispatchOfferResponse;
import com.digiyac.core.dispatch.dto.OrderTrackingUpdateResponse;
import com.digiyac.core.dispatch.dto.RunnerPresenceRequest;
import com.digiyac.core.dispatch.dto.RunnerPresenceResponse;
import com.digiyac.core.dispatch.service.DispatchService;
import com.digiyac.core.geo.CourierTelemetry;
import com.digiyac.core.geo.CourierTelemetryPort;
import com.digiyac.core.geo.NearbyRunner;
import com.digiyac.core.geo.RunnerPresencePort;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.RunnerEligibility;
import com.digiyac.core.identity.RunnerKycRevokedEvent;
import com.digiyac.core.identity.TransportMode;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.wallet.WalletFacade;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListenerFactory;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DispatchServiceTest {

    private UUID ttuId;
    private Set<UUID> cashBlockedRunners;
    private Map<UUID, TransportMode> transportModes;
    private Map<UUID, NearbyRunner> onlineRunners;
    private List<OpenDispatchOrderView> searchingOrders;
    private List<ActiveRunnerOrderView> activeRunnerOrders;
    private List<DispatchOfferResponse> pushedOffers;
    private Map<UUID, CourierTelemetry> recordedTelemetry;
    private List<OrderTrackingUpdateResponse> publishedTrackingUpdates;
    private AtomicReference<Instant> currentInstant;
    private AtomicInteger searchingOrderLookups;
    private AtomicBoolean failMarkOnline;
    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        ttuId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        cashBlockedRunners = new HashSet<>();
        transportModes = new HashMap<>();
        onlineRunners = new HashMap<>();
        searchingOrders = new ArrayList<>();
        activeRunnerOrders = new ArrayList<>();
        pushedOffers = new ArrayList<>();
        recordedTelemetry = new HashMap<>();
        publishedTrackingUpdates = new ArrayList<>();
        currentInstant = new AtomicReference<>(Instant.parse("2026-12-16T08:00:00Z"));
        searchingOrderLookups = new AtomicInteger(0);
        failMarkOnline = new AtomicBoolean(false);

        IdentityFacade identityFacade = new IdentityFacade() {
            @Override
            public UserSummary requireActiveUser(UUID userId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public RunnerEligibility verifyEligibleRunner(UUID runnerId, UUID universityId) {
                return new RunnerEligibility(
                        runnerId,
                        universityId,
                        1,
                        transportModes.getOrDefault(runnerId, TransportMode.FOOT)
                );
            }
        };

        WalletFacade walletFacade = (WalletFacade) Proxy.newProxyInstance(
                WalletFacade.class.getClassLoader(),
                new Class<?>[]{WalletFacade.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isCourierBlockedFromCashOrders" -> cashBlockedRunners.contains((UUID) args[0]);
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        RunnerPresencePort presencePort = new RunnerPresencePort() {
            @Override
            public void markOnline(UUID universityId, UUID runnerId, double lat, double lng) {
                if (failMarkOnline.get()) {
                    throw new RuntimeException("Redis temporarily unavailable");
                }
                onlineRunners.put(runnerId, new NearbyRunner(runnerId, onlineRunners.size() * 50.0, lat, lng));
            }

            @Override
            public void markOffline(UUID universityId, UUID runnerId) {
                onlineRunners.remove(runnerId);
            }

            @Override
            public boolean isOnline(UUID runnerId) {
                return onlineRunners.containsKey(runnerId);
            }

            @Override
            public List<NearbyRunner> findNearbyOnlineRunners(
                    UUID universityId, double lat, double lng, double radiusMeters, int limit
            ) {
                return onlineRunners.values().stream()
                        .sorted((a, b) -> Double.compare(a.distanceMeters(), b.distanceMeters()))
                        .limit(limit)
                        .toList();
            }
        };

        DeliveryDispatchPort deliveryDispatchPort = new DeliveryDispatchPort() {
            @Override
            public List<OpenDispatchOrderView> findSearchingOrdersByUniversity(UUID universityId) {
                searchingOrderLookups.incrementAndGet();
                return searchingOrders.stream()
                        .filter(o -> o.universityId().equals(universityId))
                        .toList();
            }

            @Override
            public List<OpenDispatchOrderView> findAllSearchingOrders() {
                return List.copyOf(searchingOrders);
            }

            @Override
            public List<ActiveRunnerOrderView> findActiveOrdersForRunner(UUID runnerId) {
                return activeRunnerOrders.stream()
                        .filter(o -> runnerId.equals(o.runnerId()))
                        .toList();
            }
        };

        CourierTelemetryPort telemetryPort = new CourierTelemetryPort() {
            @Override
            public void recordTelemetry(UUID runnerId, CourierTelemetry telemetry) {
                recordedTelemetry.put(runnerId, telemetry);
            }

            @Override
            public Optional<CourierTelemetry> findLatestTelemetry(UUID runnerId) {
                return Optional.ofNullable(recordedTelemetry.get(runnerId));
            }

            @Override
            public void clearTelemetry(UUID runnerId) {
                recordedTelemetry.remove(runnerId);
            }
        };

        Clock mutableClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return currentInstant.get(); }
        };
        dispatchService = new DispatchService(
                identityFacade,
                walletFacade,
                presencePort,
                deliveryDispatchPort,
                (runnerId, offer) -> pushedOffers.add(offer),
                telemetryPort,
                (orderId, requesterId, update) -> publishedTrackingUpdates.add(update),
                90L,
                mutableClock
        );
    }

    @Test
    void payOnDeliveryWaveFiltersCashBlockedAndSelfRequesterAndClearsOnAssignment() {
        UUID requesterRunner = UUID.randomUUID();
        UUID blockedRunner = UUID.randomUUID();
        UUID eligibleRunner = UUID.randomUUID();
        cashBlockedRunners.add(blockedRunner);

        dispatchService.goOnline(requesterRunner, new RunnerPresenceRequest(ttuId, 4.9075, -1.7555));
        RunnerPresenceResponse blockedPresence = dispatchService.goOnline(
                blockedRunner, new RunnerPresenceRequest(ttuId, 4.9075, -1.7555)
        );
        assertThat(blockedPresence.online()).isTrue();
        assertThat(blockedPresence.cashBlocked()).isTrue();

        dispatchService.goOnline(eligibleRunner, new RunnerPresenceRequest(ttuId, 4.9076, -1.7554));

        UUID orderId = UUID.randomUUID();
        dispatchService.onOrderReadyForDispatch(new OrderReadyForDispatchEvent(
                orderId, "DGY-123456", ttuId, requesterRunner,
                "Oduro Block", "Ahanta Hall", "Laptop charger",
                4.9075, -1.7555, 350.0, PaymentMode.PAY_ON_DELIVERY, 700L
        ));

        assertThat(pushedOffers).hasSize(1);
        assertThat(pushedOffers.getFirst().runnerId()).isEqualTo(eligibleRunner);
        assertThat(pushedOffers.getFirst().pickupLabel()).isEqualTo("Oduro Block");
        assertThat(pushedOffers.getFirst().dropoffLabel()).isEqualTo("Ahanta Hall");
        assertThat(dispatchService.listActiveOffersForRunner(requesterRunner)).isEmpty();
        assertThat(dispatchService.listActiveOffersForRunner(blockedRunner)).isEmpty();
        assertThat(dispatchService.listActiveOffersForRunner(eligibleRunner)).hasSize(1);

        dispatchService.onOrderAssigned(new OrderAssignedEvent(orderId, "DGY-123456", eligibleRunner));
        assertThat(dispatchService.listActiveOffersForRunner(eligibleRunner)).isEmpty();
    }

    @Test
    void courierComingOnlineAfterOrderCreationReceivesPendingOrderImmediately() {
        UUID requesterId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        searchingOrders.add(new OpenDispatchOrderView(
                orderId, "DGY-999111", ttuId, requesterId,
                "Faculty of Engineering", "Nzema Mensah Hall", "Lecture notes",
                4.9075, -1.7555, 220.0, PaymentMode.ESCROW, 650L
        ));

        UUID lateCourier = UUID.randomUUID();
        dispatchService.goOnline(lateCourier, new RunnerPresenceRequest(ttuId, 4.9076, -1.7554));

        assertThat(dispatchService.getPresence(lateCourier, ttuId).online()).isTrue();
        assertThat(dispatchService.listActiveOffersForRunner(lateCourier)).hasSize(1);
        assertThat(dispatchService.listActiveOffersForRunner(lateCourier).getFirst().trackingCode()).isEqualTo("DGY-999111");

        dispatchService.onOrderCancelled(new OrderCancelledEvent(orderId));
        assertThat(dispatchService.listActiveOffersForRunner(lateCourier)).isEmpty();
    }

    @Test
    void longMetroTripSkipsFootAndBicycleCouriersAndPingsOnlyMotorizedCouriers() {
        UUID footRunner = UUID.randomUUID();
        UUID bikeRunner = UUID.randomUUID();
        UUID bicycleRunner = UUID.randomUUID();
        transportModes.put(footRunner, TransportMode.FOOT);
        transportModes.put(bicycleRunner, TransportMode.BICYCLE);
        transportModes.put(bikeRunner, TransportMode.BIKE);

        dispatchService.goOnline(footRunner, new RunnerPresenceRequest(ttuId, 4.9075, -1.7555));
        dispatchService.goOnline(bicycleRunner, new RunnerPresenceRequest(ttuId, 4.9076, -1.7554));
        dispatchService.goOnline(bikeRunner, new RunnerPresenceRequest(ttuId, 4.9077, -1.7553));

        // 6 km trip (TTU -> Market Circle / Anaji) requires SCOOTER or BIKE
        dispatchService.onOrderReadyForDispatch(new OrderReadyForDispatchEvent(
                UUID.randomUUID(), "DGY-METRO1", ttuId, UUID.randomUUID(),
                "TTU Main Gate", "Takoradi Market Circle", "Documents",
                4.9091, -1.7564, 6_000.0, PaymentMode.ESCROW, 2_150L
        ));

        assertThat(pushedOffers).hasSize(1);
        assertThat(pushedOffers.getFirst().runnerId()).isEqualTo(bikeRunner);
        assertThat(dispatchService.listActiveOffersForRunner(footRunner)).isEmpty();
        assertThat(dispatchService.listActiveOffersForRunner(bicycleRunner)).isEmpty();
    }

    @Test
    void decliningOfferDispatchesNextEligibleRunner() {
        UUID runner1 = UUID.randomUUID();
        UUID runner2 = UUID.randomUUID();
        UUID runner3 = UUID.randomUUID();
        UUID runner4 = UUID.randomUUID();

        dispatchService.goOnline(runner1, new RunnerPresenceRequest(ttuId, 4.9075, -1.7555));
        dispatchService.goOnline(runner2, new RunnerPresenceRequest(ttuId, 4.9076, -1.7554));
        dispatchService.goOnline(runner3, new RunnerPresenceRequest(ttuId, 4.9077, -1.7553));
        dispatchService.goOnline(runner4, new RunnerPresenceRequest(ttuId, 4.9078, -1.7552));

        UUID orderId = UUID.randomUUID();
        dispatchService.onOrderReadyForDispatch(new OrderReadyForDispatchEvent(
                orderId, "DGY-555222", ttuId, UUID.randomUUID(),
                "TTU Main Campus", "SRC Hall", "Hostel key",
                4.9075, -1.7555, 300.0, PaymentMode.ESCROW, 650L
        ));

        assertThat(pushedOffers).hasSize(3);
        DispatchOfferResponse first = pushedOffers.getFirst();

        dispatchService.declineOffer(first.offerId(), first.runnerId());

        assertThat(pushedOffers).hasSize(4);
        assertThat(pushedOffers.getLast().runnerId()).isEqualTo(runner4);
        assertThat(dispatchService.listActiveOffersForRunner(runner4)).hasSize(1);
    }

    @Test
    void kycRevocationEvictsCourierPresenceAndActiveOffersImmediately() {
        UUID runner = UUID.randomUUID();
        dispatchService.goOnline(runner, new RunnerPresenceRequest(ttuId, 4.9075, -1.7555));
        dispatchService.onOrderReadyForDispatch(new OrderReadyForDispatchEvent(
                UUID.randomUUID(), "DGY-REV123", ttuId, UUID.randomUUID(),
                "TTU Gate", "Ahanta Hall", "Docs",
                4.9075, -1.7555, 250.0, PaymentMode.ESCROW, 650L
        ));
        assertThat(dispatchService.getPresence(runner, ttuId).online()).isTrue();
        assertThat(dispatchService.listActiveOffersForRunner(runner)).hasSize(1);

        dispatchService.onRunnerKycRevoked(new RunnerKycRevokedEvent(runner, ttuId));

        assertThat(dispatchService.getPresence(runner, ttuId).online()).isFalse();
        assertThat(dispatchService.listActiveOffersForRunner(runner)).isEmpty();
    }

    @Test
    void telemetryRecordsNormalizedCoordinatesBroadcastsEtaGuardsTerminalRaceAndThrottles() {
        UUID runner = UUID.randomUUID();
        UUID requester = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        transportModes.put(runner, TransportMode.BIKE);

        activeRunnerOrders.add(new ActiveRunnerOrderView(
                orderId, "DGY-LIVE01", requester, runner,
                FulfillmentMode.ON_DEMAND, OrderStatus.IN_TRANSIT,
                4.9091, -1.7564,
                4.9001, -1.7660,
                null
        ));

        dispatchService.recordTelemetry(
                runner, new RunnerPresenceRequest(ttuId, 4.9050, -1.7600, 360.0, 9.5));

        // Telemetry endpoint must NEVER amplify into campus-wide dispatch wave scans
        assertThat(searchingOrderLookups.get()).isZero();

        CourierTelemetry saved = recordedTelemetry.get(runner);
        assertThat(saved).isNotNull();
        assertThat(saved.lat()).isEqualTo(4.9050);
        assertThat(saved.lng()).isEqualTo(-1.7600);
        assertThat(saved.headingDegrees()).isEqualTo(0.0);
        assertThat(saved.speedMps()).isEqualTo(9.5);
        assertThat(saved.transportMode()).isEqualTo("BIKE");

        assertThat(publishedTrackingUpdates).hasSize(1);
        OrderTrackingUpdateResponse liveUpdate = publishedTrackingUpdates.getFirst();
        assertThat(liveUpdate.orderId()).isEqualTo(orderId);
        assertThat(liveUpdate.trackingCode()).isEqualTo("DGY-LIVE01");
        assertThat(liveUpdate.leg()).isEqualTo("TO_DROPOFF");
        assertThat(liveUpdate.etaMinutes()).isPositive();
        assertThat(liveUpdate.distanceRemainingMeters()).isPositive();

        // Redis presence outage during telemetry still degrades gracefully and emits STOMP update
        failMarkOnline.set(true);
        dispatchService.recordTelemetry(
                runner, new RunnerPresenceRequest(ttuId, 4.9002, -1.7659, 180.0, 2.0));
        assertThat(publishedTrackingUpdates).hasSize(2);
        failMarkOnline.set(false);

        // State transition (arriveAtDropoff) emits immediate AT_DROPOFF / 0-min STOMP update without DB read
        dispatchService.onOrderTrackingStateChanged(new OrderTrackingStateChangedEvent(
                orderId, "DGY-LIVE01", requester, runner,
                FulfillmentMode.ON_DEMAND, OrderStatus.IN_TRANSIT,
                4.9091, -1.7564, 4.9001, -1.7660, currentInstant.get(), 3L
        ));
        assertThat(publishedTrackingUpdates).hasSize(3);
        assertThat(publishedTrackingUpdates.getLast().leg()).isEqualTo("AT_DROPOFF");
        assertThat(publishedTrackingUpdates.getLast().etaMinutes()).isZero();

        // Corridor trip state transitions are completely ignored
        dispatchService.onOrderTrackingStateChanged(new OrderTrackingStateChangedEvent(
                UUID.randomUUID(), "DGY-COR001", requester, runner,
                FulfillmentMode.CORRIDOR_TRIP, OrderStatus.ASSIGNED,
                4.9091, -1.7564, 4.9091, -1.7564, null, 1L
        ));
        assertThat(publishedTrackingUpdates).hasSize(3);

        // Non-finite coordinates are rejected before mutating telemetry
        assertThatThrownBy(() -> dispatchService.recordTelemetry(
                runner, new RunnerPresenceRequest(ttuId, Double.NaN, -1.76)))
                .isInstanceOf(IllegalArgumentException.class);

        // Terminal delivery emits a pin-clearing payload AND blocks late racing telemetry from overwriting it
        dispatchService.onOrderTrackingStateChanged(new OrderTrackingStateChangedEvent(
                orderId, "DGY-LIVE01", requester, runner,
                FulfillmentMode.ON_DEMAND, OrderStatus.DELIVERED,
                4.9091, -1.7564, 4.9001, -1.7660, currentInstant.get(), 4L
        ));
        assertThat(publishedTrackingUpdates).hasSize(4);
        OrderTrackingUpdateResponse cleared = publishedTrackingUpdates.getLast();
        assertThat(cleared.orderId()).isEqualTo(orderId);
        assertThat(cleared.status()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(cleared.lat()).isNull();
        assertThat(cleared.lng()).isNull();
        assertThat(cleared.etaMinutes()).isNull();

        // Even if an in-flight read still had the order in activeRunnerOrders, terminal guard prevents re-emitting a pin
        dispatchService.recordTelemetry(
                runner, new RunnerPresenceRequest(ttuId, 4.9002, -1.7659, 180.0, 2.0));
        assertThat(publishedTrackingUpdates).hasSize(4);

        // Going offline clears ephemeral courier telemetry
        dispatchService.goOffline(runner, ttuId);
        assertThat(recordedTelemetry).doesNotContainKey(runner);

        // Per-runner telemetry rate limit enforces 30/min and resets after 61s
        UUID noisyRunner = UUID.randomUUID();
        activeRunnerOrders.clear();
        for (int i = 0; i < 30; i++) {
            dispatchService.recordTelemetry(
                    noisyRunner, new RunnerPresenceRequest(ttuId, 4.9050, -1.7600));
        }
        assertThat(searchingOrderLookups.get()).isZero();
        assertThatThrownBy(() -> dispatchService.recordTelemetry(
                noisyRunner, new RunnerPresenceRequest(ttuId, 4.9050, -1.7600)))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        currentInstant.set(currentInstant.get().plusSeconds(61));
        dispatchService.recordTelemetry(
                noisyRunner, new RunnerPresenceRequest(ttuId, 4.9050, -1.7600));
    }

    @Test
    void releaseByRunnerExcludesReleasingCourierFromImmediateRedispatchAndClearsTrackingPin() {
        UUID requester = UUID.randomUUID();
        UUID courierA = UUID.randomUUID();
        UUID courierB = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        transportModes.put(courierA, TransportMode.BIKE);
        transportModes.put(courierB, TransportMode.BIKE);
        onlineRunners.put(courierA, new NearbyRunner(courierA, 50.0, 4.9090, -1.7564));
        onlineRunners.put(courierB, new NearbyRunner(courierB, 180.0, 4.9080, -1.7570));

        OrderReadyForDispatchEvent dispatchEvent = new OrderReadyForDispatchEvent(
                orderId, "DGY-REL001", ttuId, requester,
                "Library Gate", "Main Gate", "Parcel",
                4.9091, -1.7564, 900.0, PaymentMode.ESCROW, 700L
        );

        // Seed a pre-existing active offer for orderId (to courierA) so we prove release purges stale offers
        dispatchService.onOrderReadyForDispatch(dispatchEvent);
        assertThat(dispatchService.listActiveOffersForRunner(courierA)).hasSize(1);
        pushedOffers.clear();

        // Courier A releases the order -> single atomic event clears stale offers, declines A, dispatches wave to B
        dispatchService.onOrderReleasedByRunner(new OrderReleasedByRunnerEvent(orderId, courierA, dispatchEvent));
        dispatchService.onOrderTrackingStateChanged(new OrderTrackingStateChangedEvent(
                orderId, "DGY-REL001", requester, null,
                FulfillmentMode.ON_DEMAND, OrderStatus.SEARCHING_RUNNER,
                4.9091, -1.7564, 4.9001, -1.7660, null, 2L
        ));

        assertThat(publishedTrackingUpdates).hasSize(1);
        OrderTrackingUpdateResponse cleared = publishedTrackingUpdates.getFirst();
        assertThat(cleared.orderId()).isEqualTo(orderId);
        assertThat(cleared.status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(cleared.lat()).isNull();
        assertThat(cleared.lng()).isNull();
        assertThat(cleared.etaMinutes()).isNull();

        assertThat(pushedOffers).hasSize(1);
        assertThat(pushedOffers.getFirst().runnerId()).isEqualTo(courierB);
        assertThat(dispatchService.listActiveOffersForRunner(courierA)).isEmpty();
        assertThat(dispatchService.listActiveOffersForRunner(courierB)).hasSize(1);

        // Late in-flight telemetry from releasing courierA does NOT flicker a stale pin on the sender's map
        activeRunnerOrders.add(new ActiveRunnerOrderView(
                orderId, "DGY-REL001", requester, courierA,
                FulfillmentMode.ON_DEMAND, OrderStatus.ASSIGNED,
                4.9091, -1.7564, 4.9001, -1.7660, null
        ));
        dispatchService.recordTelemetry(
                courierA, new RunnerPresenceRequest(ttuId, 4.9090, -1.7564, 90.0, 4.0));
        assertThat(publishedTrackingUpdates).hasSize(1);
    }

    @Test
    void transactionalEventListenersSuppressDispatchOnRollbackAndFireAfterCommit() {
        UUID requester = UUID.randomUUID();
        UUID courierA = UUID.randomUUID();
        UUID courierB = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        transportModes.put(courierA, TransportMode.BIKE);
        transportModes.put(courierB, TransportMode.BIKE);
        onlineRunners.put(courierA, new NearbyRunner(courierA, 50.0, 4.9090, -1.7564));
        onlineRunners.put(courierB, new NearbyRunner(courierB, 180.0, 4.9080, -1.7570));

        OrderReadyForDispatchEvent dispatchEvent = new OrderReadyForDispatchEvent(
                orderId, "DGY-TX001", ttuId, requester,
                "Library Gate", "Main Gate", "Parcel",
                4.9091, -1.7564, 900.0, PaymentMode.ESCROW, 700L
        );

        AbstractPlatformTransactionManager txManager = new AbstractPlatformTransactionManager() {
            @Override protected Object doGetTransaction() { return new Object(); }
            @Override protected void doBegin(Object transaction, TransactionDefinition definition) {}
            @Override protected void doCommit(DefaultTransactionStatus status) {}
            @Override protected void doRollback(DefaultTransactionStatus status) {}
        };
        TransactionTemplate txTemplate = new TransactionTemplate(txManager);

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(TransactionalEventListenerFactory.class);
            ctx.registerBean(DispatchService.class, () -> dispatchService);
            ctx.refresh();

            // 1. Rolled-back transaction must produce ZERO pushed offers, ZERO tracking broadcasts, ZERO state mutations
            assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
                ctx.publishEvent(new OrderReleasedByRunnerEvent(orderId, courierA, dispatchEvent));
                ctx.publishEvent(new OrderTrackingStateChangedEvent(
                        orderId, "DGY-TX001", requester, null,
                        FulfillmentMode.ON_DEMAND, OrderStatus.SEARCHING_RUNNER,
                        4.9091, -1.7564, 4.9001, -1.7660, null, 2L
                ));
                throw new RuntimeException("Simulated optimistic-lock rollback");
            })).hasMessageContaining("Simulated optimistic-lock rollback");

            assertThat(pushedOffers).isEmpty();
            assertThat(publishedTrackingUpdates).isEmpty();
            assertThat(dispatchService.listActiveOffersForRunner(courierA)).isEmpty();
            assertThat(dispatchService.listActiveOffersForRunner(courierB)).isEmpty();

            // 2. Committed transaction fires AFTER_COMMIT, declines courierA, clears pin, and offers ONLY to courierB
            txTemplate.executeWithoutResult(status -> {
                ctx.publishEvent(new OrderReleasedByRunnerEvent(orderId, courierA, dispatchEvent));
                ctx.publishEvent(new OrderTrackingStateChangedEvent(
                        orderId, "DGY-TX001", requester, null,
                        FulfillmentMode.ON_DEMAND, OrderStatus.SEARCHING_RUNNER,
                        4.9091, -1.7564, 4.9001, -1.7660, null, 2L
                ));
                // Before commit completes, nothing has fired yet
                assertThat(pushedOffers).isEmpty();
                assertThat(publishedTrackingUpdates).isEmpty();
            });

            assertThat(pushedOffers).hasSize(1);
            assertThat(pushedOffers.getFirst().runnerId()).isEqualTo(courierB);
            assertThat(dispatchService.listActiveOffersForRunner(courierA)).isEmpty();
            assertThat(dispatchService.listActiveOffersForRunner(courierB)).hasSize(1);
            assertThat(publishedTrackingUpdates).hasSize(1);
            assertThat(publishedTrackingUpdates.getFirst().status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
            assertThat(publishedTrackingUpdates.getFirst().lat()).isNull();
        }
    }
}
