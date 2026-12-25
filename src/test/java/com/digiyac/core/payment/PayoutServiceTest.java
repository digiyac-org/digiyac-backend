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
import org.mockito.Mockito;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PayoutServiceTest {

    private PayoutRecipientRepository recipientRepository;
    private PayoutWithdrawalRepository withdrawalRepository;
    private PaystackClient paystackClient;
    private IdentityFacade identityFacade;
    private WalletFacade walletFacade;
    private PayoutService payoutService;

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

        PaystackProperties props = new PaystackProperties(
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
            return w;
        });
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
}
