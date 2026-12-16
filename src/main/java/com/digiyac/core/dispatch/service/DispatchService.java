package com.digiyac.core.dispatch.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.dispatch.dto.DispatchOfferResponse;
import com.digiyac.core.dispatch.dto.RunnerPresenceRequest;
import com.digiyac.core.dispatch.dto.RunnerPresenceResponse;
import com.digiyac.core.geo.NearbyRunner;
import com.digiyac.core.geo.RunnerPresencePort;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.wallet.WalletFacade;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class DispatchService {

    private static final String DEFAULT_CURRENCY = "GHS";
    private static final double DEFAULT_SEARCH_RADIUS_METERS = 5_000.0;
    private static final int CANDIDATE_POOL_LIMIT = 15;
    private static final int WAVE_SIZE = 3;
    private static final long OFFER_TTL_SECONDS = 20L;

    private final IdentityFacade identityFacade;
    private final WalletFacade walletFacade;
    private final RunnerPresencePort runnerPresencePort;
    private final DispatchOfferPublisher offerPublisher;
    private final long heartbeatTtlSeconds;
    private final Clock clock;

    private final Map<UUID, DispatchOfferResponse> activeOffersById = new ConcurrentHashMap<>();
    private final Map<UUID, OrderReadyForDispatchEvent> openOrdersById = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> declinedRunnersByOrderId = new ConcurrentHashMap<>();

    @Autowired
    public DispatchService(
            IdentityFacade identityFacade,
            WalletFacade walletFacade,
            RunnerPresencePort runnerPresencePort,
            DispatchOfferPublisher offerPublisher,
            @Value("${digiyac.dispatch.heartbeat-ttl-seconds:90}") long heartbeatTtlSeconds
    ) {
        this(identityFacade, walletFacade, runnerPresencePort, offerPublisher, heartbeatTtlSeconds, Clock.systemUTC());
    }

    public DispatchService(
            IdentityFacade identityFacade,
            WalletFacade walletFacade,
            RunnerPresencePort runnerPresencePort,
            DispatchOfferPublisher offerPublisher,
            long heartbeatTtlSeconds,
            Clock clock
    ) {
        this.identityFacade = identityFacade;
        this.walletFacade = walletFacade;
        this.runnerPresencePort = runnerPresencePort;
        this.offerPublisher = offerPublisher;
        this.heartbeatTtlSeconds = Math.max(15L, heartbeatTtlSeconds);
        this.clock = clock;
    }

    public RunnerPresenceResponse goOnline(UUID runnerId, RunnerPresenceRequest request) {
        identityFacade.verifyEligibleRunner(runnerId, request.universityId());
        runnerPresencePort.markOnline(request.universityId(), runnerId, request.lat(), request.lng());
        boolean cashBlocked = walletFacade.isCourierBlockedFromCashOrders(runnerId, DEFAULT_CURRENCY);
        return new RunnerPresenceResponse(
                runnerId,
                request.universityId(),
                true,
                cashBlocked,
                clock.instant().plusSeconds(heartbeatTtlSeconds)
        );
    }

    public RunnerPresenceResponse heartbeat(UUID runnerId, RunnerPresenceRequest request) {
        return goOnline(runnerId, request);
    }

    public RunnerPresenceResponse goOffline(UUID runnerId, UUID universityId) {
        runnerPresencePort.markOffline(universityId, runnerId);
        activeOffersById.values().removeIf(offer -> offer.runnerId().equals(runnerId));
        return new RunnerPresenceResponse(runnerId, universityId, false, false, null);
    }

    @EventListener
    public void onOrderReadyForDispatch(OrderReadyForDispatchEvent event) {
        openOrdersById.put(event.orderId(), event);
        declinedRunnersByOrderId.putIfAbsent(event.orderId(), ConcurrentHashMap.newKeySet());
        dispatchWave(event);
    }

    @EventListener
    public void onOrderAssigned(OrderAssignedEvent event) {
        openOrdersById.remove(event.orderId());
        declinedRunnersByOrderId.remove(event.orderId());
        activeOffersById.values().removeIf(offer -> offer.orderId().equals(event.orderId()));
    }

    public List<DispatchOfferResponse> dispatchWave(OrderReadyForDispatchEvent event) {
        purgeExpiredOffers();

        Set<UUID> declined = declinedRunnersByOrderId.computeIfAbsent(
                event.orderId(),
                ignored -> ConcurrentHashMap.newKeySet()
        );
        Set<UUID> alreadyOffered = ConcurrentHashMap.newKeySet();
        activeOffersById.values().stream()
                .filter(offer -> offer.orderId().equals(event.orderId()))
                .map(DispatchOfferResponse::runnerId)
                .forEach(alreadyOffered::add);

        List<NearbyRunner> nearby = runnerPresencePort.findNearbyOnlineRunners(
                event.universityId(),
                event.pickupLat(),
                event.pickupLng(),
                DEFAULT_SEARCH_RADIUS_METERS,
                CANDIDATE_POOL_LIMIT
        );

        Instant expiresAt = clock.instant().plusSeconds(OFFER_TTL_SECONDS);
        List<DispatchOfferResponse> wave = new ArrayList<>();

        for (NearbyRunner candidate : nearby) {
            if (wave.size() >= WAVE_SIZE) {
                break;
            }
            if (declined.contains(candidate.runnerId()) || alreadyOffered.contains(candidate.runnerId())) {
                continue;
            }
            if (event.paymentMode() == PaymentMode.PAY_ON_DELIVERY
                    && walletFacade.isCourierBlockedFromCashOrders(candidate.runnerId(), DEFAULT_CURRENCY)) {
                continue;
            }

            DispatchOfferResponse offer = new DispatchOfferResponse(
                    UUID.randomUUID(),
                    event.orderId(),
                    event.universityId(),
                    candidate.runnerId(),
                    event.pickupLat(),
                    event.pickupLng(),
                    event.paymentMode(),
                    event.deliveryFeeMinor(),
                    Math.round(candidate.distanceMeters()),
                    expiresAt
            );
            activeOffersById.put(offer.offerId(), offer);
            offerPublisher.pushOffer(candidate.runnerId(), offer);
            wave.add(offer);
        }

        return wave;
    }

    public List<DispatchOfferResponse> listActiveOffersForRunner(UUID runnerId) {
        purgeExpiredOffers();
        return activeOffersById.values().stream()
                .filter(offer -> offer.runnerId().equals(runnerId))
                .sorted(Comparator.comparing(DispatchOfferResponse::expiresAt))
                .toList();
    }

    public void declineOffer(UUID offerId, UUID runnerId) {
        DispatchOfferResponse offer = activeOffersById.get(offerId);
        if (offer == null) {
            throw DomainException.notFound("Dispatch offer not found or expired");
        }
        if (!offer.runnerId().equals(runnerId)) {
            throw DomainException.forbidden("Cannot decline another courier's offer");
        }

        activeOffersById.remove(offerId);
        declinedRunnersByOrderId
                .computeIfAbsent(offer.orderId(), ignored -> ConcurrentHashMap.newKeySet())
                .add(runnerId);

        boolean remainingOffersForOrder = activeOffersById.values().stream()
                .anyMatch(active -> active.orderId().equals(offer.orderId()));
        if (!remainingOffersForOrder) {
            OrderReadyForDispatchEvent orderEvent = openOrdersById.get(offer.orderId());
            if (orderEvent != null) {
                dispatchWave(orderEvent);
            }
        }
    }

    private void purgeExpiredOffers() {
        Instant now = clock.instant();
        activeOffersById.values().removeIf(offer -> !offer.expiresAt().isAfter(now));
    }
}
