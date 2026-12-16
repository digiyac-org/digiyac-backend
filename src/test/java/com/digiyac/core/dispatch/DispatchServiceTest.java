package com.digiyac.core.dispatch;

import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.dispatch.dto.DispatchOfferResponse;
import com.digiyac.core.dispatch.dto.RunnerPresenceRequest;
import com.digiyac.core.dispatch.dto.RunnerPresenceResponse;
import com.digiyac.core.dispatch.service.DispatchService;
import com.digiyac.core.geo.NearbyRunner;
import com.digiyac.core.geo.RunnerPresencePort;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.RunnerEligibility;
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
    private Map<UUID, NearbyRunner> onlineRunners;
    private List<DispatchOfferResponse> pushedOffers;
    private DispatchService dispatchService;

    @BeforeEach
    void setUp() {
        ttuId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        cashBlockedRunners = new HashSet<>();
        onlineRunners = new HashMap<>();
        pushedOffers = new ArrayList<>();

        IdentityFacade identityFacade = new IdentityFacade() {
            @Override
            public UserSummary requireActiveUser(UUID userId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public RunnerEligibility verifyEligibleRunner(UUID runnerId, UUID universityId) {
                return new RunnerEligibility(runnerId, universityId, 1, TransportMode.FOOT);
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

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-16T08:00:00Z"), ZoneOffset.UTC);
        dispatchService = new DispatchService(
                identityFacade,
                walletFacade,
                presencePort,
                (runnerId, offer) -> pushedOffers.add(offer),
                90L,
                fixedClock
        );
    }

    @Test
    void payOnDeliveryWaveFiltersCashBlockedRunnersAndClearsOnAssignment() {
        UUID blockedRunner = UUID.randomUUID();
        UUID eligibleRunner = UUID.randomUUID();
        cashBlockedRunners.add(blockedRunner);

        RunnerPresenceResponse blockedPresence = dispatchService.goOnline(
                blockedRunner, new RunnerPresenceRequest(ttuId, 4.9075, -1.7555)
        );
        assertThat(blockedPresence.online()).isTrue();
        assertThat(blockedPresence.cashBlocked()).isTrue();

        dispatchService.goOnline(eligibleRunner, new RunnerPresenceRequest(ttuId, 4.9076, -1.7554));

        UUID orderId = UUID.randomUUID();
        dispatchService.onOrderReadyForDispatch(new OrderReadyForDispatchEvent(
                orderId, ttuId, 4.9075, -1.7555, PaymentMode.PAY_ON_DELIVERY, 800L
        ));

        assertThat(pushedOffers).hasSize(1);
        assertThat(pushedOffers.getFirst().runnerId()).isEqualTo(eligibleRunner);
        assertThat(dispatchService.listActiveOffersForRunner(blockedRunner)).isEmpty();
        assertThat(dispatchService.listActiveOffersForRunner(eligibleRunner)).hasSize(1);

        dispatchService.onOrderAssigned(new OrderAssignedEvent(orderId, "DGY-123456", eligibleRunner));
        assertThat(dispatchService.listActiveOffersForRunner(eligibleRunner)).isEmpty();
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
                orderId, ttuId, 4.9075, -1.7555, PaymentMode.ESCROW, 900L
        ));

        // First wave sends to top 3 runners
        assertThat(pushedOffers).hasSize(3);
        List<DispatchOfferResponse> initialWave = List.copyOf(pushedOffers);

        // All 3 decline -> triggers next wave to runner4
        for (DispatchOfferResponse offer : initialWave) {
            dispatchService.declineOffer(offer.offerId(), offer.runnerId());
        }

        assertThat(pushedOffers).hasSize(4);
        assertThat(pushedOffers.getLast().runnerId()).isEqualTo(runner4);
        assertThat(dispatchService.listActiveOffersForRunner(runner4)).hasSize(1);
    }
}
