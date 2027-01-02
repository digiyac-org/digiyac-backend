package com.digiyac.core.delivery.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.ImageUrlValidator;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.dto.CompleteDeliveryRequest;
import com.digiyac.core.delivery.dto.ConfirmPickupRequest;
import com.digiyac.core.delivery.dto.CreateDeliveryOrderRequest;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.dto.DisputeOrderRequest;
import com.digiyac.core.delivery.dto.GeoLocationRequest;
import com.digiyac.core.delivery.dto.LiveCourierLocationView;
import com.digiyac.core.delivery.dto.OrderCreatedResponse;
import com.digiyac.core.delivery.dto.PublicTrackingResponse;
import com.digiyac.core.delivery.entity.DeliveryOrderEntity;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderCancelledEvent;
import com.digiyac.core.delivery.event.OrderDeliveredEvent;
import com.digiyac.core.delivery.event.OrderDisputedEvent;
import com.digiyac.core.delivery.event.OrderReadyForDispatchEvent;
import com.digiyac.core.delivery.event.OrderReleasedByRunnerEvent;
import com.digiyac.core.delivery.event.OrderTrackingStateChangedEvent;
import com.digiyac.core.delivery.port.ActiveRunnerOrderView;
import com.digiyac.core.delivery.port.DeliveryChatOrderView;
import com.digiyac.core.delivery.port.DeliveryChatPort;
import com.digiyac.core.delivery.port.DeliveryDispatchPort;
import com.digiyac.core.delivery.port.DeliveryPricingPort;
import com.digiyac.core.delivery.port.DeliverySettlementPort;
import com.digiyac.core.delivery.port.FeeQuote;
import com.digiyac.core.delivery.port.OpenDispatchOrderView;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.geo.CourierTelemetry;
import com.digiyac.core.geo.CourierTelemetryPort;
import com.digiyac.core.geo.EtaCalculator;
import com.digiyac.core.geo.RunnerPresencePort;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserRole;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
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
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

@Service
@Transactional(readOnly = true)
public class DeliveryService implements DeliveryDispatchPort, DeliveryChatPort {

    static final double ARRIVAL_GEOFENCE_METERS = 50.0;
    private static final long DEFAULT_TELEMETRY_MAX_AGE_SECONDS = 90L;
    private static final List<OrderStatus> ACTIVE_TRACKING_STATUSES = List.of(
            OrderStatus.ASSIGNED,
            OrderStatus.ARRIVED_PICKUP,
            OrderStatus.IN_TRANSIT
    );
    private static final String TRACKING_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DeliveryOrderRepository orderRepository;
    private final IdentityFacade identityFacade;
    private final DeliveryPricingPort pricingPort;
    private final DeliverySettlementPort settlementPort;
    private final PasswordEncoder passwordEncoder;
    private final ApplicationEventPublisher eventPublisher;
    private final Supplier<CourierTelemetryPort> courierTelemetryPortSupplier;
    private final Supplier<RunnerPresencePort> runnerPresencePortSupplier;
    private final TransactionTemplate requiresNewTransactionTemplate;
    private final boolean sandboxCheckoutEnabled;
    private final long searchTimeoutMinutes;
    private final long paymentTimeoutMinutes;
    private final long pickupTimeoutMinutes;
    private final long telemetryMaxAgeSeconds;
    private final Clock clock;

    public DeliveryService(
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            DeliveryPricingPort pricingPort,
            DeliverySettlementPort settlementPort,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher
    ) {
        this(
                orderRepository,
                identityFacade,
                pricingPort,
                settlementPort,
                passwordEncoder,
                eventPublisher,
                () -> null,
                () -> null,
                null,
                false,
                10L,
                30L,
                60L,
                DEFAULT_TELEMETRY_MAX_AGE_SECONDS,
                Clock.systemUTC()
        );
    }

    @Autowired
    public DeliveryService(
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            DeliveryPricingPort pricingPort,
            DeliverySettlementPort settlementPort,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher,
            ObjectProvider<CourierTelemetryPort> courierTelemetryPortProvider,
            ObjectProvider<RunnerPresencePort> runnerPresencePortProvider,
            PlatformTransactionManager transactionManager,
            @Value("${digiyac.payments.sandbox-checkout-enabled:false}") boolean sandboxCheckoutEnabled,
            @Value("${digiyac.dispatch.search-timeout-minutes:10}") long searchTimeoutMinutes,
            @Value("${digiyac.dispatch.payment-timeout-minutes:30}") long paymentTimeoutMinutes,
            @Value("${digiyac.dispatch.pickup-timeout-minutes:60}") long pickupTimeoutMinutes,
            @Value("${digiyac.dispatch.telemetry-ttl-seconds:90}") long telemetryMaxAgeSeconds
    ) {
        this(
                orderRepository,
                identityFacade,
                pricingPort,
                settlementPort,
                passwordEncoder,
                eventPublisher,
                () -> courierTelemetryPortProvider != null ? courierTelemetryPortProvider.getIfAvailable() : null,
                () -> runnerPresencePortProvider != null ? runnerPresencePortProvider.getIfAvailable() : null,
                requiresNewTemplate(transactionManager),
                sandboxCheckoutEnabled,
                searchTimeoutMinutes,
                paymentTimeoutMinutes,
                pickupTimeoutMinutes,
                telemetryMaxAgeSeconds,
                Clock.systemUTC()
        );
    }

    public DeliveryService(
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            DeliveryPricingPort pricingPort,
            DeliverySettlementPort settlementPort,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher,
            boolean sandboxCheckoutEnabled,
            long searchTimeoutMinutes,
            long paymentTimeoutMinutes,
            Clock clock
    ) {
        this(
                orderRepository,
                identityFacade,
                pricingPort,
                settlementPort,
                passwordEncoder,
                eventPublisher,
                sandboxCheckoutEnabled,
                searchTimeoutMinutes,
                paymentTimeoutMinutes,
                60L,
                clock
        );
    }

    public DeliveryService(
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            DeliveryPricingPort pricingPort,
            DeliverySettlementPort settlementPort,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher,
            boolean sandboxCheckoutEnabled,
            long searchTimeoutMinutes,
            long paymentTimeoutMinutes,
            long pickupTimeoutMinutes,
            Clock clock
    ) {
        this(
                orderRepository,
                identityFacade,
                pricingPort,
                settlementPort,
                passwordEncoder,
                eventPublisher,
                () -> null,
                () -> null,
                null,
                sandboxCheckoutEnabled,
                searchTimeoutMinutes,
                paymentTimeoutMinutes,
                pickupTimeoutMinutes,
                DEFAULT_TELEMETRY_MAX_AGE_SECONDS,
                clock
        );
    }

    public DeliveryService(
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            DeliveryPricingPort pricingPort,
            DeliverySettlementPort settlementPort,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher,
            CourierTelemetryPort courierTelemetryPort,
            Clock clock
    ) {
        this(
                orderRepository,
                identityFacade,
                pricingPort,
                settlementPort,
                passwordEncoder,
                eventPublisher,
                () -> courierTelemetryPort,
                () -> null,
                null,
                false,
                10L,
                30L,
                60L,
                DEFAULT_TELEMETRY_MAX_AGE_SECONDS,
                clock
        );
    }

    public DeliveryService(
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            DeliveryPricingPort pricingPort,
            DeliverySettlementPort settlementPort,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher,
            CourierTelemetryPort courierTelemetryPort,
            RunnerPresencePort runnerPresencePort,
            long telemetryMaxAgeSeconds,
            Clock clock
    ) {
        this(
                orderRepository,
                identityFacade,
                pricingPort,
                settlementPort,
                passwordEncoder,
                eventPublisher,
                () -> courierTelemetryPort,
                () -> runnerPresencePort,
                null,
                false,
                10L,
                30L,
                60L,
                telemetryMaxAgeSeconds,
                clock
        );
    }

    private DeliveryService(
            DeliveryOrderRepository orderRepository,
            IdentityFacade identityFacade,
            DeliveryPricingPort pricingPort,
            DeliverySettlementPort settlementPort,
            PasswordEncoder passwordEncoder,
            ApplicationEventPublisher eventPublisher,
            Supplier<CourierTelemetryPort> courierTelemetryPortSupplier,
            Supplier<RunnerPresencePort> runnerPresencePortSupplier,
            TransactionTemplate requiresNewTransactionTemplate,
            boolean sandboxCheckoutEnabled,
            long searchTimeoutMinutes,
            long paymentTimeoutMinutes,
            long pickupTimeoutMinutes,
            long telemetryMaxAgeSeconds,
            Clock clock
    ) {
        this.orderRepository = orderRepository;
        this.identityFacade = identityFacade;
        this.pricingPort = pricingPort;
        this.settlementPort = settlementPort;
        this.passwordEncoder = passwordEncoder;
        this.eventPublisher = eventPublisher;
        this.courierTelemetryPortSupplier = courierTelemetryPortSupplier;
        this.runnerPresencePortSupplier = runnerPresencePortSupplier;
        this.requiresNewTransactionTemplate = requiresNewTransactionTemplate;
        this.sandboxCheckoutEnabled = sandboxCheckoutEnabled;
        this.searchTimeoutMinutes = Math.max(1L, searchTimeoutMinutes);
        this.paymentTimeoutMinutes = Math.max(1L, paymentTimeoutMinutes);
        this.pickupTimeoutMinutes = Math.max(1L, pickupTimeoutMinutes);
        this.telemetryMaxAgeSeconds = Math.max(15L, telemetryMaxAgeSeconds);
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

    @Transactional
    public OrderCreatedResponse createOrder(UUID requesterId, CreateDeliveryOrderRequest request) {
        identityFacade.requireActiveUser(requesterId);
        if (!request.prohibitedItemsConfirmed()) {
            throw new IllegalArgumentException("You must confirm the parcel contains no prohibited items under Ghanaian law");
        }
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
        order.recordProhibitedItemsAttestation(requesterId, clock.instant());

        DeliveryOrderEntity saved = orderRepository.save(order);
        if (saved.getStatus() == OrderStatus.SEARCHING_RUNNER) {
            publishReadyForDispatch(saved);
        }

        return new OrderCreatedResponse(DeliveryOrderResponse.from(saved), pickupCode, deliveryOtp);
    }

    @Transactional(noRollbackFor = DomainException.class)
    public DeliveryOrderResponse confirmEscrowPayment(UUID orderId) {
        DeliveryOrderEntity order = requireOrder(orderId);
        OrderStatus previousStatus = order.getStatus();
        order.confirmEscrowPayment(clock.instant());
        DeliveryOrderEntity saved = orderRepository.saveAndFlush(order);
        publishPostEscrowEvents(previousStatus, saved);
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional
    public DeliveryOrderResponse confirmEscrowPaymentStrict(UUID orderId) {
        DeliveryOrderEntity order = requireOrder(orderId);
        if (order.getStatus() != OrderStatus.AWAITING_PAYMENT) {
            throw DomainException.conflict("Order is not awaiting escrow payment");
        }
        OrderStatus previousStatus = order.getStatus();
        order.confirmEscrowPayment(clock.instant());
        DeliveryOrderEntity saved = orderRepository.saveAndFlush(order);
        publishPostEscrowEvents(previousStatus, saved);
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional
    public DeliveryOrderResponse payEscrowAsRequester(UUID orderId, UUID requesterId) {
        if (!sandboxCheckoutEnabled) {
            throw DomainException.forbidden("Direct sandbox escrow checkout is disabled");
        }
        DeliveryOrderEntity order = requireOrder(orderId);
        if (!requesterId.equals(order.getRequesterId())) {
            throw DomainException.forbidden("Only the order requester can complete escrow payment");
        }
        if (order.getFulfillmentMode() != FulfillmentMode.ON_DEMAND) {
            throw DomainException.conflict("Escrow checkout is only available for on-demand delivery orders");
        }
        if (order.getStatus() != OrderStatus.AWAITING_PAYMENT) {
            throw DomainException.conflict("Escrow payment can only be completed after a courier accepts");
        }
        OrderStatus previousStatus = order.getStatus();
        order.confirmEscrowPayment(clock.instant());
        DeliveryOrderEntity saved = orderRepository.saveAndFlush(order);
        publishPostEscrowEvents(previousStatus, saved);
        return DeliveryOrderResponse.from(saved);
    }

    private void publishPostEscrowEvents(OrderStatus previousStatus, DeliveryOrderEntity saved) {
        if (previousStatus == OrderStatus.AWAITING_PAYMENT && saved.getStatus() == OrderStatus.ASSIGNED) {
            if (saved.getFulfillmentMode() == FulfillmentMode.ON_DEMAND && saved.getRunnerId() != null) {
                eventPublisher.publishEvent(
                        new OrderAssignedEvent(saved.getId(), saved.getTrackingCode(), saved.getRunnerId()));
            }
            publishTrackingStateChangedIfTracked(saved);
        } else if (previousStatus == OrderStatus.AWAITING_PAYMENT
                && saved.getStatus() == OrderStatus.SEARCHING_RUNNER) {
            publishReadyForDispatch(saved);
        }
    }

    @Scheduled(fixedDelayString = "${digiyac.dispatch.expiry-sweep-ms:60000}")
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int expireStaleOrders() {
        Instant now = clock.instant();
        Instant searchCutoff = now.minusSeconds(searchTimeoutMinutes * 60L);
        Instant paymentCutoff = now.minusSeconds(paymentTimeoutMinutes * 60L);
        Instant pickupCutoff = now.minusSeconds(pickupTimeoutMinutes * 60L);

        int expired = 0;
        List<DeliveryOrderEntity> staleSearching = orderRepository
                .findByFulfillmentModeAndStatusAndUpdatedAtBefore(
                        FulfillmentMode.ON_DEMAND, OrderStatus.SEARCHING_RUNNER, searchCutoff);
        for (DeliveryOrderEntity candidate : staleSearching) {
            if (expireSingleOrder(candidate.getId(), OrderStatus.SEARCHING_RUNNER, searchCutoff)) {
                expired++;
            }
        }

        List<DeliveryOrderEntity> staleUnpaid = orderRepository
                .findByFulfillmentModeAndStatusAndUpdatedAtBefore(
                        FulfillmentMode.ON_DEMAND, OrderStatus.AWAITING_PAYMENT, paymentCutoff);
        for (DeliveryOrderEntity candidate : staleUnpaid) {
            if (expireSingleOrder(candidate.getId(), OrderStatus.AWAITING_PAYMENT, paymentCutoff)) {
                expired++;
            }
        }

        // Expire abandoned pre-pickup ON_DEMAND orders (ASSIGNED / ARRIVED_PICKUP with no pickup progress)
        for (OrderStatus prePickupStatus : List.of(OrderStatus.ASSIGNED, OrderStatus.ARRIVED_PICKUP)) {
            List<DeliveryOrderEntity> stalePrePickup = orderRepository
                    .findByFulfillmentModeAndStatusAndUpdatedAtBefore(
                            FulfillmentMode.ON_DEMAND, prePickupStatus, pickupCutoff);
            for (DeliveryOrderEntity candidate : stalePrePickup) {
                if (expireSingleOrder(candidate.getId(), prePickupStatus, pickupCutoff)) {
                    expired++;
                }
            }
        }
        return expired;
    }

    private boolean expireSingleOrder(UUID orderId, OrderStatus expectedStatus, Instant cutoff) {
        final OrderTrackingStateChangedEvent[] trackingEventHolder = new OrderTrackingStateChangedEvent[1];
        boolean cancelled;
        try {
            cancelled = runInRequiresNew(() -> {
                DeliveryOrderEntity fresh = orderRepository.findById(orderId).orElse(null);
                if (fresh == null
                        || fresh.getFulfillmentMode() != FulfillmentMode.ON_DEMAND
                        || fresh.getStatus() != expectedStatus) {
                    return false;
                }
                Instant relevantTimestamp = fresh.getUpdatedAt() != null
                        ? fresh.getUpdatedAt()
                        : fresh.getCreatedAt();
                if (relevantTimestamp == null || !relevantTimestamp.isBefore(cutoff)) {
                    return false;
                }
                if (expectedStatus == OrderStatus.ASSIGNED || expectedStatus == OrderStatus.ARRIVED_PICKUP) {
                    fresh.expireAbandonedBeforePickup(clock.instant());
                } else {
                    fresh.cancel();
                }
                fresh = orderRepository.saveAndFlush(fresh);
                if (fresh.getPaymentMode() == PaymentMode.ESCROW
                        && settlementPort.refundEscrowIfLocked(
                                fresh.getId(),
                                fresh.getRequesterId(),
                                Money.ofMinor(fresh.getDeliveryFeeMinor(), fresh.getCurrency()))) {
                    fresh.markRefunded();
                    fresh = orderRepository.saveAndFlush(fresh);
                }
                trackingEventHolder[0] = buildTrackingStateChangedEvent(fresh, false);
                return true;
            });
        } catch (ObjectOptimisticLockingFailureException | DomainException ex) {
            return false;
        }

        if (cancelled) {
            eventPublisher.publishEvent(new OrderCancelledEvent(orderId));
            if (trackingEventHolder[0] != null) {
                eventPublisher.publishEvent(trackingEventHolder[0]);
            }
        }
        return cancelled;
    }

    private boolean runInRequiresNew(BooleanSupplier action) {
        if (requiresNewTransactionTemplate == null) {
            return action.getAsBoolean();
        }
        Boolean result = requiresNewTransactionTemplate.execute(status -> action.getAsBoolean());
        return Boolean.TRUE.equals(result);
    }

    @Transactional
    public DeliveryOrderResponse acceptOrder(UUID orderId, UUID runnerId) {
        DeliveryOrderEntity order = requireOrder(orderId);
        if (order.getFulfillmentMode() == FulfillmentMode.CORRIDOR_TRIP) {
            throw DomainException.conflict("Corridor trip orders are already assigned to the traveler");
        }
        identityFacade.verifyEligibleRunner(runnerId, order.getUniversityId());

        if (runnerId.equals(order.getRequesterId())) {
            throw DomainException.forbidden("Courier cannot accept their own delivery order");
        }
        if (order.getPaymentMode() == PaymentMode.PAY_ON_DELIVERY
                && settlementPort.isCourierBlockedFromCashOrders(runnerId, order.getCurrency())) {
            throw DomainException.forbidden(
                    "Cash deliveries are locked until your outstanding commission balance is settled");
        }

        boolean requiresEscrowPayment = order.getPaymentMode() == PaymentMode.ESCROW
                && !settlementPort.isEscrowLocked(order.getId());
        order.assignRunner(runnerId, requiresEscrowPayment, clock.instant());
        DeliveryOrderEntity saved = orderRepository.saveAndFlush(order);
        eventPublisher.publishEvent(new OrderAssignedEvent(saved.getId(), saved.getTrackingCode(), runnerId));
        if (saved.getStatus() == OrderStatus.ASSIGNED) {
            publishTrackingStateChangedIfTracked(saved);
        }
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional
    public DeliveryOrderResponse releaseOrder(UUID orderId, UUID runnerId) {
        DeliveryOrderEntity order = requireAssignedRunnerOrder(orderId, runnerId);
        order.releaseByRunner(clock.instant());
        DeliveryOrderEntity saved = orderRepository.saveAndFlush(order);
        // Single AFTER_COMMIT release event atomically records the decline before re-dispatching.
        eventPublisher.publishEvent(new OrderReleasedByRunnerEvent(
                saved.getId(),
                runnerId,
                toOpenDispatchView(saved).toDispatchEvent()
        ));
        publishTrackingStateChangedIfTracked(saved, true);
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional
    public DeliveryOrderResponse arriveAtPickup(UUID orderId, UUID runnerId, GeoLocationRequest location) {
        DeliveryOrderEntity order = requireAssignedRunnerOrder(orderId, runnerId);
        ensureWithinGeofence(location, order.getPickupLat(), order.getPickupLng(), "pickup landmark");
        order.markArrivedAtPickup();
        DeliveryOrderEntity saved = orderRepository.save(order);
        publishTrackingStateChangedIfTracked(saved);
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional(noRollbackFor = {IllegalArgumentException.class, DomainException.class})
    public DeliveryOrderResponse confirmPickup(UUID orderId, UUID runnerId, ConfirmPickupRequest request) {
        DeliveryOrderEntity order = requireAssignedRunnerOrder(orderId, runnerId);
        String validatedPhotoUrl = ImageUrlValidator.validate(request.pickupPhotoUrl(), "pickupPhotoUrl");
        if (order.getStatus() != OrderStatus.ARRIVED_PICKUP) {
            throw DomainException.conflict("Runner must arrive at pickup before confirming pickup");
        }
        order.ensureOtpAttemptsNotLocked();
        if (!passwordEncoder.matches(request.pickupCode(), order.getPickupCodeHash())) {
            order.recordFailedOtpAttempt();
            orderRepository.save(order);
            throw new IllegalArgumentException("Invalid pickup code");
        }
        order.markPickedUp(validatedPhotoUrl);
        DeliveryOrderEntity saved = orderRepository.save(order);
        publishTrackingStateChangedIfTracked(saved);
        return DeliveryOrderResponse.from(saved);
    }

    @Transactional
    public DeliveryOrderResponse arriveAtDropoff(UUID orderId, UUID runnerId, GeoLocationRequest location) {
        DeliveryOrderEntity order = requireAssignedRunnerOrder(orderId, runnerId);
        ensureWithinGeofence(location, order.getDropoffLat(), order.getDropoffLng(), "drop-off landmark");
        order.markArrivedAtDropoff();
        DeliveryOrderEntity saved = orderRepository.save(order);
        publishTrackingStateChangedIfTracked(saved);
        return DeliveryOrderResponse.from(saved);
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
        publishTrackingStateChangedIfTracked(saved);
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
        publishTrackingStateChangedIfTracked(saved);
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
        if (order.getPaymentMode() == PaymentMode.ESCROW
                && settlementPort.refundEscrowIfLocked(
                        order.getId(),
                        order.getRequesterId(),
                        Money.ofMinor(order.getDeliveryFeeMinor(), order.getCurrency()))) {
            order.markRefunded();
        }
        DeliveryOrderEntity saved = orderRepository.save(order);
        eventPublisher.publishEvent(new OrderCancelledEvent(saved.getId()));
        publishTrackingStateChangedIfTracked(saved);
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
        LiveCourierLocationView liveCourier = resolveLiveCourierLocation(order);
        return PublicTrackingResponse.from(order, liveCourier);
    }

    private LiveCourierLocationView resolveLiveCourierLocation(DeliveryOrderEntity order) {
        ActiveRunnerOrderView view = toActiveRunnerOrderView(order);
        if (!view.isLiveTrackingActive()) {
            return null;
        }
        RunnerPresencePort presencePort = runnerPresencePortSupplier.get();
        if (presencePort != null) {
            try {
                if (!presencePort.isOnline(order.getRunnerId())) {
                    return null;
                }
            } catch (RuntimeException ex) {
                return null;
            }
        }
        CourierTelemetryPort telemetryPort = courierTelemetryPortSupplier.get();
        if (telemetryPort == null) {
            return null;
        }
        Optional<CourierTelemetry> telemetryOpt = telemetryPort.findLatestTelemetry(order.getRunnerId());
        if (telemetryOpt.isEmpty()) {
            return null;
        }
        CourierTelemetry telemetry = telemetryOpt.get();
        Instant now = clock.instant();
        if (telemetry.updatedAt() == null
                || telemetry.updatedAt().isBefore(now.minusSeconds(telemetryMaxAgeSeconds))) {
            return null;
        }
        EtaCalculator.EtaEstimate estimate = view.estimateEta(telemetry, now);
        return new LiveCourierLocationView(
                telemetry.lat(),
                telemetry.lng(),
                telemetry.headingDegrees(),
                telemetry.speedMps(),
                estimate.distanceRemainingMeters(),
                estimate.etaMinutes(),
                estimate.estimatedArrivalAt(),
                estimate.leg(),
                telemetry.updatedAt()
        );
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
                        List.of(
                                OrderStatus.AWAITING_PAYMENT,
                                OrderStatus.ASSIGNED,
                                OrderStatus.ARRIVED_PICKUP,
                                OrderStatus.IN_TRANSIT
                        )
                )
                .stream()
                .filter(o -> o.getStatus() != OrderStatus.AWAITING_PAYMENT
                        || o.getFulfillmentMode() == FulfillmentMode.ON_DEMAND)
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
        identityFacade.verifyEligibleRunner(runnerId, order.getUniversityId());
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

    @Override
    public List<ActiveRunnerOrderView> findActiveOrdersForRunner(UUID runnerId) {
        if (runnerId == null) {
            return List.of();
        }
        return orderRepository.findByRunnerIdAndFulfillmentModeAndStatusInOrderByCreatedAtDesc(
                        runnerId, FulfillmentMode.ON_DEMAND, ACTIVE_TRACKING_STATUSES)
                .stream()
                .map(DeliveryService::toActiveRunnerOrderView)
                .toList();
    }

    private static ActiveRunnerOrderView toActiveRunnerOrderView(DeliveryOrderEntity order) {
        return new ActiveRunnerOrderView(
                order.getId(),
                order.getTrackingCode(),
                order.getRequesterId(),
                order.getRunnerId(),
                order.getFulfillmentMode(),
                order.getStatus(),
                order.getPickupLat(),
                order.getPickupLng(),
                order.getDropoffLat(),
                order.getDropoffLng(),
                order.getArrivedDropoffAt()
        );
    }

    private void publishTrackingStateChangedIfTracked(DeliveryOrderEntity order) {
        publishTrackingStateChangedIfTracked(order, false);
    }

    private void publishTrackingStateChangedIfTracked(DeliveryOrderEntity order, boolean allowUnassigned) {
        OrderTrackingStateChangedEvent event = buildTrackingStateChangedEvent(order, allowUnassigned);
        if (event != null) {
            eventPublisher.publishEvent(event);
        }
    }

    private static OrderTrackingStateChangedEvent buildTrackingStateChangedEvent(
            DeliveryOrderEntity order, boolean allowUnassigned
    ) {
        if (order == null || order.getFulfillmentMode() != FulfillmentMode.ON_DEMAND) {
            return null;
        }
        if (!allowUnassigned && order.getRunnerId() == null) {
            return null;
        }
        return new OrderTrackingStateChangedEvent(
                order.getId(),
                order.getTrackingCode(),
                order.getRequesterId(),
                order.getRunnerId(),
                order.getFulfillmentMode(),
                order.getStatus(),
                order.getPickupLat(),
                order.getPickupLng(),
                order.getDropoffLat(),
                order.getDropoffLng(),
                order.getArrivedDropoffAt(),
                order.getVersion()
        );
    }

    @Override
    public Optional<DeliveryChatOrderView> findOrderForChat(UUID orderId) {
        return orderRepository.findById(orderId)
                .map(DeliveryService::toChatOrderView);
    }

    @Override
    public Optional<DeliveryChatOrderView> findOrderForChatByTrackingCode(String trackingCode) {
        if (trackingCode == null || trackingCode.isBlank()) {
            return Optional.empty();
        }
        return orderRepository.findByTrackingCode(trackingCode.trim().toUpperCase(Locale.ROOT))
                .map(DeliveryService::toChatOrderView);
    }

    private static DeliveryChatOrderView toChatOrderView(DeliveryOrderEntity order) {
        return new DeliveryChatOrderView(
                order.getId(),
                order.getTrackingCode(),
                order.getRequesterId(),
                order.getRunnerId(),
                order.getStatus()
        );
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
