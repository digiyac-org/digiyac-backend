package com.digiyac.core.payment.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.service.DeliveryService;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.payment.PaymentPurpose;
import com.digiyac.core.payment.PaymentStatus;
import com.digiyac.core.payment.client.PaystackClient;
import com.digiyac.core.payment.config.PaystackProperties;
import com.digiyac.core.payment.dto.InitializePaymentRequest;
import com.digiyac.core.payment.dto.PaymentTransactionResponse;
import com.digiyac.core.payment.entity.PaymentTransactionEntity;
import com.digiyac.core.payment.entity.PaymentWebhookEventEntity;
import com.digiyac.core.payment.repository.PaymentTransactionRepository;
import com.digiyac.core.payment.repository.PaymentWebhookEventRepository;
import com.digiyac.core.wallet.WalletFacade;
import com.digiyac.core.wallet.dto.LedgerReceipt;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class PaystackPaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaystackPaymentService.class);
    private static final String REF_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PaymentTransactionRepository paymentRepository;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final PaystackClient paystackClient;
    private final PaystackSignatureVerifier signatureVerifier;
    private final PaystackProperties properties;
    private final IdentityFacade identityFacade;
    private final WalletFacade walletFacade;
    private final DeliveryService deliveryService;
    private final PayoutService payoutService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate requiresNewTxTemplate;

    public PaystackPaymentService(
            PaymentTransactionRepository paymentRepository,
            PaymentWebhookEventRepository webhookEventRepository,
            PaystackClient paystackClient,
            PaystackSignatureVerifier signatureVerifier,
            PaystackProperties properties,
            IdentityFacade identityFacade,
            WalletFacade walletFacade,
            DeliveryService deliveryService,
            PayoutService payoutService,
            ObjectMapper objectMapper
    ) {
        this(
                paymentRepository,
                webhookEventRepository,
                paystackClient,
                signatureVerifier,
                properties,
                identityFacade,
                walletFacade,
                deliveryService,
                payoutService,
                objectMapper,
                null
        );
    }

    @Autowired
    public PaystackPaymentService(
            PaymentTransactionRepository paymentRepository,
            PaymentWebhookEventRepository webhookEventRepository,
            PaystackClient paystackClient,
            PaystackSignatureVerifier signatureVerifier,
            PaystackProperties properties,
            IdentityFacade identityFacade,
            WalletFacade walletFacade,
            DeliveryService deliveryService,
            PayoutService payoutService,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.paymentRepository = paymentRepository;
        this.webhookEventRepository = webhookEventRepository;
        this.paystackClient = paystackClient;
        this.signatureVerifier = signatureVerifier;
        this.properties = properties;
        this.identityFacade = identityFacade;
        this.walletFacade = walletFacade;
        this.deliveryService = deliveryService;
        this.payoutService = payoutService;
        this.objectMapper = objectMapper;
        this.requiresNewTxTemplate = requiresNewTemplate(transactionManager);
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
    public PaymentTransactionResponse initializePayment(
            AuthenticatedUser currentUser,
            InitializePaymentRequest request
    ) {
        UserSummary user = identityFacade.requireActiveUser(currentUser.userId());
        String currency = properties.normalizedCurrency();
        String email = resolveEmail(request.email(), user);

        long amountMinor;
        UUID orderId = null;
        if (request.purpose() == PaymentPurpose.WALLET_TOPUP) {
            if (request.amountMinor() == null || request.amountMinor() < 100) {
                throw new IllegalArgumentException("Top-up amountMinor must be at least 100 pesewas");
            }
            amountMinor = request.amountMinor();
        } else {
            if (request.deliveryOrderId() == null) {
                throw new IllegalArgumentException("deliveryOrderId is required for ORDER_ESCROW payments");
            }
            DeliveryOrderResponse order = deliveryService.getOrder(request.deliveryOrderId(), currentUser);
            if (!currentUser.userId().equals(order.requesterId())) {
                throw DomainException.forbidden("Only the order requester can fund escrow for this delivery");
            }
            if (order.paymentMode() != PaymentMode.ESCROW) {
                throw DomainException.conflict("Order does not use ESCROW payment mode");
            }
            if (order.status() != OrderStatus.AWAITING_PAYMENT) {
                throw DomainException.conflict("Order escrow is not awaiting payment (status=" + order.status() + ")");
            }
            if (paymentRepository.existsByDeliveryOrderIdAndPurposeAndStatus(
                    order.id(), PaymentPurpose.ORDER_ESCROW, PaymentStatus.SUCCESS)) {
                throw DomainException.conflict("Escrow for this delivery order has already been funded");
            }
            amountMinor = order.deliveryFeeMinor();
            orderId = order.id();
            currency = order.currency();
        }

        String phone = null;
        if (request.channel().isMobileMoney()) {
            phone = normalizeGhanaPhone(request.phoneNumber() != null ? request.phoneNumber() : user.phone());
        }

        String reference = generateReference(request.purpose() == PaymentPurpose.WALLET_TOPUP ? "TOP" : "ESC");
        PaymentTransactionEntity tx = paymentRepository.save(new PaymentTransactionEntity(
                reference,
                currentUser.userId(),
                request.purpose(),
                request.channel(),
                orderId,
                amountMinor,
                currency,
                email,
                phone
        ));

        if (request.channel().isMobileMoney()) {
            PaystackClient.MobileMoneyChargeResult charge = paystackClient.chargeMobileMoney(
                    email, amountMinor, currency, reference, phone, request.channel());
            boolean pending = charge.status() == null
                    || "send_otp".equalsIgnoreCase(charge.status())
                    || "pay_offline".equalsIgnoreCase(charge.status())
                    || "pending".equalsIgnoreCase(charge.status());
            tx.markInitialized(null, null, charge.reference(), charge.displayText(), pending);
        } else {
            PaystackClient.InitializeResult init = paystackClient.initializeTransaction(
                    email, amountMinor, currency, reference, properties.callbackUrl(), new String[]{"card"});
            tx.markInitialized(init.authorizationUrl(), init.accessCode(), init.reference(), null, false);
        }

        return PaymentTransactionResponse.from(paymentRepository.save(tx));
    }

    @Transactional
    public PaymentTransactionResponse verifyAndSettle(String reference, AuthenticatedUser requester) {
        PaymentTransactionEntity tx = paymentRepository.findByReference(reference.trim())
                .orElseThrow(() -> DomainException.notFound("Payment transaction not found"));

        if (requester != null && !isOwnerOrAdmin(tx.getUserId(), requester)) {
            throw DomainException.forbidden("You do not have permission to verify this payment");
        }

        if (tx.isSettled()) {
            return PaymentTransactionResponse.from(tx);
        }

        PaystackClient.VerifyTransactionResult verified = paystackClient.verifyTransaction(tx.getReference());
        return applyVerificationResult(tx, verified);
    }

    public PaymentTransactionResponse getByReference(String reference, AuthenticatedUser currentUser) {
        PaymentTransactionEntity tx = paymentRepository.findByReference(reference.trim())
                .orElseThrow(() -> DomainException.notFound("Payment transaction not found"));
        if (!isOwnerOrAdmin(tx.getUserId(), currentUser)) {
            throw DomainException.forbidden("You do not have permission to view this payment");
        }
        return PaymentTransactionResponse.from(tx);
    }

    public List<PaymentTransactionResponse> myPayments(UUID userId) {
        return paymentRepository.findTop50ByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(PaymentTransactionResponse::from)
                .toList();
    }

    public PaymentTransactionResponse latestEscrowPaymentForOrder(UUID orderId, AuthenticatedUser currentUser) {
        DeliveryOrderResponse order = deliveryService.getOrder(orderId, currentUser);
        if (!isOwnerOrAdmin(order.requesterId(), currentUser)) {
            throw DomainException.forbidden("You do not have permission to view escrow payments for this order");
        }
        PaymentTransactionEntity tx = paymentRepository
                .findTopByDeliveryOrderIdAndPurposeOrderByCreatedAtDesc(orderId, PaymentPurpose.ORDER_ESCROW)
                .orElseThrow(() -> DomainException.notFound("No escrow payment found for this order"));
        return PaymentTransactionResponse.from(tx);
    }

    @Transactional
    public String handleWebhook(byte[] rawBody, String signatureHeader) {
        if (!signatureVerifier.verify(rawBody, signatureHeader)) {
            log.warn("Rejected Paystack webhook with invalid signature");
            throw DomainException.unauthorized("Invalid Paystack webhook signature");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Malformed webhook JSON payload");
        }

        String eventType = root.path("event").asText("").trim();
        JsonNode data = root.path("data");
        String reference = data.path("reference").asText("").trim();
        String eventId = data.path("id").asText("").trim();
        String eventKey = eventType + ":" + (reference.isEmpty() ? eventId : reference) + ":" + eventId;

        PaymentWebhookEventEntity existingEvent = webhookEventRepository.findByEventKey(eventKey).orElse(null);
        if (existingEvent != null) {
            String existingStatus = existingEvent.getProcessingStatus();
            if ("PROCESSED".equalsIgnoreCase(existingStatus) || "IGNORED".equalsIgnoreCase(existingStatus)) {
                return "DUPLICATE_IGNORED";
            }
        }

        String outcomeStatus;
        String outcomeMessage = null;
        try {
            switch (eventType) {
                case "charge.success" -> {
                    if (!reference.isEmpty()) {
                        paymentRepository.findByReference(reference).ifPresent(tx -> {
                            if (!tx.isSettled()) {
                                PaystackClient.VerifyTransactionResult verified = paystackClient.verifyTransaction(reference);
                                applyVerificationResult(tx, verified);
                            }
                        });
                    }
                    outcomeStatus = "PROCESSED";
                }
                case "charge.failed" -> {
                    if (!reference.isEmpty()) {
                        paymentRepository.findByReference(reference).ifPresent(tx ->
                                tx.markFailed(data.path("gateway_response").asText("Charge failed"),
                                        data.path("gateway_response").asText(null)));
                    }
                    outcomeStatus = "PROCESSED";
                }
                case "transfer.success" -> {
                    if (!reference.isEmpty()) {
                        payoutService.handleTransferWebhookSuccess(reference, data.path("status").asText("success"));
                    }
                    outcomeStatus = "PROCESSED";
                }
                case "transfer.failed" -> {
                    if (!reference.isEmpty()) {
                        payoutService.handleTransferWebhookFailed(
                                reference,
                                data.path("reason").asText("Transfer failed"),
                                data.path("status").asText("failed"));
                    }
                    outcomeStatus = "PROCESSED";
                }
                case "transfer.reversed" -> {
                    if (!reference.isEmpty()) {
                        payoutService.handleTransferWebhookReversed(
                                reference,
                                data.path("reason").asText("Transfer reversed"),
                                data.path("status").asText("reversed"));
                    }
                    outcomeStatus = "PROCESSED";
                }
                default -> {
                    outcomeStatus = "IGNORED";
                    outcomeMessage = "Unhandled event type: " + eventType;
                }
            }
        } catch (Exception ex) {
            upsertWebhookEventOutcomeInRequiresNew(eventKey, eventType, reference, "FAILED", ex.getMessage());
            throw ex;
        }

        PaymentWebhookEventEntity eventRecord = existingEvent != null
                ? existingEvent
                : new PaymentWebhookEventEntity(eventKey, eventType, reference.isEmpty() ? null : reference, true, outcomeStatus);
        eventRecord.markProcessed(outcomeStatus, outcomeMessage);
        webhookEventRepository.save(eventRecord);
        return eventRecord.getProcessingStatus();
    }

    private PaymentTransactionResponse applyVerificationResult(
            PaymentTransactionEntity tx,
            PaystackClient.VerifyTransactionResult verified
    ) {
        String providerStatus = verified.status() == null ? "" : verified.status().trim().toLowerCase(Locale.ROOT);

        if ("success".equals(providerStatus)) {
            if (verified.amountMinor() != tx.getAmountMinor()) {
                persistFailedTransaction(tx, "Amount mismatch detected", verified.gatewayResponse());
                throw DomainException.conflict("Verified payment amount does not match expected amount");
            }
            if (verified.currency() == null || !verified.currency().equalsIgnoreCase(tx.getCurrency())) {
                persistFailedTransaction(tx, "Currency mismatch detected", verified.gatewayResponse());
                throw DomainException.conflict("Verified payment currency does not match expected currency");
            }
            if (verified.customerEmail() != null && !verified.customerEmail().equalsIgnoreCase(tx.getCustomerEmail())) {
                persistFailedTransaction(tx, "Customer email mismatch detected", verified.gatewayResponse());
                throw DomainException.conflict("Verified payment customer does not match expected customer");
            }

            Money money = Money.ofMinor(tx.getAmountMinor(), tx.getCurrency());
            LedgerReceipt receipt;
            String gatewayResponse = verified.gatewayResponse();
            if (tx.getPurpose() == PaymentPurpose.WALLET_TOPUP) {
                receipt = walletFacade.creditWalletTopUp(
                        "PAYSTACK_TOPUP:" + tx.getReference(),
                        tx.getId(),
                        tx.getUserId(),
                        money
                );
            } else {
                UUID orderId = tx.getDeliveryOrderId();
                if (orderId == null) {
                    throw new IllegalStateException("ORDER_ESCROW payment missing deliveryOrderId");
                }
                if (paymentRepository.existsByDeliveryOrderIdAndPurposeAndStatus(
                        orderId, PaymentPurpose.ORDER_ESCROW, PaymentStatus.SUCCESS)) {
                    log.warn("Duplicate ORDER_ESCROW payment {} for already-funded order {}; crediting user {} wallet",
                            tx.getReference(), orderId, tx.getUserId());
                    receipt = walletFacade.creditWalletTopUp(
                            "PAYSTACK_ESCROW_FALLBACK:" + tx.getReference(),
                            tx.getId(),
                            tx.getUserId(),
                            money
                    );
                    gatewayResponse = appendFallbackNote(gatewayResponse, "Credited to wallet (duplicate escrow)");
                    tx.markCreditedToWallet(verified.providerReference(), gatewayResponse, receipt.ledgerEntryId());
                    return PaymentTransactionResponse.from(paymentRepository.save(tx));
                } else {
                    try {
                        deliveryService.confirmEscrowPayment(orderId);
                        receipt = walletFacade.lockOrderEscrow(
                                "PAYSTACK_ESCROW:" + orderId,
                                orderId,
                                money
                        );
                    } catch (DomainException ex) {
                        log.warn("ORDER_ESCROW payment {} succeeded after order {} left AWAITING_PAYMENT ({}); crediting user {} wallet",
                                tx.getReference(), orderId, ex.getMessage(), tx.getUserId());
                        receipt = walletFacade.creditWalletTopUp(
                                "PAYSTACK_ESCROW_FALLBACK:" + tx.getReference(),
                                tx.getId(),
                                tx.getUserId(),
                                money
                        );
                        gatewayResponse = appendFallbackNote(gatewayResponse, "Credited to wallet (order unavailable)");
                        tx.markCreditedToWallet(verified.providerReference(), gatewayResponse, receipt.ledgerEntryId());
                        return PaymentTransactionResponse.from(paymentRepository.save(tx));
                    }
                }
            }

            tx.markSuccess(verified.providerReference(), gatewayResponse, receipt.ledgerEntryId());
            return PaymentTransactionResponse.from(paymentRepository.save(tx));
        }

        if ("abandoned".equals(providerStatus)) {
            tx.markAbandoned(verified.gatewayResponse());
        } else if ("failed".equals(providerStatus) || "reversed".equals(providerStatus)) {
            tx.markFailed(verified.gatewayResponse() != null ? verified.gatewayResponse() : "Payment failed", verified.gatewayResponse());
        } else {
            tx.markPending(verified.gatewayResponse());
        }

        return PaymentTransactionResponse.from(paymentRepository.save(tx));
    }

    private void persistFailedTransaction(PaymentTransactionEntity tx, String reason, String gatewayResponse) {
        tx.markFailed(reason, gatewayResponse);
        if (requiresNewTxTemplate == null) {
            paymentRepository.save(tx);
            return;
        }
        requiresNewTxTemplate.executeWithoutResult(status -> {
            PaymentTransactionEntity fresh = paymentRepository.findByReference(tx.getReference()).orElse(tx);
            fresh.markFailed(reason, gatewayResponse);
            paymentRepository.saveAndFlush(fresh);
        });
    }

    private void upsertWebhookEventOutcomeInRequiresNew(
            String eventKey,
            String eventType,
            String reference,
            String processingStatus,
            String errorMessage
    ) {
        if (requiresNewTxTemplate == null) {
            PaymentWebhookEventEntity record = webhookEventRepository.findByEventKey(eventKey)
                    .orElseGet(() -> new PaymentWebhookEventEntity(
                            eventKey,
                            eventType,
                            reference.isEmpty() ? null : reference,
                            true,
                            processingStatus
                    ));
            record.markProcessed(processingStatus, errorMessage);
            webhookEventRepository.save(record);
            return;
        }
        requiresNewTxTemplate.executeWithoutResult(status -> {
            PaymentWebhookEventEntity fresh = webhookEventRepository.findByEventKey(eventKey)
                    .orElseGet(() -> new PaymentWebhookEventEntity(
                            eventKey,
                            eventType,
                            reference.isEmpty() ? null : reference,
                            true,
                            processingStatus
                    ));
            fresh.markProcessed(processingStatus, errorMessage);
            webhookEventRepository.saveAndFlush(fresh);
        });
    }

    private static String appendFallbackNote(String gatewayResponse, String note) {
        if (gatewayResponse == null || gatewayResponse.isBlank()) {
            return note;
        }
        return gatewayResponse + " | " + note;
    }

    private static boolean isOwnerOrAdmin(UUID ownerId, AuthenticatedUser user) {
        return ownerId.equals(user.userId())
                || user.role() == UserRole.ADMIN
                || user.role() == UserRole.SUPER_ADMIN;
    }

    private static String resolveEmail(String requested, UserSummary user) {
        if (requested != null && !requested.isBlank()) {
            return requested.trim().toLowerCase(Locale.ROOT);
        }
        if (user.email() != null && !user.email().isBlank()) {
            return user.email().trim().toLowerCase(Locale.ROOT);
        }
        throw new IllegalArgumentException("Customer email is required to initialize payment");
    }

    static String normalizeGhanaPhone(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Ghana mobile money phone number is required");
        }
        String digits = raw.replaceAll("\\D", "");
        if (digits.startsWith("233") && digits.length() == 12) {
            return "0" + digits.substring(3);
        }
        if (digits.startsWith("0") && digits.length() == 10) {
            return digits;
        }
        throw new IllegalArgumentException("Invalid Ghana mobile money number; expected 10 digits (e.g. 0241234567)");
    }

    private static String generateReference(String prefix) {
        StringBuilder sb = new StringBuilder(14);
        sb.append("DGY-").append(prefix).append('-');
        for (int i = 0; i < 8; i++) {
            sb.append(REF_ALPHABET.charAt(RANDOM.nextInt(REF_ALPHABET.length())));
        }
        return sb.toString();
    }
}
