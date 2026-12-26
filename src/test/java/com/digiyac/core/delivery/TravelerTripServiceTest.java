package com.digiyac.core.delivery;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.delivery.dto.BookCorridorTripRequest;
import com.digiyac.core.delivery.dto.CreateTravelerTripRequest;
import com.digiyac.core.delivery.dto.OrderCreatedResponse;
import com.digiyac.core.delivery.dto.TravelerTripResponse;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import com.digiyac.core.delivery.entity.TravelerTripEntity;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.delivery.repository.TravelerTripRepository;
import com.digiyac.core.delivery.service.TravelerTripService;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.RunnerEligibility;
import com.digiyac.core.identity.TransportMode;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TravelerTripServiceTest {

    private UUID ttuId;
    private UUID travelerId;
    private UUID senderId;
    private Instant now;
    private Map<UUID, TravelerTripEntity> trips;
    private Map<UUID, DeliveryOrderEntity> orders;
    private Set<UUID> suspendedUsers;
    private TravelerTripService service;

    @BeforeEach
    void setUp() {
        ttuId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        travelerId = UUID.randomUUID();
        senderId = UUID.randomUUID();
        now = Instant.parse("2026-12-23T12:00:00Z");
        trips = new HashMap<>();
        orders = new HashMap<>();
        suspendedUsers = new HashSet<>();

        TravelerTripRepository tripRepo = (TravelerTripRepository) Proxy.newProxyInstance(
                TravelerTripRepository.class.getClassLoader(),
                new Class<?>[]{TravelerTripRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        TravelerTripEntity t = (TravelerTripEntity) args[0];
                        if (t.getId() == null) t.setIdForTest(UUID.randomUUID());
                        trips.put(t.getId(), t);
                        yield t;
                    }
                    case "findById" -> Optional.ofNullable(trips.get((UUID) args[0]));
                    case "findByTravelerUserIdOrderByDepartureAtDesc" -> trips.values().stream()
                            .filter(t -> t.getTravelerUserId().equals(args[0]))
                            .toList();
                    case "findByStatusAndAvailableSlotsGreaterThanAndDepartureAtAfterOrderByDepartureAtAsc" ->
                            trips.values().stream()
                                    .filter(t -> t.getStatus() == args[0]
                                            && t.getAvailableSlots() > (int) args[1]
                                            && t.getDepartureAt().isAfter((Instant) args[2]))
                                    .toList();
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        DeliveryOrderRepository orderRepo = (DeliveryOrderRepository) Proxy.newProxyInstance(
                DeliveryOrderRepository.class.getClassLoader(),
                new Class<?>[]{DeliveryOrderRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save", "saveAndFlush" -> {
                        DeliveryOrderEntity o = (DeliveryOrderEntity) args[0];
                        if (o.getId() == null) o.setIdForTest(UUID.randomUUID());
                        orders.put(o.getId(), o);
                        yield o;
                    }
                    case "findById" -> Optional.ofNullable(orders.get((UUID) args[0]));
                    case "findByFulfillmentModeAndStatusAndCreatedAtBefore" -> orders.values().stream()
                            .filter(o -> o.getFulfillmentMode() == args[0]
                                    && o.getStatus() == args[1]
                                    && o.getCreatedAt().isBefore((Instant) args[2]))
                            .toList();
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        IdentityFacade identityFacade = new IdentityFacade() {
            @Override
            public UserSummary requireActiveUser(UUID userId) {
                if (suspendedUsers.contains(userId)) {
                    throw DomainException.forbidden("User account is suspended");
                }
                return new UserSummary(
                        userId, ttuId, userId.equals(travelerId) ? "Kwame Mensah" : "Ama Sender",
                        "+233240000001", "user@example.com", UserRole.CUSTOMER, AccountTier.STANDARD, false
                );
            }

            @Override
            public RunnerEligibility verifyEligibleRunner(UUID runnerId, UUID universityId) {
                return new RunnerEligibility(runnerId, universityId, 1, TransportMode.BIKE);
            }
        };

        service = new TravelerTripService(
                tripRepo,
                orderRepo,
                identityFacade,
                new BCryptPasswordEncoder(),
                30L,
                Clock.fixed(now, ZoneOffset.UTC)
        );
    }

    @Test
    void enforcesThirtyPercentPriceBandOnTripCreation() {
        // SMALL_BOX suggested = 4000 (allowed 2800..5200) -> 7000 must fail
        assertThatThrownBy(() -> service.createTrip(travelerId, new CreateTravelerTripRequest(
                ttuId, "Takoradi", "Accra", "Takoradi VIP Station", "Circle VIP Station",
                now.plusSeconds(7200), ParcelSize.SMALL_BOX, 2, 7_000L, "VIP Bus"
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Asking fee must be within");
    }

    @Test
    void bookingDecrementsSlotsTransitionsToFullAndCreatesEscrowCorridorOrder() {
        TravelerTripResponse trip = service.createTrip(travelerId, new CreateTravelerTripRequest(
                ttuId, "Takoradi", "Accra", "Takoradi VIP Station", "Accra Circle Station",
                now.plusSeconds(7200), ParcelSize.SMALL_BOX, 1, 4_000L, "VIP Bus"
        ));
        assertThat(trip.availableSlots()).isEqualTo(1);
        assertThat(trip.status()).isEqualTo(TravelerTripStatus.OPEN);

        // Oversized parcel rejected
        assertThatThrownBy(() -> service.bookTrip(trip.id(), senderId, new BookCorridorTripRequest(
                "Kwame Accra", "+233249000111", "Large suitcase", ParcelSize.MEDIUM_BAG, true
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceeds traveler limit");

        // Self-booking rejected
        assertThatThrownBy(() -> service.bookTrip(trip.id(), travelerId, new BookCorridorTripRequest(
                "Self", "+233249000111", "Docs", ParcelSize.ENVELOPE, true
        )))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("own trip");

        // Valid booking succeeds -> Escrow order created, trip flips to FULL
        OrderCreatedResponse created = service.bookTrip(trip.id(), senderId, new BookCorridorTripRequest(
                "Kwame Accra", "+233249000111", "Signed contract envelope", ParcelSize.ENVELOPE, true
        ));

        assertThat(created.order().paymentMode()).isEqualTo(PaymentMode.ESCROW);
        assertThat(created.order().deliveryFeeMinor()).isEqualTo(4_000L);
        assertThat(created.order().runnerId()).isEqualTo(travelerId);
        assertThat(created.pickupCode()).hasSize(4);
        assertThat(created.deliveryOtp()).hasSize(4);

        TravelerTripEntity updatedTrip = trips.get(trip.id());
        assertThat(updatedTrip.getAvailableSlots()).isZero();
        assertThat(updatedTrip.getStatus()).isEqualTo(TravelerTripStatus.FULL);

        // Second booking rejected because FULL
        assertThatThrownBy(() -> service.bookTrip(trip.id(), senderId, new BookCorridorTripRequest(
                "Another Receiver", "+233249000222", "Keys", ParcelSize.ENVELOPE, true
        )))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("no available parcel slots");
    }

    @Test
    void searchOpenTripsMinimizesTravelerNameAndExcludesSuspendedTravelers() {
        TravelerTripResponse trip = service.createTrip(travelerId, new CreateTravelerTripRequest(
                ttuId, "Takoradi", "Accra", "Takoradi VIP", "Circle VIP",
                now.plusSeconds(7200), ParcelSize.SMALL_BOX, 2, 4_000L, "VIP"
        ));
        assertThat(trip.travelerName()).isEqualTo("Kwame M.");
        assertThat(service.searchOpenTrips(null, null))
                .singleElement()
                .extracting(TravelerTripResponse::travelerName)
                .isEqualTo("Kwame M.");

        suspendedUsers.add(travelerId);
        assertThat(service.searchOpenTrips(null, null)).isEmpty();
    }

    @Test
    void expireUnpaidCorridorBookingsCancelsOrderAndReleasesSlot() {
        TravelerTripResponse trip = service.createTrip(travelerId, new CreateTravelerTripRequest(
                ttuId, "Takoradi", "Accra", "Takoradi VIP", "Circle VIP",
                now.plusSeconds(7200), ParcelSize.SMALL_BOX, 1, 4_000L, "VIP"
        ));
        OrderCreatedResponse booking = service.bookTrip(trip.id(), senderId, new BookCorridorTripRequest(
                "Ama Accra", "+233249000333", "Documents", ParcelSize.ENVELOPE, true
        ));
        assertThat(trips.get(trip.id()).getStatus()).isEqualTo(TravelerTripStatus.FULL);
        assertThat(trips.get(trip.id()).getAvailableSlots()).isZero();

        orders.get(booking.order().id()).setCreatedAtForTest(now.minusSeconds(31 * 60L));
        int expired = service.expireUnpaidCorridorBookings();
        assertThat(expired).isEqualTo(1);
        assertThat(orders.get(booking.order().id()).getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(trips.get(trip.id()).getStatus()).isEqualTo(TravelerTripStatus.OPEN);
        assertThat(trips.get(trip.id()).getAvailableSlots()).isEqualTo(1);
    }

    @Test
    void corridorBookingPersistsAttestationAndRejectsDuplicateTripCancellation() {
        TravelerTripResponse trip = service.createTrip(travelerId, new CreateTravelerTripRequest(
                ttuId, "Takoradi", "Accra", "Takoradi VIP", "Circle VIP",
                now.plusSeconds(7200), ParcelSize.SMALL_BOX, 2, 4_000L, "VIP"
        ));

        OrderCreatedResponse booking = service.bookTrip(trip.id(), senderId, new BookCorridorTripRequest(
                "Ama Accra", "+233249000444", "Books", ParcelSize.ENVELOPE, true
        ));
        assertThat(booking.order().prohibitedItemsConfirmed()).isTrue();
        assertThat(booking.order().prohibitedItemsConfirmedAt()).isEqualTo(now);
        assertThat(orders.get(booking.order().id()).getProhibitedItemsConfirmedBy()).isEqualTo(senderId);

        TravelerTripResponse cancelled = service.cancelTrip(trip.id(), travelerId);
        assertThat(cancelled.status()).isEqualTo(TravelerTripStatus.CANCELLED);
        assertThatThrownBy(() -> service.cancelTrip(trip.id(), travelerId))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("already CANCELLED");
    }
}
