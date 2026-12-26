package com.digiyac.core.dispatch;

import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderCancelledEvent;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.delivery.port.DeliveryDispatchPort;
import com.digiyac.core.delivery.port.OpenDispatchOrderView;
import com.digiyac.core.dispatch.dto.DispatchOfferResponse;
import com.digiyac.core.dispatch.dto.RunnerPresenceRequest;
import com.digiyac.core.dispatch.dto.RunnerPresenceResponse;
import com.digiyac.core.dispatch.service.DispatchService;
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

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DispatchServiceTest {

    private UUID ttuId;
    private Set<UUID> cashBlockedRunners;
    private Map<UUID, TransportMode> transportModes;
    private Map<UUID, NearbyRunner> onlineRunners;
    private List<OpenDispatchOrderView> searchingOrders;
    private List<DispatchOfferResponse> pushedOffers;
    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        ttuId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        cashBlockedRunners = new HashSet<>();
        transportModes = new HashMap<>();
        onlineRunners = new HashMap<>();
        searchingOrders = new ArrayList<>();
        pushedOffers = new ArrayList<>();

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
                return searchingOrders.stream()
                        .filter(o -> o.universityId().equals(universityId))
                        .toList();
            }

            @Override
            public List<OpenDispatchOrderView> findAllSearchingOrders() {
                return List.copyOf(searchingOrders);
            }
        };

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-16T08:00:00Z"), ZoneOffset.UTC);
        dispatchService = new DispatchService(
                identityFacade,
                walletFacade,
                presencePort,
                deliveryDispatchPort,
                (runnerId, offer) -> pushedOffers.add(offer),
                90L,
                fixedClock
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
}
