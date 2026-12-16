package com.digiyac.core.delivery;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.dto.CompleteDeliveryRequest;
import com.digiyac.core.delivery.dto.ConfirmPickupRequest;
import com.digiyac.core.delivery.dto.CreateDeliveryOrderRequest;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.dto.GeoLocationRequest;
import com.digiyac.core.delivery.dto.OrderCreatedResponse;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import com.digiyac.core.delivery.port.DeliverySettlementPort;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.delivery.port.DeliveryPricingPort;
import com.digiyac.core.delivery.port.FeeQuote;
import com.digiyac.core.delivery.service.DeliveryService;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeliveryServiceTest {

    private UUID campusId;
    private UUID senderId;
    private UUID runnerId;

    private Map<UUID, DeliveryOrderEntity> orders;
    private List<Object> publishedEvents;
    private List<UUID> settledOrderIds;
    private DeliveryService deliveryService;

    @BeforeEach
    void setUp() {
        campusId = UUID.randomUUID();
        senderId = UUID.randomUUID();
        runnerId = UUID.randomUUID();

        orders = new HashMap<>();
        publishedEvents = new ArrayList<>();
        settledOrderIds = new ArrayList<>();

        DeliveryOrderRepository orderRepository = (DeliveryOrderRepository) Proxy.newProxyInstance(
                DeliveryOrderRepository.class.getClassLoader(),
                new Class<?>[]{DeliveryOrderRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        DeliveryOrderEntity e = (DeliveryOrderEntity) args[0];
                        if (e.getId() == null) e.setIdForTest(UUID.randomUUID());
                        orders.put(e.getId(), e);
                        yield e;
                    }
                    case "findById" -> Optional.ofNullable(orders.get((UUID) args[0]));
                    case "findByTrackingCode" -> orders.values().stream()
                            .filter(o -> o.getTrackingCode().equals(args[0]))
                            .findFirst();
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        IdentityFacade identityFacade = new IdentityFacade() {
            @Override
            public UserSummary requireActiveUser(UUID userId) {
                return new UserSummary(userId, campusId, "Student", "+234800", "s@uni.edu", UserRole.STUDENT, AccountTier.STANDARD, false);
            }

            @Override
            public RunnerEligibility verifyEligibleRunner(UUID id, UUID uniId) {
                if (!id.equals(runnerId)) {
                    throw DomainException.forbidden("Runner KYC is not approved");
                }
                return new RunnerEligibility(id, uniId, 1, TransportMode.BICYCLE);
            }
        };

        DeliverySettlementPort settlementPort = (orderId, rId, mode, fee, bps) -> settledOrderIds.add(orderId);

        deliveryService = new DeliveryService(
                orderRepository,
                identityFacade,
                (DeliveryPricingPort) (universityId, pickupLandmarkId, dropoffLandmarkId,
                                         pickupLat, pickupLng, dropoffLat, dropoffLng)
                        -> new FeeQuote(Money.ofMinor(1_000L, "GHS"), 2000),
                settlementPort,
                new BCryptPasswordEncoder(),
                publishedEvents::add
        );
    }

    @Test
    void fullEscrowDeliveryLifecycleCompletesWithGeofenceAndOtpAndSettles() {
        OrderCreatedResponse created = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Engineering Block B", "Moremi Hall Gate",
                6.5179, 3.3967, 6.5194, 3.3988,
                "Ada (Friend)", "+2348012345678", "Hostel keys & notes",
                PaymentMode.ESCROW
        ));

        UUID orderId = created.order().id();
        assertThat(created.order().status()).isEqualTo(OrderStatus.AWAITING_PAYMENT);
        assertThat(created.pickupCode()).matches("\\d{4}");
        assertThat(created.deliveryOtp()).matches("\\d{4}");
        assertThat(publishedEvents).isEmpty();

        DeliveryOrderResponse ready = deliveryService.confirmEscrowPayment(orderId);
        assertThat(ready.status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);
        assertThat(publishedEvents).hasSize(1);

        DeliveryOrderResponse assigned = deliveryService.acceptOrder(orderId, runnerId);
        assertThat(assigned.status()).isEqualTo(OrderStatus.ASSIGNED);

        assertThatThrownBy(() -> deliveryService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(6.5194, 3.3988)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("50m");

        DeliveryOrderResponse arrivedPickup = deliveryService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(6.51795, 3.39675));
        assertThat(arrivedPickup.status()).isEqualTo(OrderStatus.ARRIVED_PICKUP);

        DeliveryOrderResponse inTransit = deliveryService.confirmPickup(
                orderId, runnerId, new ConfirmPickupRequest("https://cdn.digiyac/photo.jpg", created.pickupCode()));
        assertThat(inTransit.status()).isEqualTo(OrderStatus.IN_TRANSIT);

        DeliveryOrderResponse atDropoff = deliveryService.arriveAtDropoff(
                orderId, runnerId, new GeoLocationRequest(6.51942, 3.39882));
        assertThat(atDropoff.arrivedDropoffAt()).isNotNull();

        DeliveryOrderResponse delivered = deliveryService.completeDelivery(
                orderId, runnerId, new CompleteDeliveryRequest(created.deliveryOtp()));
        assertThat(delivered.status()).isEqualTo(OrderStatus.DELIVERED);
        assertThat(settledOrderIds).containsExactly(orderId);
    }

    @Test
    void payOnDeliveryStartsSearchingImmediatelyAndLocksOtpAfterFiveWrongAttempts() {
        OrderCreatedResponse created = deliveryService.createOrder(senderId, new CreateDeliveryOrderRequest(
                campusId, null, null,
                "Main Gate", "Hostel C",
                6.5179, 3.3967, 6.5180, 3.3968,
                "Tunde (Friend)", "+2348099", "Lunch pack",
                PaymentMode.PAY_ON_DELIVERY
        ));

        UUID orderId = created.order().id();
        assertThat(created.order().status()).isEqualTo(OrderStatus.SEARCHING_RUNNER);

        assertThatThrownBy(() -> deliveryService.acceptOrder(orderId, senderId))
                .isInstanceOf(DomainException.class);

        deliveryService.acceptOrder(orderId, runnerId);
        deliveryService.arriveAtPickup(orderId, runnerId, new GeoLocationRequest(6.5179, 3.3967));
        deliveryService.confirmPickup(orderId, runnerId, new ConfirmPickupRequest("https://cdn/p.jpg", created.pickupCode()));

        String wrongOtp = created.deliveryOtp().equals("0000") ? "9999" : "0000";
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> deliveryService.completeDelivery(orderId, runnerId, new CompleteDeliveryRequest(wrongOtp)))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        assertThatThrownBy(() -> deliveryService.completeDelivery(orderId, runnerId, new CompleteDeliveryRequest(created.deliveryOtp())))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("locked");
        assertThat(settledOrderIds).isEmpty();
    }
}
