package com.digiyac.core.dispatch.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderCancelledEvent;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.delivery.port.DeliveryDispatchPort;
import com.digiyac.core.delivery.port.OpenDispatchOrderView;
import com.digiyac.core.dispatch.dto.DispatchOfferResponse;
import com.digiyac.core.dispatch.dto.RunnerPresenceRequest;
import com.digiyac.core.dispatch.dto.RunnerPresenceResponse;
import com.digiyac.core.geo.NearbyRunner;
import com.digiyac.core.geo.RunnerPresencePort;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.RunnerEligibility;
import com.digiyac.core.identity.RunnerKycRevokedEvent;
import com.digiyac.core.identity.TransportMode;
import com.digiyac.core.wallet.WalletFacade;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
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
    private static final double DEFAULT_SEARCH_RADIUS_METERS = 15_000.0;
    private static final double FOOT_MAX_ROUTE_METERS = 1_500.0;
    private static final double BICYCLE_MAX_ROUTE_METERS = 4_000.0;
    private static final int CANDIDATE_POOL_LIMIT = 15;
    private static final int WAVE_SIZE = 3;
    private static final long OFFER_TTL_SECONDS = 20L;

    private final IdentityFacade identityFacade;
    private final WalletFacade walletFacade;
    private final RunnerPresencePort runnerPresencePort;
    private final DeliveryDispatchPort deliveryDispatchPort;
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
            DeliveryDispatchPort deliveryDispatchPort,
            DispatchOfferPublisher offerPublisher,
            @Value("${digiyac.dispatch.heartbeat-ttl-seconds:90}") long heartbeatTtlSeconds
    ) {
        this(
                identityFacade,
                walletFacade,
                runnerPresencePort,
                deliveryDispatchPort,
                offerPublisher,
                heartbeatTtlSeconds,
                Clock.systemUTC()
        );
    }

    public DispatchService(
            IdentityFacade identityFacade,
            WalletFacade walletFacade,
            RunnerPresencePort runnerPresencePort,
            DeliveryDispatchPort deliveryDispatchPort,
            DispatchOfferPublisher offerPublisher,
            long heartbeatTtlSeconds,
            Clock clock
    ) {
        this.identityFacade = identityFacade;
        this.walletFacade = walletFacade;
        this.runnerPresencePort = runnerPresencePort;
        this.deliveryDispatchPort = deliveryDispatchPort;
        this.offerPublisher = offerPublisher;
        this.heartbeatTtlSeconds = Math.max(15L, heartbeatTtlSeconds);
        this.clock = clock;
    }

    public RunnerPresenceResponse getPresence(UUID runnerId, UUID universityId) {
        boolean online = runnerPresencePort.isOnline(runnerId);
        boolean cashBlocked = walletFacade.isCourierBlockedFromCashOrders(runnerId, DEFAULT_CURRENCY);
        return new RunnerPresenceResponse(
                runnerId,
                universityId,
                online,
                cashBlocked,
                online ? clock.instant().plusSeconds(heartbeatTtlSeconds) : null
        );
    }

    public RunnerPresenceResponse goOnline(UUID runnerId, RunnerPresenceRequest request) {
        identityFacade.verifyEligibleRunner(runnerId, request.universityId());
        runnerPresencePort.markOnline(request.universityId(), runnerId, request.lat(), request.lng());
        boolean cashBlocked = walletFacade.isCourierBlockedFromCashOrders(runnerId, DEFAULT_CURRENCY);
        dispatchSearchingOrdersForUniversity(request.universityId());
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
        clearOrder(event.orderId());
    }

    @EventListener
    public void onOrderCancelled(OrderCancelledEvent event) {
        clearOrder(event.orderId());
    }

    @EventListener
    public void onRunnerKycRevoked(RunnerKycRevokedEvent event) {
        goOffline(event.runnerUserId(), event.universityId());
    }

    @Scheduled(fixedDelayString = "${digiyac.dispatch.wave-sweep-ms:10000}")
    public void sweepOpenOrders() {
        purgeExpiredOffers();
        List<OpenDispatchOrderView> searching = deliveryDispatchPort.findAllSearchingOrders();
        for (OpenDispatchOrderView openOrder : searching) {
            OrderReadyForDispatchEvent event = openOrder.toDispatchEvent();
            openOrdersById.put(event.orderId(), event);
            dispatchWave(event);
        }
    }

    public void dispatchSearchingOrdersForUniversity(UUID universityId) {
        purgeExpiredOffers();
        List<OpenDispatchOrderView> searching = deliveryDispatchPort.findSearchingOrdersByUniversity(universityId);
        for (OpenDispatchOrderView openOrder : searching) {
            OrderReadyForDispatchEvent event = openOrder.toDispatchEvent();
            openOrdersById.put(event.orderId(), event);
            dispatchWave(event);
        }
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

        int remainingSlots = WAVE_SIZE - alreadyOffered.size();
        if (remainingSlots <= 0) {
            return List.of();
        }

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
            if (wave.size() >= remainingSlots) {
                break;
            }
            if (candidate.runnerId().equals(event.requesterId())) {
                continue;
            }
            if (declined.contains(candidate.runnerId()) || alreadyOffered.contains(candidate.runnerId())) {
                continue;
            }
            if (event.paymentMode() == PaymentMode.PAY_ON_DELIVERY
                    && walletFacade.isCourierBlockedFromCashOrders(candidate.runnerId(), DEFAULT_CURRENCY)) {
                continue;
            }
            if (!isRunnerTransportEligible(candidate.runnerId(), event.universityId(), event.routeDistanceMeters())) {
                continue;
            }

            DispatchOfferResponse offer = new DispatchOfferResponse(
                    UUID.randomUUID(),
                    event.orderId(),
                    event.trackingCode(),
                    event.universityId(),
                    candidate.runnerId(),
                    event.pickupLabel(),
                    event.dropoffLabel(),
                    event.packageDescription(),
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

        OrderReadyForDispatchEvent orderEvent = openOrdersById.get(offer.orderId());
        if (orderEvent != null) {
            dispatchWave(orderEvent);
        }
    }

    private boolean isRunnerTransportEligible(UUID runnerId, UUID universityId, double routeDistanceMeters) {
        try {
            RunnerEligibility eligibility = identityFacade.verifyEligibleRunner(runnerId, universityId);
            return isTransportModeAllowed(eligibility.transportMode(), routeDistanceMeters);
        } catch (DomainException ex) {
            return false;
        }
    }

    public static boolean isTransportModeAllowed(TransportMode mode, double routeDistanceMeters) {
        if (routeDistanceMeters <= FOOT_MAX_ROUTE_METERS) {
            return true;
        }
        if (routeDistanceMeters <= BICYCLE_MAX_ROUTE_METERS) {
            return mode != TransportMode.FOOT;
        }
        return mode == TransportMode.SCOOTER || mode == TransportMode.BIKE;
    }

    private void clearOrder(UUID orderId) {
        openOrdersById.remove(orderId);
        declinedRunnersByOrderId.remove(orderId);
        activeOffersById.values().removeIf(offer -> offer.orderId().equals(orderId));
    }

    private void purgeExpiredOffers() {
        Instant now = clock.instant();
        activeOffersById.values().removeIf(offer -> !offer.expiresAt().isAfter(now));
    }
}
