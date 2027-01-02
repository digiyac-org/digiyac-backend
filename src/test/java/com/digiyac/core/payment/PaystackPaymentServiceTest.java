package com.digiyac.core.payment;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.service.DeliveryService;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.payment.client.PaystackClient;
import com.digiyac.core.payment.config.PaystackProperties;
import com.digiyac.core.payment.dto.InitializePaymentRequest;
import com.digiyac.core.payment.dto.PaymentTransactionResponse;
import com.digiyac.core.payment.entity.PaymentTransactionEntity;
import com.digiyac.core.payment.entity.PaymentWebhookEventEntity;
import com.digiyac.core.payment.repository.PaymentTransactionRepository;
import com.digiyac.core.payment.repository.PaymentWebhookEventRepository;
import com.digiyac.core.payment.service.PaystackPaymentService;
import com.digiyac.core.payment.service.PaystackSignatureVerifier;
import com.digiyac.core.payment.service.PayoutService;
import com.digiyac.core.wallet.LedgerReferenceType;
import com.digiyac.core.wallet.WalletFacade;
import com.digiyac.core.wallet.dto.LedgerReceipt;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaystackPaymentServiceTest {

    private static final String SECRET = "sk_test_service_secret";

    private PaymentTransactionRepository paymentRepository;
    private PaymentWebhookEventRepository webhookRepository;
    private PaystackClient paystackClient;
    private IdentityFacade identityFacade;
    private WalletFacade walletFacade;
    private DeliveryService deliveryService;
    private PayoutService payoutService;
    private PaystackPaymentService service;

    private final UUID userId = UUID.randomUUID();
    private final UUID otherUserId = UUID.randomUUID();
    private final AuthenticatedUser user = new AuthenticatedUser(userId, UserRole.CUSTOMER, UUID.randomUUID(), "+233241234567");
    private final AuthenticatedUser otherUser = new AuthenticatedUser(otherUserId, UserRole.CUSTOMER, UUID.randomUUID(), "+233249999999");

    @BeforeEach
    void setUp() {
        paymentRepository = Mockito.mock(PaymentTransactionRepository.class);
        webhookRepository = Mockito.mock(PaymentWebhookEventRepository.class);
        paystackClient = Mockito.mock(PaystackClient.class);
        identityFacade = Mockito.mock(IdentityFacade.class);
        walletFacade = Mockito.mock(WalletFacade.class);
        deliveryService = Mockito.mock(DeliveryService.class);
        payoutService = Mockito.mock(PayoutService.class);

        PaystackProperties props = new PaystackProperties(
                SECRET, "", "https://api.paystack.co", "GHS", "http://localhost:3000/payment/callback", 5000, 15000, 2000, 500000
        );
        service = new PaystackPaymentService(
                paymentRepository,
                webhookRepository,
                paystackClient,
                new PaystackSignatureVerifier(props),
                props,
                identityFacade,
                walletFacade,
                deliveryService,
                payoutService,
                new ObjectMapper()
        );

        when(paymentRepository.save(any(PaymentTransactionEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(webhookRepository.save(any(PaymentWebhookEventEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(identityFacade.requireActiveUser(userId)).thenReturn(new UserSummary(
                userId, UUID.randomUUID(), "Ama Mensah", "+233241234567", "ama@example.com", UserRole.CUSTOMER, AccountTier.STANDARD, false
        ));
    }

    @Test
    void initializesMtnMobileMoneyTopUpAsPending() {
        when(paystackClient.chargeMobileMoney(eq("ama@example.com"), eq(5000L), eq("GHS"), anyString(), eq("0241234567"), eq(PaymentChannel.MTN_MOMO)))
                .thenReturn(new PaystackClient.MobileMoneyChargeResult("DGY-TOP-1", "pay_offline", "Approve on phone", "Pending"));

        PaymentTransactionResponse res = service.initializePayment(user, new InitializePaymentRequest(
                PaymentPurpose.WALLET_TOPUP, PaymentChannel.MTN_MOMO, 5000L, null, "ama@example.com", "+233 24 123 4567"
        ));

        assertEquals(PaymentStatus.PENDING, res.status());
        assertEquals(5000L, res.amountMinor());
        assertEquals("GHS", res.currency());
        verify(walletFacade, never()).creditWalletTopUp(anyString(), any(), any(), any());
    }

    @Test
    void initializesCardCheckoutWithAuthorizationUrl() {
        when(paystackClient.initializeTransaction(eq("ama@example.com"), eq(10000L), eq("GHS"), anyString(), anyString(), any()))
                .thenReturn(new PaystackClient.InitializeResult("https://checkout.paystack.com/test123", "ac_test123", "DGY-TOP-2"));

        PaymentTransactionResponse res = service.initializePayment(user, new InitializePaymentRequest(
                PaymentPurpose.WALLET_TOPUP, PaymentChannel.CARD, 10000L, null, "ama@example.com", null
        ));

        assertEquals(PaymentStatus.INITIALIZED, res.status());
        assertEquals("https://checkout.paystack.com/test123", res.authorizationUrl());
    }

    @Test
    void verifiesAndCreditsWalletTopUpOnce() {
        PaymentTransactionEntity tx = new PaymentTransactionEntity(
                "DGY-TOP-ABC12345", userId, PaymentPurpose.WALLET_TOPUP, PaymentChannel.MTN_MOMO, null, 2500L, "GHS", "ama@example.com", "0241234567"
        );
        when(paymentRepository.findByReference("DGY-TOP-ABC12345")).thenReturn(Optional.of(tx));
        when(paystackClient.verifyTransaction("DGY-TOP-ABC12345"))
                .thenReturn(new PaystackClient.VerifyTransactionResult("DGY-TOP-ABC12345", "success", 2500L, "GHS", "ama@example.com", "mobile_money", "Approved", "999001"));
        when(walletFacade.creditWalletTopUp(eq("PAYSTACK_TOPUP:DGY-TOP-ABC12345"), any(), eq(userId), eq(Money.ofMinor(2500L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYSTACK_TOPUP:DGY-TOP-ABC12345", LedgerReferenceType.WALLET_TOPUP, UUID.randomUUID(), Instant.now()));

        PaymentTransactionResponse first = service.verifyAndSettle("DGY-TOP-ABC12345", user);
        assertEquals(PaymentStatus.SUCCESS, first.status());

        PaymentTransactionResponse second = service.verifyAndSettle("DGY-TOP-ABC12345", user);
        assertEquals(PaymentStatus.SUCCESS, second.status());
        verify(paystackClient, Mockito.times(1)).verifyTransaction("DGY-TOP-ABC12345");
        verify(walletFacade, Mockito.times(1)).creditWalletTopUp(anyString(), any(), any(), any());
    }

    @Test
    void rejectsAmountMismatchDuringVerification() {
        PaymentTransactionEntity tx = new PaymentTransactionEntity(
                "DGY-TOP-MISMATCH", userId, PaymentPurpose.WALLET_TOPUP, PaymentChannel.CARD, null, 5000L, "GHS", "ama@example.com", null
        );
        when(paymentRepository.findByReference("DGY-TOP-MISMATCH")).thenReturn(Optional.of(tx));
        when(paystackClient.verifyTransaction("DGY-TOP-MISMATCH"))
                .thenReturn(new PaystackClient.VerifyTransactionResult("DGY-TOP-MISMATCH", "success", 4000L, "GHS", "ama@example.com", "card", "Approved", "111"));

        assertThrows(DomainException.class, () -> service.verifyAndSettle("DGY-TOP-MISMATCH", user));
        assertEquals(PaymentStatus.FAILED, tx.getStatus());
        verify(walletFacade, never()).creditWalletTopUp(anyString(), any(), any(), any());
    }

    @Test
    void rejectsCurrencyMismatchDuringVerification() {
        PaymentTransactionEntity tx = new PaymentTransactionEntity(
                "DGY-TOP-BADCUR", userId, PaymentPurpose.WALLET_TOPUP, PaymentChannel.CARD, null, 5000L, "GHS", "ama@example.com", null
        );
        when(paymentRepository.findByReference("DGY-TOP-BADCUR")).thenReturn(Optional.of(tx));
        when(paystackClient.verifyTransaction("DGY-TOP-BADCUR"))
                .thenReturn(new PaystackClient.VerifyTransactionResult("DGY-TOP-BADCUR", "success", 5000L, "NGN", "ama@example.com", "card", "Approved", "112"));

        assertThrows(DomainException.class, () -> service.verifyAndSettle("DGY-TOP-BADCUR", user));
        assertEquals(PaymentStatus.FAILED, tx.getStatus());
        verify(walletFacade, never()).creditWalletTopUp(anyString(), any(), any(), any());
    }

    @Test
    void blocksUnauthorizedUserFromVerifyingAnotherUsersPayment() {
        PaymentTransactionEntity tx = new PaymentTransactionEntity(
                "DGY-TOP-PRIVATE", userId, PaymentPurpose.WALLET_TOPUP, PaymentChannel.CARD, null, 5000L, "GHS", "ama@example.com", null
        );
        when(paymentRepository.findByReference("DGY-TOP-PRIVATE")).thenReturn(Optional.of(tx));

        assertThrows(DomainException.class, () -> service.verifyAndSettle("DGY-TOP-PRIVATE", otherUser));
    }

    @Test
    void fundsOrderEscrowAndConfirmsOrder() {
        UUID orderId = UUID.randomUUID();
        PaymentTransactionEntity tx = new PaymentTransactionEntity(
                "DGY-ESC-11223344", userId, PaymentPurpose.ORDER_ESCROW, PaymentChannel.TELECEL_CASH, orderId, 3000L, "GHS", "ama@example.com", "0201234567"
        );
        when(paymentRepository.findByReference("DGY-ESC-11223344")).thenReturn(Optional.of(tx));
        when(paymentRepository.existsByDeliveryOrderIdAndPurposeAndStatus(orderId, PaymentPurpose.ORDER_ESCROW, PaymentStatus.SUCCESS)).thenReturn(false);
        when(paystackClient.verifyTransaction("DGY-ESC-11223344"))
                .thenReturn(new PaystackClient.VerifyTransactionResult("DGY-ESC-11223344", "success", 3000L, "GHS", "ama@example.com", "mobile_money", "Approved", "555"));
        when(walletFacade.lockOrderEscrow(eq("PAYSTACK_ESCROW:" + orderId), eq(orderId), eq(Money.ofMinor(3000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYSTACK_ESCROW:" + orderId, LedgerReferenceType.ORDER_ESCROW_LOCK, orderId, Instant.now()));
        when(deliveryService.confirmEscrowPayment(orderId)).thenReturn(new DeliveryOrderResponse(
                orderId, "DGY-ORDER1", UUID.randomUUID(), userId, null, "A", "B", 4.9, -1.75, 4.91, -1.76,
                "Kofi", "Pkg", PaymentMode.ESCROW, "GHS", 3000L, OrderStatus.SEARCHING_RUNNER, null, null, null, Instant.now(),
                true, Instant.now()
        ));

        PaymentTransactionResponse res = service.verifyAndSettle("DGY-ESC-11223344", user);
        assertEquals(PaymentStatus.SUCCESS, res.status());
        verify(deliveryService).confirmEscrowPayment(orderId);
    }

    @Test
    void rejectsInvalidWebhookSignature() {
        byte[] body = "{\"event\":\"charge.success\",\"data\":{\"id\":1,\"reference\":\"DGY-TOP-1\"}}".getBytes(StandardCharsets.UTF_8);
        assertThrows(DomainException.class, () -> service.handleWebhook(body, "bad-signature"));
        verify(webhookRepository, never()).save(any());
    }

    @Test
    void ignoresDuplicateWebhookEvents() {
        byte[] body = "{\"event\":\"charge.success\",\"data\":{\"id\":42,\"reference\":\"DGY-TOP-DUP\"}}".getBytes(StandardCharsets.UTF_8);
        String sig = PaystackSignatureVerifier.computeHmacSha512Hex(body, SECRET);
        when(webhookRepository.findByEventKey("charge.success:DGY-TOP-DUP:42"))
                .thenReturn(Optional.of(new PaymentWebhookEventEntity("charge.success:DGY-TOP-DUP:42", "charge.success", "DGY-TOP-DUP", true, "PROCESSED")));

        String result = service.handleWebhook(body, sig);
        assertEquals("DUPLICATE_IGNORED", result);
        verify(paystackClient, never()).verifyTransaction(anyString());
    }

    @Test
    void usesOfficialPaystackGhanaMobileMoneyCodes() {
        assertEquals("mtn", PaymentChannel.MTN_MOMO.getPaystackCode());
        assertEquals("vod", PaymentChannel.TELECEL_CASH.getPaystackCode());
        assertEquals("atl", PaymentChannel.AT_MONEY.getPaystackCode());
        assertEquals("MTN", PayoutChannel.MTN_MOMO.getPaystackBankCode());
        assertEquals("VOD", PayoutChannel.TELECEL_CASH.getPaystackBankCode());
        assertEquals("ATL", PayoutChannel.AT_MONEY.getPaystackBankCode());
    }

    @Test
    void creditsCustomerWalletWhenDuplicateEscrowPaymentSucceedsOnPaystack() {
        UUID orderId = UUID.randomUUID();
        PaymentTransactionEntity tx = new PaymentTransactionEntity(
                "DGY-ESC-DUP00001", userId, PaymentPurpose.ORDER_ESCROW, PaymentChannel.MTN_MOMO, orderId, 3000L, "GHS", "ama@example.com", "0241234567"
        );
        when(paymentRepository.findByReference("DGY-ESC-DUP00001")).thenReturn(Optional.of(tx));
        when(paymentRepository.existsByDeliveryOrderIdAndPurposeAndStatus(orderId, PaymentPurpose.ORDER_ESCROW, PaymentStatus.SUCCESS)).thenReturn(true);
        when(paystackClient.verifyTransaction("DGY-ESC-DUP00001"))
                .thenReturn(new PaystackClient.VerifyTransactionResult("DGY-ESC-DUP00001", "success", 3000L, "GHS", "ama@example.com", "mobile_money", "Approved", "777"));
        when(walletFacade.creditWalletTopUp(eq("PAYSTACK_ESCROW_FALLBACK:DGY-ESC-DUP00001"), any(), eq(userId), eq(Money.ofMinor(3000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYSTACK_ESCROW_FALLBACK:DGY-ESC-DUP00001", LedgerReferenceType.WALLET_TOPUP, UUID.randomUUID(), Instant.now()));

        PaymentTransactionResponse res = service.verifyAndSettle("DGY-ESC-DUP00001", user);

        assertEquals(PaymentStatus.CREDITED_TO_WALLET, res.status());
        assertTrue(res.gatewayResponse().contains("Credited to wallet"));
        verify(walletFacade, Mockito.times(1)).creditWalletTopUp(eq("PAYSTACK_ESCROW_FALLBACK:DGY-ESC-DUP00001"), any(), eq(userId), eq(Money.ofMinor(3000L, "GHS")));
        verify(walletFacade, never()).lockOrderEscrow(anyString(), any(), any());
        verify(deliveryService, never()).confirmEscrowPayment(any());

        // Subsequent verifyAndSettle must return immediately without double-crediting
        PaymentTransactionResponse second = service.verifyAndSettle("DGY-ESC-DUP00001", user);
        assertEquals(PaymentStatus.CREDITED_TO_WALLET, second.status());
        verify(paystackClient, Mockito.times(1)).verifyTransaction("DGY-ESC-DUP00001");
        verify(walletFacade, Mockito.times(1)).creditWalletTopUp(anyString(), any(), any(), any());
    }

    @Test
    void creditsCustomerWalletWhenEscrowPaymentSucceedsAfterOrderWasCancelled() {
        UUID orderId = UUID.randomUUID();
        PaymentTransactionEntity tx = new PaymentTransactionEntity(
                "DGY-ESC-CANC0001", userId, PaymentPurpose.ORDER_ESCROW, PaymentChannel.CARD, orderId, 3000L, "GHS", "ama@example.com", null
        );
        when(paymentRepository.findByReference("DGY-ESC-CANC0001")).thenReturn(Optional.of(tx));
        when(paymentRepository.existsByDeliveryOrderIdAndPurposeAndStatus(orderId, PaymentPurpose.ORDER_ESCROW, PaymentStatus.SUCCESS)).thenReturn(false);
        when(paystackClient.verifyTransaction("DGY-ESC-CANC0001"))
                .thenReturn(new PaystackClient.VerifyTransactionResult("DGY-ESC-CANC0001", "success", 3000L, "GHS", "ama@example.com", "card", "Approved", "778"));
        when(deliveryService.confirmEscrowPayment(orderId))
                .thenThrow(DomainException.conflict("Order is not awaiting escrow payment"));
        when(walletFacade.creditWalletTopUp(eq("PAYSTACK_ESCROW_FALLBACK:DGY-ESC-CANC0001"), any(), eq(userId), eq(Money.ofMinor(3000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYSTACK_ESCROW_FALLBACK:DGY-ESC-CANC0001", LedgerReferenceType.WALLET_TOPUP, UUID.randomUUID(), Instant.now()));

        PaymentTransactionResponse res = service.verifyAndSettle("DGY-ESC-CANC0001", user);

        assertEquals(PaymentStatus.CREDITED_TO_WALLET, res.status());
        assertTrue(res.gatewayResponse().contains("Credited to wallet"));
        verify(walletFacade, Mockito.times(1)).creditWalletTopUp(eq("PAYSTACK_ESCROW_FALLBACK:DGY-ESC-CANC0001"), any(), eq(userId), eq(Money.ofMinor(3000L, "GHS")));
        verify(walletFacade, never()).lockOrderEscrow(anyString(), any(), any());

        // Subsequent verifyAndSettle must return immediately without double-crediting
        PaymentTransactionResponse second = service.verifyAndSettle("DGY-ESC-CANC0001", user);
        assertEquals(PaymentStatus.CREDITED_TO_WALLET, second.status());
        verify(paystackClient, Mockito.times(1)).verifyTransaction("DGY-ESC-CANC0001");
        verify(walletFacade, Mockito.times(1)).creditWalletTopUp(anyString(), any(), any(), any());
    }

    @Test
    void retriesWebhookWhenPreviousAttemptFailedAndTransitionsToProcessed() {
        byte[] body = "{\"event\":\"charge.success\",\"data\":{\"id\":99,\"reference\":\"DGY-TOP-RETRY99\"}}".getBytes(StandardCharsets.UTF_8);
        String sig = PaystackSignatureVerifier.computeHmacSha512Hex(body, SECRET);
        PaymentWebhookEventEntity failedEvent = new PaymentWebhookEventEntity(
                "charge.success:DGY-TOP-RETRY99:99", "charge.success", "DGY-TOP-RETRY99", true, "FAILED");
        when(webhookRepository.findByEventKey("charge.success:DGY-TOP-RETRY99:99"))
                .thenReturn(Optional.of(failedEvent));

        PaymentTransactionEntity tx = new PaymentTransactionEntity(
                "DGY-TOP-RETRY99", userId, PaymentPurpose.WALLET_TOPUP, PaymentChannel.MTN_MOMO, null, 2500L, "GHS", "ama@example.com", "0241234567"
        );
        when(paymentRepository.findByReference("DGY-TOP-RETRY99")).thenReturn(Optional.of(tx));
        when(paystackClient.verifyTransaction("DGY-TOP-RETRY99"))
                .thenReturn(new PaystackClient.VerifyTransactionResult("DGY-TOP-RETRY99", "success", 2500L, "GHS", "ama@example.com", "mobile_money", "Approved", "999"));
        when(walletFacade.creditWalletTopUp(eq("PAYSTACK_TOPUP:DGY-TOP-RETRY99"), any(), eq(userId), eq(Money.ofMinor(2500L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYSTACK_TOPUP:DGY-TOP-RETRY99", LedgerReferenceType.WALLET_TOPUP, UUID.randomUUID(), Instant.now()));

        String result = service.handleWebhook(body, sig);

        assertEquals("PROCESSED", result);
        assertEquals("PROCESSED", failedEvent.getProcessingStatus());
        assertEquals(PaymentStatus.SUCCESS, tx.getStatus());
        verify(paystackClient, Mockito.times(1)).verifyTransaction("DGY-TOP-RETRY99");
        verify(walletFacade, Mockito.times(1)).creditWalletTopUp(eq("PAYSTACK_TOPUP:DGY-TOP-RETRY99"), any(), eq(userId), eq(Money.ofMinor(2500L, "GHS")));
    }

    @Test
    void commitsFailedAuditTransactionInRequiresNewBeforeThrowingOnMismatch() {
        PlatformTransactionManager txManager = Mockito.mock(PlatformTransactionManager.class);
        SimpleTransactionStatus status = new SimpleTransactionStatus();
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(status);

        PaystackProperties props = new PaystackProperties(
                SECRET, "", "https://api.paystack.co", "GHS", "http://localhost:3000/payment/callback", 5000, 15000, 2000, 500000
        );
        PaystackPaymentService txService = new PaystackPaymentService(
                paymentRepository, webhookRepository, paystackClient, new PaystackSignatureVerifier(props),
                props, identityFacade, walletFacade, deliveryService, payoutService, new ObjectMapper(), txManager
        );

        PaymentTransactionEntity tx = new PaymentTransactionEntity(
                "DGY-TOP-AUDIT01", userId, PaymentPurpose.WALLET_TOPUP, PaymentChannel.CARD, null, 5000L, "GHS", "ama@example.com", null
        );
        when(paymentRepository.findByReference("DGY-TOP-AUDIT01")).thenReturn(Optional.of(tx));
        when(paymentRepository.saveAndFlush(any(PaymentTransactionEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        when(paystackClient.verifyTransaction("DGY-TOP-AUDIT01"))
                .thenReturn(new PaystackClient.VerifyTransactionResult("DGY-TOP-AUDIT01", "success", 4000L, "GHS", "ama@example.com", "card", "Approved", "113"));

        assertThrows(DomainException.class, () -> txService.verifyAndSettle("DGY-TOP-AUDIT01", user));
        assertEquals(PaymentStatus.FAILED, tx.getStatus());
        verify(paymentRepository).saveAndFlush(tx);
        verify(txManager).commit(status);
    }

    @Test
    void blocksTravelerRunnerFromInitializingOrViewingOrderEscrowPayment() {
        UUID orderId = UUID.randomUUID();
        UUID travelerId = UUID.randomUUID();
        AuthenticatedUser traveler = new AuthenticatedUser(travelerId, UserRole.RUNNER, UUID.randomUUID(), "+233245555555");

        when(identityFacade.requireActiveUser(travelerId)).thenReturn(new UserSummary(
                travelerId, UUID.randomUUID(), "Kofi Traveler", "+233245555555", "kofi@example.com", UserRole.RUNNER, AccountTier.STANDARD, false
        ));
        when(deliveryService.getOrder(orderId, traveler)).thenReturn(new DeliveryOrderResponse(
                orderId, "DGY-CORR1", UUID.randomUUID(), userId, travelerId, "Accra", "Kumasi",
                5.6, -0.2, 6.68, -1.62, "Receiver", "Laptop", PaymentMode.ESCROW, "GHS", 5000L,
                OrderStatus.AWAITING_PAYMENT, null, null, null, Instant.now(),
                true, Instant.now()
        ));

        DomainException initEx = assertThrows(DomainException.class, () -> service.initializePayment(
                traveler,
                new InitializePaymentRequest(PaymentPurpose.ORDER_ESCROW, PaymentChannel.MTN_MOMO, null, orderId, "kofi@example.com", "0245555555")
        ));
        assertEquals(HttpStatus.FORBIDDEN, initEx.getStatus());

        DomainException viewEx = assertThrows(DomainException.class, () ->
                service.latestEscrowPaymentForOrder(orderId, traveler));
        assertEquals(HttpStatus.FORBIDDEN, viewEx.getStatus());
    }

    @Test
    void blocksEscrowPaymentInitializationBeforeCourierMatches() {
        UUID orderId = UUID.randomUUID();
        when(identityFacade.requireActiveUser(userId)).thenReturn(new UserSummary(
                userId, UUID.randomUUID(), "Ama", "+233241000001", "ama@example.com", UserRole.CUSTOMER, AccountTier.STANDARD, false
        ));
        when(deliveryService.getOrder(orderId, user)).thenReturn(new DeliveryOrderResponse(
                orderId, "DGY-UNMATCH", UUID.randomUUID(), userId, null, "Library", "Hostel",
                4.9, -1.75, 4.91, -1.76, "Receiver", "Books", PaymentMode.ESCROW, "GHS", 1500L,
                OrderStatus.SEARCHING_RUNNER, null, null, null, Instant.now(),
                true, Instant.now()
        ));

        DomainException ex = assertThrows(DomainException.class, () -> service.initializePayment(
                user,
                new InitializePaymentRequest(PaymentPurpose.ORDER_ESCROW, PaymentChannel.MTN_MOMO, null, orderId, "ama@example.com", "0241000001")
        ));
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        verify(paystackClient, never()).chargeMobileMoney(anyString(), Mockito.anyLong(), anyString(), anyString(), anyString(), any());
        verify(paymentRepository, never()).save(any());
    }
}
