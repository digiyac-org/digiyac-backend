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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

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
    private final TransactionTemplate requiresNewTxTemplate;

    public PayoutService(
            PayoutRecipientRepository recipientRepository,
            PayoutWithdrawalRepository withdrawalRepository,
            PaystackClient paystackClient,
            PaystackProperties properties,
            IdentityFacade identityFacade,
            WalletFacade walletFacade
    ) {
        this(recipientRepository, withdrawalRepository, paystackClient, properties, identityFacade, walletFacade, null);
    }

    @Autowired
    public PayoutService(
            PayoutRecipientRepository recipientRepository,
            PayoutWithdrawalRepository withdrawalRepository,
            PaystackClient paystackClient,
            PaystackProperties properties,
            IdentityFacade identityFacade,
            WalletFacade walletFacade,
            PlatformTransactionManager transactionManager
    ) {
        this.recipientRepository = recipientRepository;
        this.withdrawalRepository = withdrawalRepository;
        this.paystackClient = paystackClient;
        this.properties = properties;
        this.identityFacade = identityFacade;
        this.walletFacade = walletFacade;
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

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PayoutWithdrawalResponse requestWithdrawal(
            AuthenticatedUser currentUser,
            RequestWithdrawalRequest request
    ) {
        // Phase 1 (REQUIRES_NEW tx): validate, create withdrawal, place ledger hold, and COMMIT before calling Paystack.
        Phase1Hold hold = runInRequiresNew(() -> {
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

            PayoutWithdrawalEntity withdrawal = withdrawalRepository.saveAndFlush(new PayoutWithdrawalEntity(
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
            withdrawalRepository.saveAndFlush(withdrawal);

            return new Phase1Hold(
                    withdrawal.getId(),
                    reference,
                    user.id(),
                    recipient.getPaystackRecipientCode(),
                    request.amountMinor(),
                    currency,
                    reason
            );
        });

        // Phase 2 (OUTSIDE any DB transaction): call Paystack transfer API.
        PaystackClient.TransferResult transfer = null;
        PaystackAmbiguousException ambiguousEx = null;
        DomainException domainEx = null;
        RuntimeException unexpectedEx = null;
        try {
            transfer = paystackClient.initiateTransfer(
                    hold.amountMinor(),
                    hold.recipientCode(),
                    hold.reference(),
                    hold.reason()
            );
        } catch (PaystackAmbiguousException ex) {
            ambiguousEx = ex;
        } catch (DomainException ex) {
            domainEx = ex;
        } catch (RuntimeException ex) {
            unexpectedEx = ex;
        }

        // Phase 3 (REQUIRES_NEW tx): persist outcome & commit before rethrowing any exception.
        final PaystackClient.TransferResult finalTransfer = transfer;
        final PaystackAmbiguousException finalAmbiguousEx = ambiguousEx;
        final DomainException finalDomainEx = domainEx;
        final RuntimeException finalUnexpectedEx = unexpectedEx;

        PayoutWithdrawalResponse response = runInRequiresNew(() -> {
            PayoutWithdrawalEntity withdrawal = withdrawalRepository.findById(hold.withdrawalId())
                    .orElseThrow(() -> new IllegalStateException("Withdrawal missing after hold commit: " + hold.withdrawalId()));
            Money amount = Money.ofMinor(hold.amountMinor(), hold.currency());

            if (finalAmbiguousEx != null) {
                // Outcome unknown (timeout / 408 / 5xx): keep funds locked in USER_LOCKED.
                withdrawal.markProcessing(withdrawal.getPaystackTransferCode(), "uncertain_timeout");
                return PayoutWithdrawalResponse.from(withdrawalRepository.saveAndFlush(withdrawal));
            }
            if (finalDomainEx != null) {
                // Definite 4xx rejection from Paystack: reverse hold and mark failed.
                LedgerReceipt rev = walletFacade.reverseFailedWithdrawal(
                        "PAYOUT_REVERSED:" + hold.reference(), withdrawal.getId(), hold.userId(), amount);
                withdrawal.markFailed(finalDomainEx.getMessage(), "rejected", rev.ledgerEntryId());
                return PayoutWithdrawalResponse.from(withdrawalRepository.saveAndFlush(withdrawal));
            }
            if (finalUnexpectedEx != null) {
                // Unexpected runtime error after Paystack may have accepted transfer: NEVER reverse hold.
                withdrawal.markProcessing(withdrawal.getPaystackTransferCode(), "uncertain_error");
                return PayoutWithdrawalResponse.from(withdrawalRepository.saveAndFlush(withdrawal));
            }

            String transferStatus = finalTransfer.status() == null
                    ? "pending"
                    : finalTransfer.status().trim().toLowerCase(Locale.ROOT);
            if ("failed".equals(transferStatus)) {
                LedgerReceipt rev = walletFacade.reverseFailedWithdrawal(
                        "PAYOUT_REVERSED:" + hold.reference(), withdrawal.getId(), hold.userId(), amount);
                withdrawal.markFailed("Transfer rejected by provider", transferStatus, rev.ledgerEntryId());
            } else if ("success".equals(transferStatus)) {
                LedgerReceipt fin = walletFacade.finalizeWithdrawal(
                        "PAYOUT_SETTLED:" + hold.reference(), withdrawal.getId(), hold.userId(), amount);
                withdrawal.markSuccess(transferStatus, fin.ledgerEntryId());
            } else {
                withdrawal.markProcessing(finalTransfer.transferCode(), transferStatus);
            }
            return PayoutWithdrawalResponse.from(withdrawalRepository.saveAndFlush(withdrawal));
        });

        if (domainEx != null) {
            throw domainEx;
        }
        if (unexpectedEx != null) {
            throw unexpectedEx;
        }
        return response;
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

        if (withdrawal.getStatus() == WithdrawalStatus.FAILED
                || withdrawal.getStatus() == WithdrawalStatus.REVERSED) {
            return PayoutWithdrawalResponse.from(withdrawal);
        }

        PaystackClient.TransferVerifyResult verified = paystackClient.verifyTransfer(withdrawal.getReference());
        verifyTransferAmountAndCurrency(withdrawal, verified);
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
        verifyAndApplyWebhookTransfer(reference, null);
    }

    @Transactional
    public void handleTransferWebhookFailed(String reference, String reason, String providerStatus) {
        verifyAndApplyWebhookTransfer(reference, reason);
    }

    @Transactional
    public void handleTransferWebhookReversed(String reference, String reason, String providerStatus) {
        verifyAndApplyWebhookTransfer(reference, reason);
    }

    private void verifyAndApplyWebhookTransfer(String reference, String fallbackReason) {
        withdrawalRepository.findByReference(reference).ifPresent(withdrawal -> {
            if (withdrawal.getStatus() == WithdrawalStatus.FAILED
                    || withdrawal.getStatus() == WithdrawalStatus.REVERSED) {
                return;
            }
            PaystackClient.TransferVerifyResult verified = paystackClient.verifyTransfer(withdrawal.getReference());
            verifyTransferAmountAndCurrency(withdrawal, verified);
            String effectiveReason = verified.failureReason() != null && !verified.failureReason().isBlank()
                    ? verified.failureReason()
                    : fallbackReason;
            applyTransferStatus(withdrawal, verified.status(), effectiveReason);
        });
    }

    private void verifyTransferAmountAndCurrency(
            PayoutWithdrawalEntity withdrawal,
            PaystackClient.TransferVerifyResult verified
    ) {
        if (verified.amountMinor() != withdrawal.getAmountMinor()) {
            throw DomainException.conflict("Verified transfer amount does not match expected withdrawal amount");
        }
        if (verified.currency() == null || !withdrawal.getCurrency().equalsIgnoreCase(verified.currency())) {
            throw DomainException.conflict("Verified transfer currency does not match expected withdrawal currency");
        }
    }

    private void applyTransferStatus(PayoutWithdrawalEntity withdrawal, String rawStatus, String reason) {
        if (withdrawal.getStatus() == WithdrawalStatus.FAILED
                || withdrawal.getStatus() == WithdrawalStatus.REVERSED) {
            return;
        }
        String status = rawStatus == null ? "" : rawStatus.trim().toLowerCase(Locale.ROOT);
        Money amount = Money.ofMinor(withdrawal.getAmountMinor(), withdrawal.getCurrency());

        if (withdrawal.getStatus() == WithdrawalStatus.SUCCESS) {
            if ("reversed".equals(status)) {
                LedgerReceipt rev = walletFacade.reverseSettledWithdrawal(
                        withdrawal.getId(), withdrawal.getUserId(), amount, withdrawal.getReference());
                withdrawal.markReversed(
                        reason != null ? reason : "Transfer reversed after settlement",
                        status,
                        rev.ledgerEntryId()
                );
                withdrawalRepository.save(withdrawal);
            }
            return;
        }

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

    private <T> T runInRequiresNew(Supplier<T> action) {
        if (requiresNewTxTemplate == null) {
            return action.get();
        }
        return requiresNewTxTemplate.execute(status -> action.get());
    }

    private record Phase1Hold(
            UUID withdrawalId,
            String reference,
            UUID userId,
            String recipientCode,
            long amountMinor,
            String currency,
            String reason
    ) {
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
