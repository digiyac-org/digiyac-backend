package com.digiyac.core.delivery.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.dto.CompleteDeliveryRequest;
import com.digiyac.core.delivery.dto.ConfirmPickupRequest;
import com.digiyac.core.delivery.dto.CreateDeliveryOrderRequest;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.dto.DisputeOrderRequest;
import com.digiyac.core.delivery.dto.GeoLocationRequest;
import com.digiyac.core.delivery.dto.OrderCreatedResponse;
import com.digiyac.core.delivery.dto.PublicTrackingResponse;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderCancelledEvent;
import com.digiyac.core.delivery.event.OrderDeliveredEvent;
import com.digiyac.core.delivery.event.OrderDisputedEvent;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.delivery.port.DeliveryDispatchPort;
import com.digiyac.core.delivery.port.DeliveryPricingPort;
import com.digiyac.core.delivery.port.DeliverySettlementPort;
import com.digiyac.core.delivery.port.FeeQuote;
import com.digiyac.core.delivery.port.OpenDispatchOrderView;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserRole;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class DeliveryService implements DeliveryDispatchPort {

    static final double ARRIVAL_GEOFENCE_METERS = 50.0;
    private static final String TRACKING_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DeliveryOrderRepository orderRepository;
    private final IdentityFacade identityFacade;
    private final DeliveryPricingPort pricingPort;
    private final DeliverySettlementPort settlementPort;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher eventPublisher;

    public DeliveryService(
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            DeliveryPricingPort pricingPort,
            DeliverySettlementPort settlementPort,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher
    ) {
        this.orderRepository = orderRepository;
        this.identityFacade = identityFacade;
        this.pricingPort = pricingPort;
        this.settlementPort = settlementPort;
        this.passwordEncoder = passwordEncoder;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public OrderCreatedResponse createOrder(UUID requesterId, CreateDeliveryOrderRequest request) {
        identityFacade.requireActiveUser(requesterId);
        GeoDistance.validateCoordinates(request.pickupLat(), request.pickupLng());
        GeoDistance.validateCoordinates(request.dropoffLat(), request.dropoffLng());

        FeeQuote quote = pricingPort.quote(
                request.universityId(),
                request.pickupLat(),
                request.pickupLng(),
                request.dropoffLat(),
                request.dropoffLng()
        );

        String trackingCode = generateTrackingCode();
        String pickupCode = generateFourDigitPin();
        String deliveryOtp = generateFourDigitPin();

        DeliveryOrderEntity order = new DeliveryOrderEntity(
                trackingCode,
                request.universityId(),
                requesterId,
                request.pickupLandmarkId(),
                request.dropoffLandmarkId(),
                request.pickupLabel().trim(),
                request.dropoffLabel().trim(),
                request.pickupLat(),
                request.pickupLng(),
                request.dropoffLat(),
                request.dropoffLng(),
                request.receiverName().trim(),
                request.receiverPhone().trim().replaceAll("\\s+", ""),
                request.packageDescription().trim(),
                request.paymentMode(),
                quote.deliveryFee().currency(),
                quote.deliveryFee().amountMinor(),
                quote.commissionBps(),
                passwordEncoder.encode(pickupCode),
                passwordEncoder.encode(deliveryOtp)
        );

        DeliveryOrderEntity saved = orderRepository.save(order);
        if (saved.getStatus() == OrderStatus.SEARCHING_RUNNER) {
            publishReadyForDispatch(saved);
        }

        return new OrderCreatedResponse(DeliveryOrderResponse.from(saved), pickupCode, deliveryOtp);
    }

    @Transactional
    public DeliveryOrderResponse confirmEscrowPayment(UUID orderId) {
        DeliveryOrderEntity order = requireOrder(orderId);
        order.confirmEscrowPayment();
        DeliveryOrderEntity saved = orderRepository.save(order);
        publishReadyForDispatch(saved);
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional
    public DeliveryOrderResponse acceptOrder(UUID orderId, UUID runnerId) {
        DeliveryOrderEntity order = requireOrder(orderId);
        identityFacade.verifyEligibleRunner(runnerId, order.getUniversityId());

        if (runnerId.equals(order.getRequesterId())) {
            throw DomainException.forbidden("Courier cannot accept their own delivery order");
        }

        order.assignRunner(runnerId);
        DeliveryOrderEntity saved = orderRepository.save(order);
        eventPublisher.publishEvent(new OrderAssignedEvent(saved.getId(), saved.getTrackingCode(), runnerId));
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional
    public DeliveryOrderResponse arriveAtPickup(UUID orderId, UUID runnerId, GeoLocationRequest location) {
        DeliveryOrderEntity order = requireAssignedRunnerOrder(orderId, runnerId);
        ensureWithinGeofence(location, order.getPickupLat(), order.getPickupLng(), "pickup landmark");
        order.markArrivedAtPickup();
        return DeliveryOrderResponse.from(orderRepository.save(order));
    }

    @Transactional
    public DeliveryOrderResponse confirmPickup(UUID orderId, UUID runnerId, ConfirmPickupRequest request) {
        DeliveryOrderEntity order = requireAssignedRunnerOrder(orderId, runnerId);
        if (!passwordEncoder.matches(request.pickupCode(), order.getPickupCodeHash())) {
            throw new IllegalArgumentException("Invalid pickup code");
        }
        order.markPickedUp(request.pickupPhotoUrl().trim());
        return DeliveryOrderResponse.from(orderRepository.save(order));
    }

    @Transactional
    public DeliveryOrderResponse arriveAtDropoff(UUID orderId, UUID runnerId, GeoLocationRequest location) {
        DeliveryOrderEntity order = requireAssignedRunnerOrder(orderId, runnerId);
        ensureWithinGeofence(location, order.getDropoffLat(), order.getDropoffLng(), "drop-off landmark");
        order.markArrivedAtDropoff();
        return DeliveryOrderResponse.from(orderRepository.save(order));
    }

    @Transactional(noRollbackFor = {IllegalArgumentException.class, DomainException.class})
    public DeliveryOrderResponse completeDelivery(UUID orderId, UUID runnerId, CompleteDeliveryRequest request) {
        DeliveryOrderEntity order = requireAssignedRunnerOrder(orderId, runnerId);
        if (order.getStatus() != OrderStatus.IN_TRANSIT) {
            throw DomainException.conflict("Order must be IN_TRANSIT to complete delivery");
        }
        order.ensureOtpAttemptsNotLocked();

        if (!passwordEncoder.matches(request.deliveryOtp(), order.getDeliveryOtpHash())) {
            order.recordFailedOtpAttempt();
            orderRepository.save(order);
            throw new IllegalArgumentException("Invalid delivery OTP");
        }

        order.markDelivered();
        DeliveryOrderEntity saved = orderRepository.save(order);

        settlementPort.settleCompletedOrder(
                saved.getId(),
                runnerId,
                saved.getPaymentMode(),
                Money.ofMinor(saved.getDeliveryFeeMinor(), saved.getCurrency()),
                saved.getCommissionBps()
        );

        eventPublisher.publishEvent(new OrderDeliveredEvent(
                saved.getId(), saved.getTrackingCode(), runnerId, saved.getPaymentMode()));
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional
    public DeliveryOrderResponse disputeOrder(UUID orderId, AuthenticatedUser actor, DisputeOrderRequest request) {
        DeliveryOrderEntity order = requireOrder(orderId);
        ensureParticipantOrAdmin(order, actor);
        order.markDisputed(request.reason().trim());
        DeliveryOrderEntity saved = orderRepository.save(order);
        eventPublisher.publishEvent(new OrderDisputedEvent(
                saved.getId(), saved.getTrackingCode(), actor.userId(), request.reason().trim()));
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional
    public DeliveryOrderResponse cancelOrder(UUID orderId, AuthenticatedUser actor) {
        DeliveryOrderEntity order = requireOrder(orderId);
        boolean isRequester = actor.userId().equals(order.getRequesterId());
        boolean isAdmin = actor.role() == UserRole.ADMIN || actor.role() == UserRole.SUPER_ADMIN;
        if (!isRequester && !isAdmin) {
            throw DomainException.forbidden("Only the requester or an admin can cancel this order");
        }
        order.cancel();
        DeliveryOrderEntity saved = orderRepository.save(order);
        eventPublisher.publishEvent(new OrderCancelledEvent(saved.getId()));
        return DeliveryOrderResponse.from(saved);
    }

    public DeliveryOrderResponse getOrder(UUID orderId, AuthenticatedUser actor) {
        DeliveryOrderEntity order = requireOrder(orderId);
        ensureParticipantOrAdmin(order, actor);
        return DeliveryOrderResponse.from(order);
    }

    public PublicTrackingResponse trackByCode(String trackingCode) {
        DeliveryOrderEntity order = orderRepository.findByTrackingCode(trackingCode.trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> DomainException.notFound("Tracking code not found"));
        return PublicTrackingResponse.from(order);
    }

    public List<DeliveryOrderResponse> myOrders(UUID requesterId) {
        return orderRepository.findByRequesterIdOrderByCreatedAtDesc(requesterId)
                .stream()
                .map(DeliveryOrderResponse::from)
                .toList();
    }

    public List<DeliveryOrderResponse> myActiveRunnerOrders(UUID runnerId) {
        return orderRepository.findByRunnerIdAndStatusInOrderByCreatedAtDesc(
                        runnerId,
                        List.of(OrderStatus.ASSIGNED, OrderStatus.ARRIVED_PICKUP, OrderStatus.IN_TRANSIT)
                )
                .stream()
                .map(DeliveryOrderResponse::from)
                .toList();
    }

    private DeliveryOrderEntity requireOrder(UUID orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> DomainException.notFound("Delivery order not found"));
    }

    private DeliveryOrderEntity requireAssignedRunnerOrder(UUID orderId, UUID runnerId) {
        DeliveryOrderEntity order = requireOrder(orderId);
        if (!runnerId.equals(order.getRunnerId())) {
            throw DomainException.forbidden("Only the assigned courier can perform this action");
        }
        return order;
    }

    private static void ensureParticipantOrAdmin(DeliveryOrderEntity order, AuthenticatedUser actor) {
        boolean isParticipant = actor.userId().equals(order.getRequesterId())
                || actor.userId().equals(order.getRunnerId());
        boolean isAdmin = actor.role() == UserRole.ADMIN || actor.role() == UserRole.SUPER_ADMIN;
        if (!isParticipant && !isAdmin) {
            throw DomainException.forbidden("You do not have access to this delivery order");
        }
    }

    private static void ensureWithinGeofence(GeoLocationRequest current, double targetLat, double targetLng, String targetName) {
        double distance = GeoDistance.distanceMeters(current.lat(), current.lng(), targetLat, targetLng);
        if (distance > ARRIVAL_GEOFENCE_METERS) {
            throw DomainException.forbidden(
                    String.format("Must be within %.0fm of %s (currently %.0fm away)", ARRIVAL_GEOFENCE_METERS, targetName, distance));
        }
    }

    @Override
    public List<OpenDispatchOrderView> findSearchingOrdersByUniversity(UUID universityId) {
        return orderRepository.findByUniversityIdAndStatusOrderByCreatedAtAsc(universityId, OrderStatus.SEARCHING_RUNNER)
                .stream()
                .map(DeliveryService::toOpenDispatchView)
                .toList();
    }

    @Override
    public List<OpenDispatchOrderView> findAllSearchingOrders() {
        return orderRepository.findByStatusOrderByCreatedAtAsc(OrderStatus.SEARCHING_RUNNER)
                .stream()
                .map(DeliveryService::toOpenDispatchView)
                .toList();
    }

    private static OpenDispatchOrderView toOpenDispatchView(DeliveryOrderEntity order) {
        return new OpenDispatchOrderView(
                order.getId(),
                order.getTrackingCode(),
                order.getUniversityId(),
                order.getRequesterId(),
                order.getPickupLabel(),
                order.getDropoffLabel(),
                order.getPackageDescription(),
                order.getPickupLat(),
                order.getPickupLng(),
                GeoDistance.distanceMeters(
                        order.getPickupLat(),
                        order.getPickupLng(),
                        order.getDropoffLat(),
                        order.getDropoffLng()
                ),
                order.getPaymentMode(),
                order.getDeliveryFeeMinor()
        );
    }

    private void publishReadyForDispatch(DeliveryOrderEntity order) {
        eventPublisher.publishEvent(toOpenDispatchView(order).toDispatchEvent());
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
