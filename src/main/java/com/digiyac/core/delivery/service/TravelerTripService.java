package com.digiyac.core.delivery.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.TravelerTripStatus;
import com.digiyac.core.delivery.dto.BookCorridorTripRequest;
import com.digiyac.core.delivery.dto.CreateTravelerTripRequest;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.dto.OrderCreatedResponse;
import com.digiyac.core.delivery.dto.TravelerTripResponse;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import com.digiyac.core.delivery.entity.TravelerTripEntity;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.delivery.repository.TravelerTripRepository;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserSummary;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

@Service
@Transactional(readOnly = true)
public class TravelerTripService {

    private static final int DEFAULT_COMMISSION_BPS = 2000;
    private static final String DEFAULT_CURRENCY = "GHS";
    private static final String TRACKING_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final TravelerTripRepository tripRepository;
    private final DeliveryOrderRepository orderRepository;
    private final IdentityFacade identityFacade;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate requiresNewTransactionTemplate;
    private final long paymentTimeoutMinutes;
    private final Clock clock;

    public TravelerTripService(
            TravelerTripRepository tripRepository,
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            PasswordEncoder passwordEncoder
    ) {
        this(tripRepository, orderRepository, identityFacade, passwordEncoder, null, 30L, Clock.systemUTC());
    }

    public TravelerTripService(
            TravelerTripRepository tripRepository,
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            PasswordEncoder passwordEncoder,
            Clock clock
    ) {
        this(tripRepository, orderRepository, identityFacade, passwordEncoder, null, 30L, clock);
    }

    public TravelerTripService(
            TravelerTripRepository tripRepository,
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            PasswordEncoder passwordEncoder,
            long paymentTimeoutMinutes,
            Clock clock
    ) {
        this(tripRepository, orderRepository, identityFacade, passwordEncoder, null, paymentTimeoutMinutes, clock);
    }

    @Autowired
    public TravelerTripService(
            TravelerTripRepository tripRepository,
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            PasswordEncoder passwordEncoder,
            PlatformTransactionManager transactionManager,
            @Value("${digiyac.dispatch.payment-timeout-minutes:30}") long paymentTimeoutMinutes
    ) {
        this(
                tripRepository,
                orderRepository,
                identityFacade,
                passwordEncoder,
                requiresNewTemplate(transactionManager),
                paymentTimeoutMinutes,
                Clock.systemUTC()
        );
    }

    private TravelerTripService(
            TravelerTripRepository tripRepository,
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            PasswordEncoder passwordEncoder,
            TransactionTemplate requiresNewTransactionTemplate,
            long paymentTimeoutMinutes,
            Clock clock
    ) {
        this.tripRepository = tripRepository;
        this.orderRepository = orderRepository;
        this.identityFacade = identityFacade;
        this.passwordEncoder = passwordEncoder;
        this.requiresNewTransactionTemplate = requiresNewTransactionTemplate;
        this.paymentTimeoutMinutes = Math.max(1L, paymentTimeoutMinutes);
        this.clock = clock;
    }

    private static TransactionTemplate requiresNewTemplate(PlatformTransactionManager transactionManager) {
        if (transactionManager == null) {
            return null;
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    public List<TravelerTripResponse> searchOpenTrips(String originCity, String destinationCity) {
        Instant now = clock.instant();
        List<TravelerTripEntity> trips = (originCity != null && !originCity.isBlank()
                && destinationCity != null && !destinationCity.isBlank())
                ? tripRepository.findByOriginCityIgnoreCaseAndDestinationCityIgnoreCaseAndStatusAndAvailableSlotsGreaterThanAndDepartureAtAfterOrderByDepartureAtAsc(
                originCity.trim(), destinationCity.trim(), TravelerTripStatus.OPEN, 0, now)
                : tripRepository.findByStatusAndAvailableSlotsGreaterThanAndDepartureAtAfterOrderByDepartureAtAsc(
                TravelerTripStatus.OPEN, 0, now);

        return trips.stream()
                .map(this::toActivePublicTripResponse)
                .flatMap(Optional::stream)
                .toList();
    }

    public List<TravelerTripResponse> myTrips(UUID travelerUserId) {
        return tripRepository.findByTravelerUserIdOrderByDepartureAtDesc(travelerUserId).stream()
                .map(this::toResponseWithTravelerName)
                .toList();
    }

    @Transactional
    public TravelerTripResponse createTrip(UUID travelerUserId, CreateTravelerTripRequest request) {
        identityFacade.verifyEligibleRunner(travelerUserId, request.universityId());

        String origin = request.originCity().trim();
        String destination = request.destinationCity().trim();
        if (origin.equalsIgnoreCase(destination)) {
            throw new IllegalArgumentException("Origin and destination cities must be different");
        }
        if (!request.departureAt().isAfter(clock.instant())) {
            throw new IllegalArgumentException("Departure time must be in the future");
        }
        if (!request.maxParcelSize().isFeeWithinBand(request.askingFeeMinor())) {
            throw new IllegalArgumentException(String.format(
                    "Asking fee must be within GH₵%.2f - GH₵%.2f for %s",
                    request.maxParcelSize().minAllowedFeeMinor() / 100.0,
                    request.maxParcelSize().maxAllowedFeeMinor() / 100.0,
                    request.maxParcelSize().name()
            ));
        }

        TravelerTripEntity entity = new TravelerTripEntity(
                travelerUserId,
                request.universityId(),
                origin,
                destination,
                request.meetingPoint().trim(),
                request.dropoffPoint().trim(),
                request.departureAt(),
                request.maxParcelSize(),
                request.totalSlots(),
                request.askingFeeMinor(),
                DEFAULT_CURRENCY,
                request.transportNote() != null ? request.transportNote().trim() : null
        );
        TravelerTripEntity saved = tripRepository.save(entity);
        return toResponseWithTravelerName(saved);
    }

    @Transactional
    public OrderCreatedResponse bookTrip(UUID tripId, UUID senderUserId, BookCorridorTripRequest request) {
        identityFacade.requireActiveUser(senderUserId);
        if (!request.prohibitedItemsConfirmed()) {
            throw new IllegalArgumentException("Prohibited items attestation is required");
        }

        TravelerTripEntity trip = tripRepository.findById(tripId)
                .orElseThrow(() -> DomainException.notFound("Traveler trip not found"));
        if (senderUserId.equals(trip.getTravelerUserId())) {
            throw DomainException.forbidden("You cannot book a parcel slot on your own trip");
        }
        if (!trip.getDepartureAt().isAfter(clock.instant())) {
            throw DomainException.conflict("This traveler trip has already departed");
        }
        if (!request.parcelSize().fitsInside(trip.getMaxParcelSize())) {
            throw new IllegalArgumentException(
                    "Parcel size " + request.parcelSize() + " exceeds traveler limit " + trip.getMaxParcelSize()
            );
        }

        trip.reserveSlot();
        tripRepository.save(trip);

        String trackingCode = generateTrackingCode();
        String pickupCode = generateFourDigitPin();
        String deliveryOtp = generateFourDigitPin();

        DeliveryOrderEntity order = new DeliveryOrderEntity(
                trackingCode,
                trip.getUniversityId(),
                senderUserId,
                null,
                null,
                trip.getOriginCity() + " · " + trip.getMeetingPoint(),
                trip.getDestinationCity() + " · " + trip.getDropoffPoint(),
                4.9091148,
                -1.7564459,
                4.9091148,
                -1.7564459,
                request.receiverName().trim(),
                request.receiverPhone().trim().replaceAll("\\s+", ""),
                request.packageDescription().trim(),
                PaymentMode.ESCROW,
                trip.getCurrency(),
                trip.getAskingFeeMinor(),
                DEFAULT_COMMISSION_BPS,
                passwordEncoder.encode(pickupCode),
                passwordEncoder.encode(deliveryOtp)
        );
        order.attachCorridorTrip(trip.getId(), request.parcelSize(), trip.getTravelerUserId());
        order.recordProhibitedItemsAttestation(senderUserId, clock.instant());
        DeliveryOrderEntity savedOrder = orderRepository.save(order);

        return new OrderCreatedResponse(DeliveryOrderResponse.from(savedOrder), pickupCode, deliveryOtp);
    }

    @Transactional
    public TravelerTripResponse cancelTrip(UUID tripId, UUID travelerUserId) {
        TravelerTripEntity trip = tripRepository.findById(tripId)
                .orElseThrow(() -> DomainException.notFound("Traveler trip not found"));
        if (!trip.getTravelerUserId().equals(travelerUserId)) {
            throw DomainException.forbidden("Only the traveler who posted this trip can cancel it");
        }
        trip.cancel();
        return toResponseWithTravelerName(tripRepository.save(trip));
    }

    @Scheduled(fixedDelayString = "${digiyac.dispatch.expiry-sweep-ms:60000}")
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int expireUnpaidCorridorBookings() {
        Instant cutoff = clock.instant().minusSeconds(paymentTimeoutMinutes * 60L);
        List<DeliveryOrderEntity> staleOrders = orderRepository
                .findByFulfillmentModeAndStatusAndCreatedAtBefore(
                        FulfillmentMode.CORRIDOR_TRIP, OrderStatus.AWAITING_PAYMENT, cutoff);

        int expired = 0;
        for (DeliveryOrderEntity candidate : staleOrders) {
            if (expireSingleCorridorBooking(candidate.getId(), cutoff)) {
                expired++;
            }
        }
        return expired;
    }

    private boolean expireSingleCorridorBooking(UUID orderId, Instant cutoff) {
        try {
            return runInRequiresNew(() -> {
                DeliveryOrderEntity fresh = orderRepository.findById(orderId).orElse(null);
                if (fresh == null
                        || fresh.getFulfillmentMode() != FulfillmentMode.CORRIDOR_TRIP
                        || fresh.getStatus() != OrderStatus.AWAITING_PAYMENT
                        || fresh.getCreatedAt() == null
                        || !fresh.getCreatedAt().isBefore(cutoff)) {
                    return false;
                }
                fresh.cancel();
                orderRepository.saveAndFlush(fresh);
                if (fresh.getTravelerTripId() != null) {
                    tripRepository.findById(fresh.getTravelerTripId()).ifPresent(trip -> {
                        trip.releaseSlot();
                        tripRepository.save(trip);
                    });
                }
                return true;
            });
        } catch (ObjectOptimisticLockingFailureException | DomainException ex) {
            return false;
        }
    }

    private boolean runInRequiresNew(BooleanSupplier action) {
        if (requiresNewTransactionTemplate == null) {
            return action.getAsBoolean();
        }
        Boolean result = requiresNewTransactionTemplate.execute(status -> action.getAsBoolean());
        return Boolean.TRUE.equals(result);
    }

    private Optional<TravelerTripResponse> toActivePublicTripResponse(TravelerTripEntity entity) {
        try {
            UserSummary user = identityFacade.requireActiveUser(entity.getTravelerUserId());
            if (user == null || user.suspended()) {
                return Optional.empty();
            }
            return Optional.of(TravelerTripResponse.from(entity, formatPublicTravelerName(user.fullName())));
        } catch (DomainException ex) {
            return Optional.empty();
        }
    }

    private TravelerTripResponse toResponseWithTravelerName(TravelerTripEntity entity) {
        String name = "Verified Traveler";
        try {
            UserSummary user = identityFacade.requireActiveUser(entity.getTravelerUserId());
            if (user != null && user.fullName() != null && !user.fullName().isBlank()) {
                name = formatPublicTravelerName(user.fullName());
            }
        } catch (RuntimeException ignored) {
            // fallback display name if user lookup fails
        }
        return TravelerTripResponse.from(entity, name);
    }

    static String formatPublicTravelerName(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return "Verified Traveler";
        }
        String[] parts = fullName.trim().split("\\s+");
        if (parts.length == 1) {
            return parts[0];
        }
        char lastInitial = Character.toUpperCase(parts[parts.length - 1].charAt(0));
        return parts[0] + " " + lastInitial + ".";
    }

    private static String generateTrackingCode() {
        StringBuilder sb = new StringBuilder("DGY-");
        for (int i = 0; i < 6; i++) {
            sb.append(TRACKING_ALPHABET.charAt(RANDOM.nextInt(TRACKING_ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String generateFourDigitPin() {
        return String.format("%04d", RANDOM.nextInt(10_000));
    }
}
