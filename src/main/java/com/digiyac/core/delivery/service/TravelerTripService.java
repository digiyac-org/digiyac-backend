package com.digiyac.core.delivery.service;

import com.digiyac.core.common.DomainException;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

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
    private final Clock clock;

    @Autowired
    public TravelerTripService(
            TravelerTripRepository tripRepository,
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            PasswordEncoder passwordEncoder
    ) {
        this(tripRepository, orderRepository, identityFacade, passwordEncoder, Clock.systemUTC());
    }

    public TravelerTripService(
            TravelerTripRepository tripRepository,
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            PasswordEncoder passwordEncoder,
            Clock clock
    ) {
        this.tripRepository = tripRepository;
        this.orderRepository = orderRepository;
        this.identityFacade = identityFacade;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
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
                .map(this::toResponseWithTravelerName)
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

    private TravelerTripResponse toResponseWithTravelerName(TravelerTripEntity entity) {
        String name = "Verified Traveler";
        try {
            UserSummary user = identityFacade.requireActiveUser(entity.getTravelerUserId());
            if (user != null && user.fullName() != null && !user.fullName().isBlank()) {
                name = user.fullName();
            }
        } catch (RuntimeException ignored) {
            // fallback display name if user lookup fails
        }
        return TravelerTripResponse.from(entity, name);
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
