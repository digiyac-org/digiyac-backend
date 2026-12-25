package com.digiyac.core.payment.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.payment.WithdrawalStatus;
import com.digiyac.core.payment.client.PaystackAmbiguousException;
import com.digiyac.core.payment.client.PaystackClient;
import com.digiyac.core.payment.config.PaystackProperties;
import com.digiyac.core.payment.dto.PayoutRecipientResponse;
import com.digiyac.core.payment.dto.PayoutWithdrawalResponse;
import com.digiyac.core.payment.dto.RegisterPayoutRecipientRequest;
import com.digiyac.core.payment.dto.RequestWithdrawalRequest;
import com.digiyac.core.payment.entity.PayoutRecipientEntity;
import com.digiyac.core.payment.entity.PayoutWithdrawalEntity;
import com.digiyac.core.payment.repository.PayoutRecipientRepository;
import com.digiyac.core.payment.repository.PayoutWithdrawalRepository;
import com.digiyac.core.wallet.WalletFacade;
import com.digiyac.core.wallet.dto.LedgerReceipt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class PayoutService {

    private static final String REF_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PayoutRecipientRepository recipientRepository;
    private final PayoutWithdrawalRepository withdrawalRepository;
    private final PaystackClient paystackClient;
    private final PaystackProperties properties;
    private final IdentityFacade identityFacade;
    private final WalletFacade walletFacade;

    public PayoutService(
            PayoutRecipientRepository recipientRepository,
            PayoutWithdrawalRepository withdrawalRepository,
            PaystackClient paystackClient,
            PaystackProperties properties,
            IdentityFacade identityFacade,
            WalletFacade walletFacade
    ) {
        this.recipientRepository = recipientRepository;
        this.withdrawalRepository = withdrawalRepository;
        this.paystackClient = paystackClient;
        this.properties = properties;
        this.identityFacade = identityFacade;
        this.walletFacade = walletFacade;
    }

    @Transactional
    public PayoutRecipientResponse registerRecipient(
            AuthenticatedUser currentUser,
            RegisterPayoutRecipientRequest request
    ) {
        UserSummary user = requireApprovedCourierOrAdmin(currentUser);
        String phone = PaystackPaymentService.normalizeGhanaPhone(request.accountNumber());
        String currency = properties.normalizedCurrency();

        Optional<PayoutRecipientEntity> existing = recipientRepository
                .findByUserIdAndChannelAndAccountNumber(user.id(), request.channel(), phone);
        if (existing.isPresent()) {
            return PayoutRecipientResponse.from(existing.get());
        }

        PaystackClient.TransferRecipientResult created = paystackClient.createMobileMoneyRecipient(
                request.accountName().trim(),
                phone,
                request.channel(),
                currency
        );

        PayoutRecipientEntity saved = recipientRepository.save(new PayoutRecipientEntity(
                user.id(),
                request.channel(),
                created.bankCode(),
                phone,
                request.accountName().trim(),
                currency,
                created.recipientCode()
        ));

        return PayoutRecipientResponse.from(saved);
    }

    public List<PayoutRecipientResponse> myRecipients(UUID userId) {
        return recipientRepository.findByUserIdAndActiveTrueOrderByCreatedAtDesc(userId).stream()
                .map(PayoutRecipientResponse::from)
                .toList();
    }

    @Transactional
    public PayoutWithdrawalResponse requestWithdrawal(
            AuthenticatedUser currentUser,
            RequestWithdrawalRequest request
    ) {
        UserSummary user = requireApprovedCourierOrAdmin(currentUser);
        String currency = properties.normalizedCurrency();

        long min = properties.minWithdrawalMinor() > 0 ? properties.minWithdrawalMinor() : 2_000L;
        long max = properties.maxWithdrawalMinor() > 0 ? properties.maxWithdrawalMinor() : 500_000L;
        if (request.amountMinor() < min) {
            throw new IllegalArgumentException("Minimum withdrawal is " + min + " pesewas");
        }
        if (request.amountMinor() > max) {
            throw new IllegalArgumentException("Maximum single withdrawal is " + max + " pesewas");
        }

        PayoutRecipientEntity recipient = recipientRepository
                .findByIdAndUserId(request.recipientId(), user.id())
                .filter(PayoutRecipientEntity::isActive)
                .orElseThrow(() -> DomainException.notFound("Registered payout recipient not found"));

        String reference = generateReference();
        String reason = request.reason() != null && !request.reason().isBlank()
                ? request.reason().trim()
                : "DIGIYAC courier payout";

        PayoutWithdrawalEntity withdrawal = withdrawalRepository.save(new PayoutWithdrawalEntity(
                reference,
                user.id(),
                recipient.getId(),
                request.amountMinor(),
                currency,
                reason
        ));

        Money amount = Money.ofMinor(request.amountMinor(), currency);
        LedgerReceipt holdReceipt = walletFacade.initiateWithdrawalHold(
                "PAYOUT_HOLD:" + reference,
                withdrawal.getId(),
                user.id(),
                amount
        );
        withdrawal.markHoldPlaced(holdReceipt.ledgerEntryId());
        withdrawalRepository.save(withdrawal);

        try {
            PaystackClient.TransferResult transfer = paystackClient.initiateTransfer(
                    request.amountMinor(),
                    recipient.getPaystackRecipientCode(),
                    reference,
                    reason
            );
            String transferStatus = transfer.status() == null ? "pending" : transfer.status().trim().toLowerCase(Locale.ROOT);
            if ("failed".equals(transferStatus)) {
                LedgerReceipt rev = walletFacade.reverseFailedWithdrawal(
                        "PAYOUT_REVERSED:" + reference, withdrawal.getId(), user.id(), amount);
                withdrawal.markFailed("Transfer rejected by provider", transferStatus, rev.ledgerEntryId());
            } else if ("success".equals(transferStatus)) {
                LedgerReceipt fin = walletFacade.finalizeWithdrawal(
                        "PAYOUT_SETTLED:" + reference, withdrawal.getId(), user.id(), amount);
                withdrawal.markSuccess(transferStatus, fin.ledgerEntryId());
            } else {
                withdrawal.markProcessing(transfer.transferCode(), transferStatus);
            }
        } catch (PaystackAmbiguousException ex) {
            // Outcome unknown (timeout / 5xx): keep funds locked until verified via webhook or verify endpoint.
            withdrawal.markProcessing(withdrawal.getPaystackTransferCode(), "uncertain_timeout");
            return PayoutWithdrawalResponse.from(withdrawalRepository.save(withdrawal));
        } catch (RuntimeException ex) {
            LedgerReceipt rev = walletFacade.reverseFailedWithdrawal(
                    "PAYOUT_REVERSED:" + reference, withdrawal.getId(), user.id(), amount);
            withdrawal.markFailed(ex.getMessage(), "error", rev.ledgerEntryId());
            withdrawalRepository.save(withdrawal);
            throw ex;
        }

        return PayoutWithdrawalResponse.from(withdrawalRepository.save(withdrawal));
    }

    @Transactional
    public PayoutWithdrawalResponse verifyWithdrawal(String reference, AuthenticatedUser currentUser) {
        PayoutWithdrawalEntity withdrawal = withdrawalRepository.findByReference(reference.trim())
                .orElseThrow(() -> DomainException.notFound("Withdrawal not found"));
        if (!withdrawal.getUserId().equals(currentUser.userId())
                && currentUser.role() != UserRole.ADMIN
                && currentUser.role() != UserRole.SUPER_ADMIN) {
            throw DomainException.forbidden("You do not have permission to view this withdrawal");
        }

        if (withdrawal.getStatus() == WithdrawalStatus.SUCCESS
                || withdrawal.getStatus() == WithdrawalStatus.FAILED
                || withdrawal.getStatus() == WithdrawalStatus.REVERSED) {
            return PayoutWithdrawalResponse.from(withdrawal);
        }

        PaystackClient.TransferVerifyResult verified = paystackClient.verifyTransfer(withdrawal.getReference());
        applyTransferStatus(withdrawal, verified.status(), verified.failureReason());
        return PayoutWithdrawalResponse.from(withdrawalRepository.save(withdrawal));
    }

    public PayoutWithdrawalResponse getByReference(String reference, AuthenticatedUser currentUser) {
        PayoutWithdrawalEntity withdrawal = withdrawalRepository.findByReference(reference.trim())
                .orElseThrow(() -> DomainException.notFound("Withdrawal not found"));
        if (!withdrawal.getUserId().equals(currentUser.userId())
                && currentUser.role() != UserRole.ADMIN
                && currentUser.role() != UserRole.SUPER_ADMIN) {
            throw DomainException.forbidden("You do not have permission to view this withdrawal");
        }
        return PayoutWithdrawalResponse.from(withdrawal);
    }

    public List<PayoutWithdrawalResponse> myWithdrawals(UUID userId) {
        return withdrawalRepository.findTop50ByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(PayoutWithdrawalResponse::from)
                .toList();
    }

    @Transactional
    public void handleTransferWebhookSuccess(String reference, String providerStatus) {
        withdrawalRepository.findByReference(reference).ifPresent(w -> applyTransferStatus(w, "success", null));
    }

    @Transactional
    public void handleTransferWebhookFailed(String reference, String reason, String providerStatus) {
        withdrawalRepository.findByReference(reference).ifPresent(w -> applyTransferStatus(w, "failed", reason));
    }

    @Transactional
    public void handleTransferWebhookReversed(String reference, String reason, String providerStatus) {
        withdrawalRepository.findByReference(reference).ifPresent(w -> applyTransferStatus(w, "reversed", reason));
    }

    private void applyTransferStatus(PayoutWithdrawalEntity withdrawal, String rawStatus, String reason) {
        if (withdrawal.getStatus() == WithdrawalStatus.SUCCESS
                || withdrawal.getStatus() == WithdrawalStatus.FAILED
                || withdrawal.getStatus() == WithdrawalStatus.REVERSED) {
            return;
        }
        String status = rawStatus == null ? "" : rawStatus.trim().toLowerCase(Locale.ROOT);
        Money amount = Money.ofMinor(withdrawal.getAmountMinor(), withdrawal.getCurrency());

        if ("success".equals(status)) {
            LedgerReceipt fin = walletFacade.finalizeWithdrawal(
                    "PAYOUT_SETTLED:" + withdrawal.getReference(), withdrawal.getId(), withdrawal.getUserId(), amount);
            withdrawal.markSuccess(status, fin.ledgerEntryId());
            withdrawalRepository.save(withdrawal);
        } else if ("failed".equals(status)) {
            LedgerReceipt rev = walletFacade.reverseFailedWithdrawal(
                    "PAYOUT_REVERSED:" + withdrawal.getReference(), withdrawal.getId(), withdrawal.getUserId(), amount);
            withdrawal.markFailed(reason != null ? reason : "Transfer failed", status, rev.ledgerEntryId());
            withdrawalRepository.save(withdrawal);
        } else if ("reversed".equals(status)) {
            LedgerReceipt rev = walletFacade.reverseFailedWithdrawal(
                    "PAYOUT_REVERSED:" + withdrawal.getReference(), withdrawal.getId(), withdrawal.getUserId(), amount);
            withdrawal.markReversed(reason != null ? reason : "Transfer reversed", status, rev.ledgerEntryId());
            withdrawalRepository.save(withdrawal);
        }
    }

    private UserSummary requireApprovedCourierOrAdmin(AuthenticatedUser currentUser) {
        UserSummary user = identityFacade.requireActiveUser(currentUser.userId());
        if (user.role() == UserRole.RUNNER && user.universityId() != null) {
            identityFacade.verifyEligibleRunner(user.id(), user.universityId());
            return user;
        }
        if (user.role() == UserRole.ADMIN || user.role() == UserRole.SUPER_ADMIN) {
            return user;
        }
        throw DomainException.forbidden("Only approved couriers can register payout accounts or withdraw funds");
    }

    private static String generateReference() {
        StringBuilder sb = new StringBuilder(16);
        sb.append("DGY-WDL-");
        for (int i = 0; i < 8; i++) {
            sb.append(REF_ALPHABET.charAt(RANDOM.nextInt(REF_ALPHABET.length())));
        }
        return sb.toString();
    }
}
