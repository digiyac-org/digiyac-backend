package com.digiyac.core.dispatch.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderCancelledEvent;
import com.digiyac.core.delivery.event.OrderDeliveredEvent;
import com.digiyac.core.delivery.event.OrderDisputedEvent;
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
import com.digiyac.core.geo.CourierTelemetry;
import com.digiyac.core.geo.CourierTelemetryPort;
import com.digiyac.core.geo.EtaCalculator;
import com.digiyac.core.geo.NearbyRunner;
import com.digiyac.core.geo.RunnerPresencePort;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.RunnerEligibility;
import com.digiyac.core.identity.RunnerKycRevokedEvent;
import com.digiyac.core.identity.TransportMode;
import com.digiyac.core.wallet.WalletFacade;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

@Service
public class DispatchService {

    private static final Logger log = LoggerFactory.getLogger(DispatchService.class);
    private static final String DEFAULT_CURRENCY = "GHS";
    private static final double DEFAULT_SEARCH_RADIUS_METERS = 15_000.0;
    private static final double FOOT_MAX_ROUTE_METERS = 1_500.0;
    private static final double BICYCLE_MAX_ROUTE_METERS = 4_000.0;
    private static final int CANDIDATE_POOL_LIMIT = 15;
    private static final int WAVE_SIZE = 3;
    private static final long OFFER_TTL_SECONDS = 20L;
    static final int MAX_TELEMETRY_PINGS_PER_MINUTE = 30;
    private static final long RATE_LIMIT_WINDOW_MILLIS = 60_000L;
    private static final int MAX_TRACKED_RUNNERS = 10_000;
    private static final long TERMINAL_GUARD_TTL_SECONDS = 300L;
    private static final long RELEASE_TELEMETRY_GUARD_TTL_SECONDS = 30L;
    private static final int MAX_TERMINAL_GUARDS = 10_000;

    private final IdentityFacade identityFacade;
    private final WalletFacade walletFacade;
    private final RunnerPresencePort runnerPresencePort;
    private final DeliveryDispatchPort deliveryDispatchPort;
    private final DispatchOfferPublisher offerPublisher;
    private final Supplier<CourierTelemetryPort> courierTelemetryPortSupplier;
    private final Supplier<TrackingTelemetryPublisher> trackingTelemetryPublisherSupplier;
    private final long heartbeatTtlSeconds;
    private final Clock clock;

    private final Map<UUID, DispatchOfferResponse> activeOffersById = new ConcurrentHashMap<>();
    private final Map<UUID, OrderReadyForDispatchEvent> openOrdersById = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> declinedRunnersByOrderId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Deque<Long>> telemetryRateBuckets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Instant> recentlyTerminatedOrders = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Instant> recentlyReleasedRunnerOrders = new ConcurrentHashMap<>();

    @Autowired
    public DispatchService(
            IdentityFacade identityFacade,
            WalletFacade walletFacade,
            RunnerPresencePort runnerPresencePort,
            DeliveryDispatchPort deliveryDispatchPort,
            DispatchOfferPublisher offerPublisher,
            ObjectProvider<CourierTelemetryPort> courierTelemetryPortProvider,
            ObjectProvider<TrackingTelemetryPublisher> trackingTelemetryPublisherProvider,
            @Value("${digiyac.dispatch.heartbeat-ttl-seconds:90}") long heartbeatTtlSeconds
    ) {
        this(
                identityFacade,
                walletFacade,
                runnerPresencePort,
                deliveryDispatchPort,
                offerPublisher,
                () -> courierTelemetryPortProvider != null ? courierTelemetryPortProvider.getIfAvailable() : null,
                () -> trackingTelemetryPublisherProvider != null ? trackingTelemetryPublisherProvider.getIfAvailable() : null,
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
        this(
                identityFacade,
                walletFacade,
                runnerPresencePort,
                deliveryDispatchPort,
                offerPublisher,
                () -> null,
                () -> null,
                heartbeatTtlSeconds,
                clock
        );
    }

    public DispatchService(
            IdentityFacade identityFacade,
            WalletFacade walletFacade,
            RunnerPresencePort runnerPresencePort,
            DeliveryDispatchPort deliveryDispatchPort,
            DispatchOfferPublisher offerPublisher,
            CourierTelemetryPort courierTelemetryPort,
            TrackingTelemetryPublisher trackingTelemetryPublisher,
            long heartbeatTtlSeconds,
            Clock clock
    ) {
        this(
                identityFacade,
                walletFacade,
                runnerPresencePort,
                deliveryDispatchPort,
                offerPublisher,
                () -> courierTelemetryPort,
                () -> trackingTelemetryPublisher,
                heartbeatTtlSeconds,
                clock
        );
    }

    private DispatchService(
            IdentityFacade identityFacade,
            WalletFacade walletFacade,
            RunnerPresencePort runnerPresencePort,
            DeliveryDispatchPort deliveryDispatchPort,
            DispatchOfferPublisher offerPublisher,
            Supplier<CourierTelemetryPort> courierTelemetryPortSupplier,
            Supplier<TrackingTelemetryPublisher> trackingTelemetryPublisherSupplier,
            long heartbeatTtlSeconds,
            Clock clock
    ) {
        this.identityFacade = identityFacade;
        this.walletFacade = walletFacade;
        this.runnerPresencePort = runnerPresencePort;
        this.deliveryDispatchPort = deliveryDispatchPort;
        this.offerPublisher = offerPublisher;
        this.courierTelemetryPortSupplier = courierTelemetryPortSupplier;
        this.trackingTelemetryPublisherSupplier = trackingTelemetryPublisherSupplier;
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
        return updateRunnerLocation(runnerId, request, true);
    }

    public RunnerPresenceResponse heartbeat(UUID runnerId, RunnerPresenceRequest request) {
        return updateRunnerLocation(runnerId, request, true);
    }

    public RunnerPresenceResponse recordTelemetry(UUID runnerId, RunnerPresenceRequest request) {
        return updateRunnerLocation(runnerId, request, false);
    }

    private RunnerPresenceResponse updateRunnerLocation(
            UUID runnerId,
            RunnerPresenceRequest request,
            boolean triggerWaveDispatch
    ) {
        if (request == null || request.lat() == null || request.lng() == null) {
            throw new IllegalArgumentException("Latitude and longitude are required");
        }
        EtaCalculator.validateFiniteCoordinates(request.lat(), request.lng());
        enforceRunnerTelemetryRateLimit(runnerId);

        RunnerEligibility eligibility = identityFacade.verifyEligibleRunner(runnerId, request.universityId());
        if (triggerWaveDispatch) {
            runnerPresencePort.markOnline(request.universityId(), runnerId, request.lat(), request.lng());
        } else {
            try {
                runnerPresencePort.markOnline(request.universityId(), runnerId, request.lat(), request.lng());
            } catch (RuntimeException ex) {
                log.warn("Redis presence refresh failed during telemetry for runner {}: {}", runnerId, ex.getMessage());
            }
        }

        Instant now = clock.instant();
        String transportMode = eligibility != null && eligibility.transportMode() != null
                ? eligibility.transportMode().name()
                : null;
        CourierTelemetry telemetry = new CourierTelemetry(
                request.lat(),
                request.lng(),
                EtaCalculator.normalizeHeading(request.headingDegrees()),
                EtaCalculator.normalizeSpeed(request.speedMps()),
                transportMode,
                now
        );

        CourierTelemetryPort telemetryPort = courierTelemetryPortSupplier.get();
        if (telemetryPort != null) {
            telemetryPort.recordTelemetry(runnerId, telemetry);
        }

        List<ActiveRunnerOrderView> activeOrders = deliveryDispatchPort.findActiveOrdersForRunner(runnerId);
        broadcastTelemetryToActiveOrders(activeOrders, telemetry, now);

        boolean cashBlocked = walletFacade.isCourierBlockedFromCashOrders(runnerId, DEFAULT_CURRENCY);
        if (triggerWaveDispatch) {
            dispatchSearchingOrdersForUniversity(request.universityId());
        }
        return new RunnerPresenceResponse(
                runnerId,
                request.universityId(),
                true,
                cashBlocked,
                now.plusSeconds(heartbeatTtlSeconds)
        );
    }

    private void enforceRunnerTelemetryRateLimit(UUID runnerId) {
        long now = clock.millis();
        long cutoff = now - RATE_LIMIT_WINDOW_MILLIS;

        if (telemetryRateBuckets.size() >= MAX_TRACKED_RUNNERS && !telemetryRateBuckets.containsKey(runnerId)) {
            for (UUID key : telemetryRateBuckets.keySet()) {
                telemetryRateBuckets.computeIfPresent(key, (k, deque) -> {
                    while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                        deque.pollFirst();
                    }
                    return deque.isEmpty() ? null : deque;
                });
            }
            if (telemetryRateBuckets.size() >= MAX_TRACKED_RUNNERS) {
                throw new DomainException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Too many location updates; please slow down"
                );
            }
        }

        AtomicBoolean allowed = new AtomicBoolean(false);
        telemetryRateBuckets.compute(runnerId, (key, existing) -> {
            Deque<Long> timestamps = existing != null ? existing : new ArrayDeque<>();
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() < MAX_TELEMETRY_PINGS_PER_MINUTE) {
                timestamps.addLast(now);
                allowed.set(true);
            }
            return timestamps.isEmpty() ? null : timestamps;
        });

        if (!allowed.get()) {
            throw new DomainException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Too many location updates; please slow down"
            );
        }
    }

    private void broadcastTelemetryToActiveOrders(
            List<ActiveRunnerOrderView> activeOrders,
            CourierTelemetry telemetry,
            Instant now
    ) {
        TrackingTelemetryPublisher publisher = trackingTelemetryPublisherSupplier.get();
        if (publisher == null || activeOrders == null || activeOrders.isEmpty()) {
            return;
        }
        evictExpiredTerminalGuards(now);
        for (ActiveRunnerOrderView order : activeOrders) {
            if (!order.isLiveTrackingActive()
                    || recentlyTerminatedOrders.containsKey(order.orderId())
                    || isRecentlyReleasedForRunner(order.orderId(), order.runnerId(), now)) {
                continue;
            }
            EtaCalculator.EtaEstimate estimate = order.estimateEta(telemetry, now);
            OrderTrackingUpdateResponse payload = new OrderTrackingUpdateResponse(
                    order.orderId(),
                    order.trackingCode(),
                    order.status(),
                    telemetry.lat(),
                    telemetry.lng(),
                    telemetry.headingDegrees(),
                    telemetry.speedMps(),
                    estimate.distanceRemainingMeters(),
                    estimate.etaMinutes(),
                    estimate.estimatedArrivalAt(),
                    estimate.leg(),
                    now
            );
            publisher.publishTrackingUpdate(order.orderId(), order.requesterId(), payload);
        }
    }

    public RunnerPresenceResponse goOffline(UUID runnerId, UUID universityId) {
        runnerPresencePort.markOffline(universityId, runnerId);
        CourierTelemetryPort telemetryPort = courierTelemetryPortSupplier.get();
        if (telemetryPort != null) {
            telemetryPort.clearTelemetry(runnerId);
        }
        activeOffersById.values().removeIf(offer -> offer.runnerId().equals(runnerId));
        return new RunnerPresenceResponse(runnerId, universityId, false, false, null);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderReadyForDispatch(OrderReadyForDispatchEvent event) {
        if (event == null || event.orderId() == null || recentlyTerminatedOrders.containsKey(event.orderId())) {
            return;
        }
        openOrdersById.put(event.orderId(), event);
        declinedRunnersByOrderId.putIfAbsent(event.orderId(), ConcurrentHashMap.newKeySet());
        dispatchWave(event);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderAssigned(OrderAssignedEvent event) {
        if (event == null || event.orderId() == null) {
            return;
        }
        clearOrder(event.orderId());
        if (event.runnerId() != null) {
            recentlyReleasedRunnerOrders.remove(releaseGuardKey(event.orderId(), event.runnerId()));
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderReleasedByRunner(OrderReleasedByRunnerEvent event) {
        if (event == null || event.orderId() == null) {
            return;
        }
        Instant now = clock.instant();
        evictExpiredTerminalGuards(now);
        if (recentlyTerminatedOrders.containsKey(event.orderId())) {
            return;
        }
        activeOffersById.values().removeIf(offer -> offer.orderId().equals(event.orderId()));
        if (event.runnerId() != null) {
            declinedRunnersByOrderId
                    .computeIfAbsent(event.orderId(), ignored -> ConcurrentHashMap.newKeySet())
                    .add(event.runnerId());
            recordReleaseTelemetryGuard(event.orderId(), event.runnerId(), now);
        }
        if (event.dispatchEvent() != null) {
            openOrdersById.put(event.orderId(), event.dispatchEvent());
            dispatchWave(event.dispatchEvent());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderCancelled(OrderCancelledEvent event) {
        clearOrder(event.orderId());
        recordTerminalOrderGuard(event.orderId(), clock.instant());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderDelivered(OrderDeliveredEvent event) {
        clearOrder(event.orderId());
        recordTerminalOrderGuard(event.orderId(), clock.instant());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderDisputed(OrderDisputedEvent event) {
        clearOrder(event.orderId());
        recordTerminalOrderGuard(event.orderId(), clock.instant());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderTrackingStateChanged(OrderTrackingStateChangedEvent event) {
        if (event == null || event.orderId() == null || event.fulfillmentMode() != FulfillmentMode.ON_DEMAND) {
            return;
        }
        Instant now = clock.instant();
        TrackingTelemetryPublisher publisher = trackingTelemetryPublisherSupplier.get();
        if (event.isTerminal()) {
            clearOrder(event.orderId());
            recordTerminalOrderGuard(event.orderId(), now);
            if (publisher != null) {
                publisher.publishTrackingUpdate(
                        event.orderId(),
                        event.requesterId(),
                        OrderTrackingUpdateResponse.cleared(
                                event.orderId(), event.trackingCode(), event.status(), now)
                );
            }
            return;
        }
        if (event.status() == OrderStatus.SEARCHING_RUNNER) {
            if (publisher != null && !recentlyTerminatedOrders.containsKey(event.orderId())) {
                publisher.publishTrackingUpdate(
                        event.orderId(),
                        event.requesterId(),
                        OrderTrackingUpdateResponse.cleared(
                                event.orderId(), event.trackingCode(), event.status(), now)
                );
            }
            return;
        }
        if (publisher == null || recentlyTerminatedOrders.containsKey(event.orderId())) {
            return;
        }
        ActiveRunnerOrderView view = new ActiveRunnerOrderView(
                event.orderId(),
                event.trackingCode(),
                event.requesterId(),
                event.runnerId(),
                event.fulfillmentMode(),
                event.status(),
                event.pickupLat(),
                event.pickupLng(),
                event.dropoffLat(),
                event.dropoffLng(),
                event.arrivedDropoffAt()
        );
        if (!view.isLiveTrackingActive()) {
            return;
        }
        CourierTelemetryPort telemetryPort = courierTelemetryPortSupplier.get();
        Optional<CourierTelemetry> latest = telemetryPort != null
                ? telemetryPort.findLatestTelemetry(event.runnerId())
                : Optional.empty();
        if (latest.isPresent()
                && latest.get().updatedAt() != null
                && !latest.get().updatedAt().isBefore(now.minusSeconds(heartbeatTtlSeconds))) {
            CourierTelemetry telemetry = latest.get();
            EtaCalculator.EtaEstimate estimate = view.estimateEta(telemetry, now);
            publisher.publishTrackingUpdate(
                    event.orderId(),
                    event.requesterId(),
                    new OrderTrackingUpdateResponse(
                            event.orderId(),
                            event.trackingCode(),
                            event.status(),
                            telemetry.lat(),
                            telemetry.lng(),
                            telemetry.headingDegrees(),
                            telemetry.speedMps(),
                            estimate.distanceRemainingMeters(),
                            estimate.etaMinutes(),
                            estimate.estimatedArrivalAt(),
                            estimate.leg(),
                            telemetry.updatedAt()
                    )
            );
        } else {
            publisher.publishTrackingUpdate(
                    event.orderId(),
                    event.requesterId(),
                    OrderTrackingUpdateResponse.cleared(
                            event.orderId(), event.trackingCode(), event.status(), now)
            );
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRunnerKycRevoked(RunnerKycRevokedEvent event) {
        goOffline(event.runnerUserId(), event.universityId());
    }

    private void recordTerminalOrderGuard(UUID orderId, Instant now) {
        if (orderId == null) {
            return;
        }
        evictExpiredTerminalGuards(now);
        if (recentlyTerminatedOrders.size() >= MAX_TERMINAL_GUARDS) {
            recentlyTerminatedOrders.clear();
        }
        recentlyTerminatedOrders.put(orderId, now);
    }

    private void recordReleaseTelemetryGuard(UUID orderId, UUID runnerId, Instant now) {
        if (orderId == null || runnerId == null) {
            return;
        }
        if (recentlyReleasedRunnerOrders.size() >= MAX_TERMINAL_GUARDS) {
            recentlyReleasedRunnerOrders.clear();
        }
        recentlyReleasedRunnerOrders.put(releaseGuardKey(orderId, runnerId), now);
    }

    private boolean isRecentlyReleasedForRunner(UUID orderId, UUID runnerId, Instant now) {
        if (orderId == null || runnerId == null) {
            return false;
        }
        Instant releasedAt = recentlyReleasedRunnerOrders.get(releaseGuardKey(orderId, runnerId));
        return releasedAt != null && !releasedAt.isBefore(now.minusSeconds(RELEASE_TELEMETRY_GUARD_TTL_SECONDS));
    }

    private static String releaseGuardKey(UUID orderId, UUID runnerId) {
        return orderId + ":" + runnerId;
    }

    private void evictExpiredTerminalGuards(Instant now) {
        Instant cutoff = now.minusSeconds(TERMINAL_GUARD_TTL_SECONDS);
        recentlyTerminatedOrders.entrySet().removeIf(entry -> entry.getValue().isBefore(cutoff));
        Instant releaseCutoff = now.minusSeconds(RELEASE_TELEMETRY_GUARD_TTL_SECONDS);
        recentlyReleasedRunnerOrders.entrySet().removeIf(entry -> entry.getValue().isBefore(releaseCutoff));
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
