package com.digiyac.core.payment;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.payment.client.PaystackAmbiguousException;
import com.digiyac.core.payment.client.PaystackClient;
import com.digiyac.core.payment.client.PaystackRestClient;
import com.digiyac.core.payment.config.PaystackProperties;
import com.digiyac.core.payment.dto.PayoutWithdrawalResponse;
import com.digiyac.core.payment.dto.RequestWithdrawalRequest;
import com.digiyac.core.payment.entity.PayoutRecipientEntity;
import com.digiyac.core.payment.entity.PayoutWithdrawalEntity;
import com.digiyac.core.payment.repository.PayoutRecipientRepository;
import com.digiyac.core.payment.repository.PayoutWithdrawalRepository;
import com.digiyac.core.payment.service.PayoutService;
import com.digiyac.core.wallet.LedgerReferenceType;
import com.digiyac.core.wallet.WalletFacade;
import com.digiyac.core.wallet.dto.LedgerReceipt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class PayoutServiceTest {

    private PayoutRecipientRepository recipientRepository;
    private PayoutWithdrawalRepository withdrawalRepository;
    private PaystackClient paystackClient;
    private IdentityFacade identityFacade;
    private WalletFacade walletFacade;
    private PayoutService payoutService;
    private Map<UUID, PayoutWithdrawalEntity> savedWithdrawals;
    private PaystackProperties props;

    private final UUID runnerId = UUID.randomUUID();
    private final UUID universityId = UUID.randomUUID();
    private final UUID recipientId = UUID.randomUUID();
    private final AuthenticatedUser runner = new AuthenticatedUser(runnerId, UserRole.RUNNER, universityId, "+233240000111");
    private final AuthenticatedUser customer = new AuthenticatedUser(UUID.randomUUID(), UserRole.CUSTOMER, universityId, "+233240000222");

    @BeforeEach
    void setUp() {
        recipientRepository = Mockito.mock(PayoutRecipientRepository.class);
        withdrawalRepository = Mockito.mock(PayoutWithdrawalRepository.class);
        paystackClient = Mockito.mock(PaystackClient.class);
        identityFacade = Mockito.mock(IdentityFacade.class);
        walletFacade = Mockito.mock(WalletFacade.class);
        savedWithdrawals = new HashMap<>();

        props = new PaystackProperties(
                "sk_test_payout", "", "https://api.paystack.co", "GHS", "http://localhost:3000/payment/callback", 5000, 15000, 2000, 500000
        );
        payoutService = new PayoutService(recipientRepository, withdrawalRepository, paystackClient, props, identityFacade, walletFacade);

        when(identityFacade.requireActiveUser(runnerId)).thenReturn(new UserSummary(
                runnerId, universityId, "Kojo Runner", "+233240000111", "kojo@example.com", UserRole.RUNNER, AccountTier.STANDARD, false
        ));
        when(identityFacade.requireActiveUser(customer.userId())).thenReturn(new UserSummary(
                customer.userId(), universityId, "Regular Customer", "+233240000222", "cust@example.com", UserRole.CUSTOMER, AccountTier.STANDARD, false
        ));
        when(withdrawalRepository.save(any(PayoutWithdrawalEntity.class))).thenAnswer(inv -> {
            PayoutWithdrawalEntity w = inv.getArgument(0);
            if (w.getId() == null) w.setIdForTest(UUID.randomUUID());
            savedWithdrawals.put(w.getId(), w);
            return w;
        });
        when(withdrawalRepository.saveAndFlush(any(PayoutWithdrawalEntity.class))).thenAnswer(inv -> {
            PayoutWithdrawalEntity w = inv.getArgument(0);
            if (w.getId() == null) w.setIdForTest(UUID.randomUUID());
            savedWithdrawals.put(w.getId(), w);
            return w;
        });
        when(withdrawalRepository.findById(any(UUID.class))).thenAnswer(inv ->
                Optional.ofNullable(savedWithdrawals.get(inv.getArgument(0))));
    }

    @Test
    void initiatesWithdrawalAndStaysProcessingWhenProviderReturnsPending() {
        PayoutRecipientEntity recipient = new PayoutRecipientEntity(
                runnerId, PayoutChannel.MTN_MOMO, "MTN", "0240000111", "Kojo Runner", "GHS", "RCP_test123"
        );
        when(recipientRepository.findByIdAndUserId(recipientId, runnerId)).thenReturn(Optional.of(recipient));
        when(walletFacade.initiateWithdrawalHold(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYOUT_HOLD:test", LedgerReferenceType.PAYOUT_HOLD, UUID.randomUUID(), Instant.now()));
        when(paystackClient.initiateTransfer(eq(5000L), eq("RCP_test123"), anyString(), anyString()))
                .thenReturn(new PaystackClient.TransferResult("TRF_abc", "DGY-WDL-1", "pending", "Queued"));

        PayoutWithdrawalResponse res = payoutService.requestWithdrawal(runner, new RequestWithdrawalRequest(recipientId, 5000L, "Cash out"));

        assertEquals(WithdrawalStatus.PROCESSING, res.status());
        assertEquals("TRF_abc", res.paystackTransferCode());
        verify(walletFacade, never()).finalizeWithdrawal(anyString(), any(), any(), any());
        verify(walletFacade, never()).reverseFailedWithdrawal(anyString(), any(), any(), any());
    }

    @Test
    void reversesHoldWhenPaystackRejectsTransfer() {
        PayoutRecipientEntity recipient = new PayoutRecipientEntity(
                runnerId, PayoutChannel.MTN_MOMO, "MTN", "0240000111", "Kojo Runner", "GHS", "RCP_test123"
        );
        when(recipientRepository.findByIdAndUserId(recipientId, runnerId)).thenReturn(Optional.of(recipient));
        when(walletFacade.initiateWithdrawalHold(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYOUT_HOLD:test", LedgerReferenceType.PAYOUT_HOLD, UUID.randomUUID(), Instant.now()));
        when(paystackClient.initiateTransfer(eq(5000L), eq("RCP_test123"), anyString(), anyString()))
                .thenReturn(new PaystackClient.TransferResult("TRF_fail", "DGY-WDL-2", "failed", "Declined"));
        when(walletFacade.reverseFailedWithdrawal(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYOUT_REVERSED:test", LedgerReferenceType.PAYOUT_REVERSED, UUID.randomUUID(), Instant.now()));

        PayoutWithdrawalResponse res = payoutService.requestWithdrawal(runner, new RequestWithdrawalRequest(recipientId, 5000L, "Cash out"));

        assertEquals(WithdrawalStatus.FAILED, res.status());
        verify(walletFacade).reverseFailedWithdrawal(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS")));
    }

    @Test
    void failsFastWhenWalletBalanceInsufficient() {
        PayoutRecipientEntity recipient = new PayoutRecipientEntity(
                runnerId, PayoutChannel.MTN_MOMO, "MTN", "0240000111", "Kojo Runner", "GHS", "RCP_test123"
        );
        when(recipientRepository.findByIdAndUserId(recipientId, runnerId)).thenReturn(Optional.of(recipient));
        when(walletFacade.initiateWithdrawalHold(anyString(), any(), eq(runnerId), any()))
                .thenThrow(DomainException.conflict("Insufficient available balance for withdrawal"));

        assertThrows(DomainException.class, () -> payoutService.requestWithdrawal(runner, new RequestWithdrawalRequest(recipientId, 50000L, "Cash out")));
        verify(paystackClient, never()).initiateTransfer(anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void rejectsNonCourierWithdrawalRequest() {
        assertThrows(DomainException.class, () -> payoutService.requestWithdrawal(customer, new RequestWithdrawalRequest(recipientId, 5000L, "Cash out")));
    }

    @Test
    void keepsHoldLockedOnTransferTimeoutToPreventDoublePayout() {
        PayoutRecipientEntity recipient = new PayoutRecipientEntity(
                runnerId, PayoutChannel.AT_MONEY, "ATL", "0270000111", "Kojo Runner", "GHS", "RCP_atl123"
        );
        when(recipientRepository.findByIdAndUserId(recipientId, runnerId)).thenReturn(Optional.of(recipient));
        when(walletFacade.initiateWithdrawalHold(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYOUT_HOLD:timeout", LedgerReferenceType.PAYOUT_HOLD, UUID.randomUUID(), Instant.now()));
        when(paystackClient.initiateTransfer(eq(5000L), eq("RCP_atl123"), anyString(), anyString()))
                .thenThrow(new PaystackAmbiguousException("Read timed out"));

        PayoutWithdrawalResponse res = payoutService.requestWithdrawal(runner, new RequestWithdrawalRequest(recipientId, 5000L, "Cash out"));

        assertEquals(WithdrawalStatus.PROCESSING, res.status());
        assertEquals("uncertain_timeout", res.providerStatus());
        verify(walletFacade, never()).reverseFailedWithdrawal(anyString(), any(), any(), any());
        verify(walletFacade, never()).finalizeWithdrawal(anyString(), any(), any(), any());
    }

    @Test
    void commitsHoldTransactionBeforeCallingPaystackAndKeepsHoldLockedOnUnexpectedRuntimeException() {
        PlatformTransactionManager txManager = Mockito.mock(PlatformTransactionManager.class);
        SimpleTransactionStatus phase1Status = new SimpleTransactionStatus();
        SimpleTransactionStatus phase3Status = new SimpleTransactionStatus();
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(phase1Status, phase3Status);

        PayoutService txPayoutService = new PayoutService(
                recipientRepository, withdrawalRepository, paystackClient, props, identityFacade, walletFacade, txManager);

        PayoutRecipientEntity recipient = new PayoutRecipientEntity(
                runnerId, PayoutChannel.MTN_MOMO, "MTN", "0240000111", "Kojo Runner", "GHS", "RCP_phase1"
        );
        when(recipientRepository.findByIdAndUserId(recipientId, runnerId)).thenReturn(Optional.of(recipient));
        when(walletFacade.initiateWithdrawalHold(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYOUT_HOLD:p1", LedgerReferenceType.PAYOUT_HOLD, UUID.randomUUID(), Instant.now()));
        when(paystackClient.initiateTransfer(eq(5000L), eq("RCP_phase1"), anyString(), anyString()))
                .thenThrow(new IllegalStateException("Unexpected JSON parse error after Paystack accepted"));

        assertThrows(IllegalStateException.class, () ->
                txPayoutService.requestWithdrawal(runner, new RequestWithdrawalRequest(recipientId, 5000L, "Cash out")));

        // Phase 1 hold MUST commit BEFORE Paystack HTTP call is made
        InOrder order = inOrder(walletFacade, txManager, paystackClient);
        order.verify(walletFacade).initiateWithdrawalHold(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS")));
        order.verify(txManager).commit(phase1Status);
        order.verify(paystackClient).initiateTransfer(eq(5000L), eq("RCP_phase1"), anyString(), anyString());
        order.verify(txManager).commit(phase3Status);

        // Hold MUST stay locked (never reversed on unexpected RuntimeException)
        verify(walletFacade, never()).reverseFailedWithdrawal(anyString(), any(), any(), any());
        PayoutWithdrawalEntity persisted = savedWithdrawals.values().iterator().next();
        assertEquals(WithdrawalStatus.PROCESSING, persisted.getStatus());
        assertEquals("uncertain_error", persisted.getProviderStatus());
    }

    @Test
    void reversesHoldAndCommitsFailedStatusOnDefinitePaystack4xxDomainException() {
        PayoutRecipientEntity recipient = new PayoutRecipientEntity(
                runnerId, PayoutChannel.MTN_MOMO, "MTN", "0240000111", "Kojo Runner", "GHS", "RCP_4xx"
        );
        when(recipientRepository.findByIdAndUserId(recipientId, runnerId)).thenReturn(Optional.of(recipient));
        when(walletFacade.initiateWithdrawalHold(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYOUT_HOLD:4xx", LedgerReferenceType.PAYOUT_HOLD, UUID.randomUUID(), Instant.now()));
        when(paystackClient.initiateTransfer(eq(5000L), eq("RCP_4xx"), anyString(), anyString()))
                .thenThrow(DomainException.conflict("Payment provider rejected request: Invalid recipient"));
        when(walletFacade.reverseFailedWithdrawal(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS"))))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "PAYOUT_REVERSED:4xx", LedgerReferenceType.PAYOUT_REVERSED, UUID.randomUUID(), Instant.now()));

        assertThrows(DomainException.class, () ->
                payoutService.requestWithdrawal(runner, new RequestWithdrawalRequest(recipientId, 5000L, "Cash out")));

        verify(walletFacade).reverseFailedWithdrawal(anyString(), any(), eq(runnerId), eq(Money.ofMinor(5000L, "GHS")));
        PayoutWithdrawalEntity persisted = savedWithdrawals.values().iterator().next();
        assertEquals(WithdrawalStatus.FAILED, persisted.getStatus());
    }

    @Test
    void verifyWithdrawalRejectsAmountOrCurrencyMismatch() {
        PayoutWithdrawalEntity withdrawal = new PayoutWithdrawalEntity(
                "DGY-WDL-MISMATCH", runnerId, recipientId, 5000L, "GHS", "Cash out"
        );
        withdrawal.setIdForTest(UUID.randomUUID());
        when(withdrawalRepository.findByReference("DGY-WDL-MISMATCH")).thenReturn(Optional.of(withdrawal));
        when(paystackClient.verifyTransfer("DGY-WDL-MISMATCH"))
                .thenReturn(new PaystackClient.TransferVerifyResult("DGY-WDL-MISMATCH", "TRF_1", "success", 9999L, "GHS", null));

        assertThrows(DomainException.class, () -> payoutService.verifyWithdrawal("DGY-WDL-MISMATCH", runner));
        verify(walletFacade, never()).finalizeWithdrawal(anyString(), any(), any(), any());

        when(paystackClient.verifyTransfer("DGY-WDL-MISMATCH"))
                .thenReturn(new PaystackClient.TransferVerifyResult("DGY-WDL-MISMATCH", "TRF_1", "success", 5000L, "NGN", null));

        assertThrows(DomainException.class, () -> payoutService.verifyWithdrawal("DGY-WDL-MISMATCH", runner));
        verify(walletFacade, never()).finalizeWithdrawal(anyString(), any(), any(), any());
    }

    @Test
    void postSettlementTransferReversalCallsReverseSettledWithdrawal() {
        PayoutWithdrawalEntity withdrawal = new PayoutWithdrawalEntity(
                "DGY-WDL-REVPOST", runnerId, recipientId, 5000L, "GHS", "Cash out"
        );
        withdrawal.setIdForTest(UUID.randomUUID());
        withdrawal.markSuccess("success", UUID.randomUUID());

        when(withdrawalRepository.findByReference("DGY-WDL-REVPOST")).thenReturn(Optional.of(withdrawal));
        when(paystackClient.verifyTransfer("DGY-WDL-REVPOST"))
                .thenReturn(new PaystackClient.TransferVerifyResult("DGY-WDL-REVPOST", "TRF_rev", "reversed", 5000L, "GHS", "Bank bounced"));
        when(walletFacade.reverseSettledWithdrawal(eq(withdrawal.getId()), eq(runnerId), eq(Money.ofMinor(5000L, "GHS")), eq("DGY-WDL-REVPOST")))
                .thenReturn(new LedgerReceipt(UUID.randomUUID(), "WITHDRAWAL_SETTLED_REVERSAL:DGY-WDL-REVPOST", LedgerReferenceType.PAYOUT_REVERSED, withdrawal.getId(), Instant.now()));

        payoutService.handleTransferWebhookReversed("DGY-WDL-REVPOST", "Bank bounced", "reversed");

        assertEquals(WithdrawalStatus.REVERSED, withdrawal.getStatus());
        verify(walletFacade).reverseSettledWithdrawal(eq(withdrawal.getId()), eq(runnerId), eq(Money.ofMinor(5000L, "GHS")), eq("DGY-WDL-REVPOST"));
        verify(walletFacade, never()).reverseFailedWithdrawal(anyString(), any(), any(), any());
    }

    @Test
    void paystackRestClientTreatsHttp408AsAmbiguousException() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.paystack.co");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        PaystackRestClient restClient = new PaystackRestClient(props, builder.build());

        server.expect(requestTo("https://api.paystack.co/transfer"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.REQUEST_TIMEOUT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"status\":false,\"message\":\"Request Timeout\"}"));

        assertThrows(PaystackAmbiguousException.class, () ->
                restClient.initiateTransfer(5000L, "RCP_408", "DGY-WDL-408", "Cash out"));
        server.verify();
    }
}
