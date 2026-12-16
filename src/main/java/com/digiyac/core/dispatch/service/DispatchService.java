package com.digiyac.core.dispatch.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.dispatch.CourierAvailability;
import com.digiyac.core.dispatch.OfferStatus;
import com.digiyac.core.dispatch.dto.DispatchOfferResponse;
import com.digiyac.core.dispatch.entity.DispatchAttemptEntity;
import com.digiyac.core.dispatch.entity.DispatchEventEntity;
import com.digiyac.core.dispatch.entity.DispatchOfferEntity;
import com.digiyac.core.dispatch.repository.DispatchAttemptRepository;
import com.digiyac.core.dispatch.repository.DispatchEventRepository;
import com.digiyac.core.dispatch.repository.DispatchOfferRepository;
import com.digiyac.core.geo.CourierLocationService;
import com.digiyac.core.geo.NearbyCourierService;
import com.digiyac.core.identity.IdentityFacade;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class DispatchService {

    private final DeliveryOrderRepository deliveryOrderRepository;
    private final DispatchAttemptRepository attemptRepository;
    private final DispatchOfferRepository offerRepository;
    private final DispatchEventRepository eventRepository;
    private final NearbyCourierService nearbyCourierService;
    private final CourierLocationService courierLocationService;
    private final IdentityFacade identityFacade;
    private final double initialRadiusMeters;
    private final double radiusExpansionMeters;
    private final double maxRadiusMeters;
    private final int couriersPerWave;
    private final int maxAttempts;
    private final long offerWindowSeconds;

    public DispatchService(
            DeliveryOrderRepository deliveryOrderRepository,
            DispatchAttemptRepository attemptRepository,
            DispatchOfferRepository offerRepository,
            DispatchEventRepository eventRepository,
            NearbyCourierService nearbyCourierService,
            CourierLocationService courierLocationService,
            IdentityFacade identityFacade,
            @Value("${digiyac.dispatch.initial-radius-meters:3000}") double initialRadiusMeters,
            @Value("${digiyac.dispatch.radius-expansion-meters:3000}") double radiusExpansionMeters,
            @Value("${digiyac.dispatch.max-radius-meters:15000}") double maxRadiusMeters,
            @Value("${digiyac.dispatch.couriers-per-wave:3}") int couriersPerWave,
            @Value("${digiyac.dispatch.max-attempts:5}") int maxAttempts,
            @Value("${digiyac.dispatch.offer-window-seconds:20}") long offerWindowSeconds
    ) {
        this.deliveryOrderRepository = deliveryOrderRepository;
        this.attemptRepository = attemptRepository;
        this.offerRepository = offerRepository;
        this.eventRepository = eventRepository;
        this.nearbyCourierService = nearbyCourierService;
        this.courierLocationService = courierLocationService;
        this.identityFacade = identityFacade;
        this.initialRadiusMeters = initialRadiusMeters;
        this.radiusExpansionMeters = radiusExpansionMeters;
        this.maxRadiusMeters = maxRadiusMeters;
        this.couriersPerWave = couriersPerWave;
        this.maxAttempts = maxAttempts;
        this.offerWindowSeconds = offerWindowSeconds;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onDeliveryReady(OrderReadyForDispatchEvent event) {
        dispatchDelivery(event.orderId());
    }

    @Transactional
    public void dispatchDelivery(UUID deliveryId) {
        DeliveryOrderEntity delivery = deliveryOrderRepository.findByIdForUpdate(deliveryId)
                .orElseThrow(() -> DomainException.notFound("Delivery order not found"));
        if (delivery.getStatus() != OrderStatus.SEARCHING_RUNNER) {
            eventRepository.save(new DispatchEventEntity(
                    deliveryId, null, null, "DISPATCH_CANCELLED",
                    "Delivery is no longer searching for a courier"));
            return;
        }

        int nextAttemptNumber = attemptRepository.findByDeliveryIdOrderByAttemptNumberDesc(deliveryId)
                .stream().findFirst()
                .map(attempt -> attempt.getAttemptNumber() + 1)
                .orElse(1);
        if (nextAttemptNumber > maxAttempts) {
            eventRepository.save(new DispatchEventEntity(
                    deliveryId, null, null, "DISPATCH_EXHAUSTED",
                    "Maximum dispatch attempts reached"));
            return;
        }

        double radius = Math.min(
                initialRadiusMeters + (radiusExpansionMeters * (nextAttemptNumber - 1)),
                maxRadiusMeters
        );
        int waveNumber = (nextAttemptNumber - 1) / Math.max(1, couriersPerWave) + 1;

        DispatchAttemptEntity attempt = new DispatchAttemptEntity(
                deliveryId, waveNumber, nextAttemptNumber, radius);
        DispatchAttemptEntity savedAttempt = attemptRepository.save(attempt);

        List<UUID> candidates = nearbyCourierService.findEligible(
                delivery.getUniversityId(),
                delivery.getPickupLat(),
                delivery.getPickupLng(),
                radius,
                delivery.getPaymentMode(),
                delivery.getCurrency()
        );

        if (candidates.isEmpty()) {
            savedAttempt.complete("No eligible courier found; retry may expand radius");
            attemptRepository.save(savedAttempt);
            eventRepository.save(new DispatchEventEntity(
                    deliveryId, null, null, "DISPATCH_NO_CANDIDATES",
                    "No eligible couriers within " + (long) radius + " metres"));
            return;
        }

        int created = 0;
        for (UUID courierId : candidates.stream().limit(couriersPerWave).toList()) {
            if (offerRepository.existsByDeliveryIdAndCourierIdAndStatus(
                    deliveryId, courierId, OfferStatus.PENDING)) {
                continue;
            }
            DispatchOfferEntity offer = new DispatchOfferEntity(
                    deliveryId,
                    courierId,
                    savedAttempt.getId(),
                    waveNumber,
                    nextAttemptNumber,
                    Instant.now().plusSeconds(offerWindowSeconds)
            );
            DispatchOfferEntity saved = offerRepository.save(offer);
            eventRepository.save(new DispatchEventEntity(
                    deliveryId, courierId, saved.getId(), "OFFER_CREATED",
                    "Dispatch wave " + waveNumber));
            created++;
        }
        savedAttempt.complete(created == 0 ? "No new offers created" : "Offers created");
        attemptRepository.save(savedAttempt);
    }

    public List<DispatchOfferResponse> listOffers(UUID courierId) {
        return offerRepository.findByCourierIdOrderByCreatedAtDesc(courierId).stream()
                .map(DispatchOfferResponse::from)
                .toList();
    }

    public DispatchOfferResponse getOffer(UUID courierId, UUID offerId) {
        DispatchOfferEntity offer = offerRepository.findById(offerId)
                .orElseThrow(() -> DomainException.notFound("Dispatch offer not found"));
        if (!offer.getCourierId().equals(courierId)) {
            throw DomainException.forbidden("This dispatch offer belongs to another courier");
        }
        return DispatchOfferResponse.from(offer);
    }

    @Transactional
    public DispatchOfferResponse rejectOffer(UUID courierId, UUID offerId) {
        DispatchOfferEntity offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> DomainException.notFound("Dispatch offer not found"));
        if (!offer.getCourierId().equals(courierId)) {
            throw DomainException.forbidden("This dispatch offer belongs to another courier");
        }
        if (!offer.isPending()) {
            throw DomainException.conflict("Dispatch offer is no longer pending");
        }
        if (Instant.now().isAfter(offer.getExpiresAt())) {
            offer.expire();
            offerRepository.save(offer);
            throw DomainException.conflict("Dispatch offer has expired");
        }
        offer.reject();
        DispatchOfferEntity saved = offerRepository.save(offer);
        eventRepository.save(new DispatchEventEntity(
                offer.getDeliveryId(), courierId, offerId, "OFFER_REJECTED", null));
        dispatchDelivery(offer.getDeliveryId());
        return DispatchOfferResponse.from(saved);
    }

    @Transactional
    public DispatchOfferResponse acceptOffer(UUID courierId, UUID offerId) {
        DispatchOfferEntity offer = offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> DomainException.notFound("Dispatch offer not found"));
        if (!offer.getCourierId().equals(courierId)) {
            throw DomainException.forbidden("This dispatch offer belongs to another courier");
        }
        if (!offer.isPending()) {
            throw DomainException.conflict("Dispatch offer is no longer pending");
        }
        if (Instant.now().isAfter(offer.getExpiresAt())) {
            offer.expire();
            offerRepository.save(offer);
            throw DomainException.conflict("Dispatch offer has expired");
        }

        DeliveryOrderEntity delivery = deliveryOrderRepository.findByIdForUpdate(offer.getDeliveryId())
                .orElseThrow(() -> DomainException.notFound("Delivery order not found"));
        if (delivery.getStatus() != OrderStatus.SEARCHING_RUNNER) {
            throw DomainException.conflict("Delivery is already assigned or no longer searching");
        }

        identityFacade.verifyEligibleRunner(courierId, delivery.getUniversityId());
        boolean hasActiveDelivery = deliveryOrderRepository
                .findByRunnerIdAndStatusInOrderByCreatedAtDesc(
                        courierId,
                        List.of(
                                OrderStatus.ASSIGNED,
                                OrderStatus.ARRIVED_PICKUP,
                                OrderStatus.IN_TRANSIT
                        ))
                .stream().findAny().isPresent();
        if (hasActiveDelivery) {
            throw DomainException.conflict("Courier already has an active delivery");
        }
        if (courierLocationService.getAvailabilityStatus(courierId) != CourierAvailability.AVAILABLE
                || !courierLocationService.isHeartbeatActive(courierId)) {
            throw DomainException.conflict("Courier is no longer available");
        }

        delivery.assignRunner(courierId);
        deliveryOrderRepository.save(delivery);
        offer.accept();
        DispatchOfferEntity savedOffer = offerRepository.save(offer);

        for (DispatchOfferEntity pending : offerRepository
                .findByDeliveryIdAndStatus(delivery.getId(), OfferStatus.PENDING)) {
            if (!pending.getId().equals(savedOffer.getId())) {
                pending.cancel();
                offerRepository.save(pending);
            }
        }

        courierLocationService.setBusy(courierId);
        eventRepository.save(new DispatchEventEntity(
                delivery.getId(), courierId, savedOffer.getId(),
                "COURIER_ASSIGNED", "Courier accepted dispatch offer"));
        return DispatchOfferResponse.from(savedOffer);
    }

    @Transactional
    public DispatchOfferResponse acceptByDelivery(UUID courierId, UUID deliveryId) {
        DispatchOfferEntity offer = offerRepository
                .findByDeliveryIdAndCourierIdAndStatus(
                        deliveryId, courierId, OfferStatus.PENDING)
                .orElseThrow(() -> DomainException.conflict(
                        "No pending dispatch offer exists for this delivery"));
        return acceptOffer(courierId, offer.getId());
    }

    @Scheduled(fixedDelayString = "${digiyac.dispatch.expiration-scan-ms:5000}")
    @Transactional
    public void expireAndRetryOffers() {
        List<DispatchOfferEntity> expired = offerRepository.findByStatusAndExpiresAtBefore(
                OfferStatus.PENDING, Instant.now());
        for (DispatchOfferEntity offer : expired) {
            offer.expire();
            offerRepository.save(offer);
            eventRepository.save(new DispatchEventEntity(
                    offer.getDeliveryId(), offer.getCourierId(), offer.getId(),
                    "OFFER_EXPIRED", null));
            dispatchDelivery(offer.getDeliveryId());
        }
    }
}
