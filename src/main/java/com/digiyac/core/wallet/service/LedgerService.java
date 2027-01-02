package com.digiyac.core.wallet.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.PaymentMode;
import com.digiyac.core.wallet.AccountType;
import com.digiyac.core.wallet.CommissionCalculator;
import com.digiyac.core.wallet.LedgerReferenceType;
import com.digiyac.core.wallet.PostingDirection;
import com.digiyac.core.wallet.SettlementBreakdown;
import com.digiyac.core.wallet.WalletFacade;
import com.digiyac.core.wallet.dto.LedgerReceipt;
import com.digiyac.core.wallet.dto.PlatformFinanceSnapshot;
import com.digiyac.core.wallet.dto.WalletSummaryResponse;
import com.digiyac.core.wallet.dto.WalletTransactionResponse;
import com.digiyac.core.wallet.entity.LedgerEntryEntity;
import com.digiyac.core.wallet.entity.LedgerPostingEntity;
import com.digiyac.core.wallet.entity.WalletAccountEntity;
import com.digiyac.core.wallet.repository.LedgerEntryRepository;
import com.digiyac.core.wallet.repository.LedgerPostingRepository;
import com.digiyac.core.wallet.repository.WalletAccountRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class LedgerService implements WalletFacade {

    private static final Set<String> SUPPORTED_CURRENCIES = Set.of("GHS");

    private final WalletAccountRepository accountRepository;
    private final LedgerEntryRepository entryRepository;
    private final LedgerPostingRepository postingRepository;
    private final long defaultDebtLimitMinor;

    public LedgerService(
            WalletAccountRepository accountRepository,
            LedgerEntryRepository entryRepository,
            LedgerPostingRepository postingRepository,
            @Value("${digiyac.wallet.default-debt-limit-minor:250000}") long defaultDebtLimitMinor
    ) {
        this.accountRepository = accountRepository;
        this.entryRepository = entryRepository;
        this.postingRepository = postingRepository;
        this.defaultDebtLimitMinor = defaultDebtLimitMinor;
    }

    @Override
    @Transactional
    public WalletSummaryResponse getOrCreateUserWallet(UUID userId, String currency) {
        String iso = normalizeCurrency(currency);
        WalletAccountEntity available = getOrCreateUserAccount(userId, AccountType.USER_AVAILABLE, iso);
        WalletAccountEntity locked = getOrCreateUserAccount(userId, AccountType.USER_LOCKED, iso);
        return new WalletSummaryResponse(
                userId,
                iso,
                available.getBalanceMinor(),
                locked.getBalanceMinor(),
                available.getDebtLimitMinor(),
                available.isCashDeliveriesLocked()
        );
    }

    @Override
    @Transactional
    public boolean isCourierBlockedFromCashOrders(UUID runnerId, String currency) {
        WalletAccountEntity available = getOrCreateUserAccount(runnerId, AccountType.USER_AVAILABLE, normalizeCurrency(currency));
        return available.isCashDeliveriesLocked();
    }

    @Override
    @Transactional
    public LedgerReceipt lockOrderEscrow(String idempotencyKey, UUID orderId, Money deliveryFee) {
        requirePositive(deliveryFee);
        WalletAccountEntity clearing = getOrCreateSystemAccount(AccountType.SYSTEM_GATEWAY_CLEARING, deliveryFee.currency());
        WalletAccountEntity escrow = getOrCreateSystemAccount(AccountType.SYSTEM_ESCROW_LIABILITY, deliveryFee.currency());

        return postBalancedEntry(
                idempotencyKey,
                LedgerReferenceType.ORDER_ESCROW_LOCK,
                orderId,
                "Escrow lock for delivery order " + orderId,
                List.of(
                        new PostingLine(clearing, PostingDirection.DEBIT, deliveryFee.amountMinor()),
                        new PostingLine(escrow, PostingDirection.CREDIT, deliveryFee.amountMinor())
                )
        );
    }

    @Transactional
    public LedgerReceipt settleOrderDelivery(
            UUID orderId,
            UUID runnerId,
            PaymentMode paymentMode,
            Money deliveryFee,
            int commissionBps
    ) {
        requirePositive(deliveryFee);
        String idempotencyKey = "ORDER_SETTLEMENT:" + orderId;
        Optional<LedgerEntryEntity> existing = entryRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get().toReceipt();
        }

        WalletAccountEntity runnerAvailable = getOrCreateUserAccount(runnerId, AccountType.USER_AVAILABLE, deliveryFee.currency());
        WalletAccountEntity platformRevenue = getOrCreateSystemAccount(AccountType.SYSTEM_PLATFORM_REVENUE, deliveryFee.currency());

        Money currentBalance = Money.ofMinor(runnerAvailable.getBalanceMinor(), deliveryFee.currency());
        Money debtLimit = Money.ofMinor(runnerAvailable.getDebtLimitMinor(), deliveryFee.currency());

        if (paymentMode == PaymentMode.ESCROW) {
            SettlementBreakdown breakdown = CommissionCalculator.calculateEscrowSettlement(
                    deliveryFee, commissionBps, currentBalance, debtLimit);
            WalletAccountEntity escrow = getOrCreateSystemAccount(AccountType.SYSTEM_ESCROW_LIABILITY, deliveryFee.currency());

            List<PostingLine> lines = new ArrayList<>();
            lines.add(new PostingLine(escrow, PostingDirection.DEBIT, deliveryFee.amountMinor()));
            if (breakdown.runnerWalletDelta().amountMinor() > 0) {
                lines.add(new PostingLine(runnerAvailable, PostingDirection.CREDIT, breakdown.runnerWalletDelta().amountMinor()));
            }
            if (breakdown.platformCommission().amountMinor() > 0) {
                lines.add(new PostingLine(platformRevenue, PostingDirection.CREDIT, breakdown.platformCommission().amountMinor()));
            }

            return postBalancedEntry(
                    idempotencyKey,
                    LedgerReferenceType.ORDER_SETTLEMENT,
                    orderId,
                    "Escrow settlement for delivery order " + orderId,
                    lines
            );
        }

        SettlementBreakdown breakdown = CommissionCalculator.calculateCashOnDeliverySettlement(
                deliveryFee, commissionBps, currentBalance, debtLimit);
        long commissionMinor = breakdown.platformCommission().amountMinor();
        if (commissionMinor == 0) {
            throw new IllegalArgumentException("Pay-on-Delivery commission must be positive to post ledger entry");
        }

        return postBalancedEntry(
                idempotencyKey,
                LedgerReferenceType.ORDER_SETTLEMENT,
                orderId,
                "Pay-on-Delivery commission debit for order " + orderId,
                List.of(
                        new PostingLine(runnerAvailable, PostingDirection.DEBIT, commissionMinor),
                        new PostingLine(platformRevenue, PostingDirection.CREDIT, commissionMinor)
                )
        );
    }

    public boolean isEscrowLocked(UUID orderId) {
        if (orderId == null) {
            return false;
        }
        return entryRepository.existsByReferenceTypeAndReferenceId(LedgerReferenceType.ORDER_ESCROW_LOCK, orderId)
                && !entryRepository.existsByReferenceTypeAndReferenceId(LedgerReferenceType.ORDER_SETTLEMENT, orderId)
                && !entryRepository.existsByReferenceTypeAndReferenceId(LedgerReferenceType.ORDER_ESCROW_REFUND, orderId);
    }

    @Transactional
    public boolean refundEscrowIfLocked(UUID orderId, UUID requesterId, Money deliveryFee) {
        requirePositive(deliveryFee);
        if (!entryRepository.existsByReferenceTypeAndReferenceId(LedgerReferenceType.ORDER_ESCROW_LOCK, orderId)) {
            return false;
        }
        if (entryRepository.existsByReferenceTypeAndReferenceId(LedgerReferenceType.ORDER_SETTLEMENT, orderId)
                || entryRepository.existsByReferenceTypeAndReferenceId(LedgerReferenceType.ORDER_ESCROW_REFUND, orderId)) {
            return false;
        }
        String idempotencyKey = "ORDER_ESCROW_REFUND:" + orderId;
        if (entryRepository.findByIdempotencyKey(idempotencyKey).isPresent()) {
            return false;
        }
        refundOrderEscrowToSender(idempotencyKey, orderId, requesterId, deliveryFee);
        return true;
    }

    @Override
    @Transactional
    public LedgerReceipt refundOrderEscrowToSender(String idempotencyKey, UUID orderId, UUID senderUserId, Money deliveryFee) {
        requirePositive(deliveryFee);
        WalletAccountEntity escrow = getOrCreateSystemAccount(AccountType.SYSTEM_ESCROW_LIABILITY, deliveryFee.currency());
        WalletAccountEntity senderAvailable = getOrCreateUserAccount(senderUserId, AccountType.USER_AVAILABLE, deliveryFee.currency());

        return postBalancedEntry(
                idempotencyKey,
                LedgerReferenceType.ORDER_ESCROW_REFUND,
                orderId,
                "Escrow refund to sender for order " + orderId,
                List.of(
                        new PostingLine(escrow, PostingDirection.DEBIT, deliveryFee.amountMinor()),
                        new PostingLine(senderAvailable, PostingDirection.CREDIT, deliveryFee.amountMinor())
                )
        );
    }

    @Override
    @Transactional
    public LedgerReceipt creditWalletTopUp(String idempotencyKey, UUID referenceId, UUID userId, Money amount) {
        requirePositive(amount);
        WalletAccountEntity clearing = getOrCreateSystemAccount(AccountType.SYSTEM_GATEWAY_CLEARING, amount.currency());
        WalletAccountEntity userAvailable = getOrCreateUserAccount(userId, AccountType.USER_AVAILABLE, amount.currency());

        return postBalancedEntry(
                idempotencyKey,
                LedgerReferenceType.WALLET_TOPUP,
                referenceId,
                "Wallet top-up for user " + userId,
                List.of(
                        new PostingLine(clearing, PostingDirection.DEBIT, amount.amountMinor()),
                        new PostingLine(userAvailable, PostingDirection.CREDIT, amount.amountMinor())
                )
        );
    }

    @Override
    @Transactional
    public LedgerReceipt initiateWithdrawalHold(String idempotencyKey, UUID payoutId, UUID userId, Money amount) {
        requirePositive(amount);
        Optional<LedgerEntryEntity> existing = entryRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get().toReceipt();
        }

        WalletAccountEntity available = getOrCreateUserAccountForUpdate(userId, AccountType.USER_AVAILABLE, amount.currency());
        if (available.getBalanceMinor() < amount.amountMinor()) {
            throw DomainException.conflict("Insufficient available balance for withdrawal");
        }
        WalletAccountEntity locked = getOrCreateUserAccount(userId, AccountType.USER_LOCKED, amount.currency());

        return postBalancedEntry(
                idempotencyKey,
                LedgerReferenceType.PAYOUT_HOLD,
                payoutId,
                "Withdrawal hold for payout " + payoutId,
                List.of(
                        new PostingLine(available, PostingDirection.DEBIT, amount.amountMinor()),
                        new PostingLine(locked, PostingDirection.CREDIT, amount.amountMinor())
                )
        );
    }

    @Override
    @Transactional
    public LedgerReceipt finalizeWithdrawal(String idempotencyKey, UUID payoutId, UUID userId, Money amount) {
        requirePositive(amount);
        WalletAccountEntity locked = getOrCreateUserAccount(userId, AccountType.USER_LOCKED, amount.currency());
        WalletAccountEntity clearing = getOrCreateSystemAccount(AccountType.SYSTEM_GATEWAY_CLEARING, amount.currency());

        return postBalancedEntry(
                idempotencyKey,
                LedgerReferenceType.PAYOUT_SETTLED,
                payoutId,
                "Payout settled for " + payoutId,
                List.of(
                        new PostingLine(locked, PostingDirection.DEBIT, amount.amountMinor()),
                        new PostingLine(clearing, PostingDirection.CREDIT, amount.amountMinor())
                )
        );
    }

    @Override
    @Transactional
    public LedgerReceipt reverseFailedWithdrawal(String idempotencyKey, UUID payoutId, UUID userId, Money amount) {
        requirePositive(amount);
        WalletAccountEntity locked = getOrCreateUserAccount(userId, AccountType.USER_LOCKED, amount.currency());
        WalletAccountEntity available = getOrCreateUserAccount(userId, AccountType.USER_AVAILABLE, amount.currency());

        return postBalancedEntry(
                idempotencyKey,
                LedgerReferenceType.PAYOUT_REVERSED,
                payoutId,
                "Reversed failed payout " + payoutId,
                List.of(
                        new PostingLine(locked, PostingDirection.DEBIT, amount.amountMinor()),
                        new PostingLine(available, PostingDirection.CREDIT, amount.amountMinor())
                )
        );
    }

    @Override
    @Transactional
    public LedgerReceipt reverseSettledWithdrawal(UUID withdrawalId, UUID userId, Money amount, String withdrawalReference) {
        requirePositive(amount);
        if (withdrawalReference == null || withdrawalReference.isBlank()) {
            throw new IllegalArgumentException("withdrawalReference must not be blank");
        }
        WalletAccountEntity clearing = getOrCreateSystemAccount(AccountType.SYSTEM_GATEWAY_CLEARING, amount.currency());
        WalletAccountEntity available = getOrCreateUserAccount(userId, AccountType.USER_AVAILABLE, amount.currency());

        return postBalancedEntry(
                "WITHDRAWAL_SETTLED_REVERSAL:" + withdrawalReference,
                LedgerReferenceType.PAYOUT_REVERSED,
                withdrawalId,
                "Reversed settled payout " + withdrawalReference,
                List.of(
                        new PostingLine(clearing, PostingDirection.DEBIT, amount.amountMinor()),
                        new PostingLine(available, PostingDirection.CREDIT, amount.amountMinor())
                )
        );
    }

    @Override
    public PlatformFinanceSnapshot getPlatformFinanceSnapshot(String currency) {
        String iso = normalizeCurrency(currency);
        long escrow = accountRepository.findByOwnerUserIdIsNullAndAccountTypeAndCurrency(AccountType.SYSTEM_ESCROW_LIABILITY, iso)
                .map(WalletAccountEntity::getBalanceMinor).orElse(0L);
        long revenue = accountRepository.findByOwnerUserIdIsNullAndAccountTypeAndCurrency(AccountType.SYSTEM_PLATFORM_REVENUE, iso)
                .map(WalletAccountEntity::getBalanceMinor).orElse(0L);
        long clearing = accountRepository.findByOwnerUserIdIsNullAndAccountTypeAndCurrency(AccountType.SYSTEM_GATEWAY_CLEARING, iso)
                .map(WalletAccountEntity::getBalanceMinor).orElse(0L);

        return new PlatformFinanceSnapshot(iso, escrow, revenue, clearing);
    }

    public List<WalletTransactionResponse> getRecentTransactions(UUID userId, String currency) {
        String iso = normalizeCurrency(currency);
        Optional<WalletAccountEntity> accountOpt = accountRepository
                .findByOwnerUserIdAndAccountTypeAndCurrency(userId, AccountType.USER_AVAILABLE, iso);
        if (accountOpt.isEmpty()) {
            return List.of();
        }

        WalletAccountEntity account = accountOpt.get();
        List<LedgerPostingEntity> postings = postingRepository.findTop50ByWalletAccountIdOrderByCreatedAtDesc(account.getId());
        if (postings.isEmpty()) {
            return List.of();
        }

        List<UUID> entryIds = postings.stream().map(LedgerPostingEntity::getLedgerEntryId).distinct().toList();
        Map<UUID, LedgerEntryEntity> entriesById = entryRepository.findAllById(entryIds).stream()
                .collect(Collectors.toMap(LedgerEntryEntity::getId, Function.identity()));

        return postings.stream()
                .map(p -> {
                    LedgerEntryEntity entry = entriesById.get(p.getLedgerEntryId());
                    long signedDelta = account.getAccountType().signedDelta(p.getDirection(), p.getAmountMinor());
                    return new WalletTransactionResponse(
                            p.getId(),
                            p.getLedgerEntryId(),
                            p.getDirection(),
                            p.getAmountMinor(),
                            signedDelta,
                            iso,
                            entry != null ? entry.getReferenceType() : null,
                            entry != null ? entry.getReferenceId() : null,
                            entry != null ? entry.getDescription() : "",
                            p.getCreatedAt()
                    );
                })
                .toList();
    }

    private LedgerReceipt postBalancedEntry(
            String idempotencyKey,
            LedgerReferenceType referenceType,
            UUID referenceId,
            String description,
            List<PostingLine> lines
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
        Optional<LedgerEntryEntity> existing = entryRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return existing.get().toReceipt();
        }

        if (lines.size() < 2) {
            throw new IllegalArgumentException("Double-entry ledger requires at least 2 posting lines");
        }

        long totalDebits = 0L;
        long totalCredits = 0L;
        for (PostingLine line : lines) {
            if (line.amountMinor() <= 0) {
                throw new IllegalArgumentException("Posting amount must be positive");
            }
            if (line.direction() == PostingDirection.DEBIT) {
                totalDebits = Math.addExact(totalDebits, line.amountMinor());
            } else {
                totalCredits = Math.addExact(totalCredits, line.amountMinor());
            }
        }
        if (totalDebits == 0 || totalDebits != totalCredits) {
            throw new IllegalStateException("Unbalanced ledger entry: debits=" + totalDebits + ", credits=" + totalCredits);
        }

        List<PostingLine> ordered = lines.stream()
                .sorted(Comparator.comparing(l -> l.account().getId()))
                .toList();

        for (PostingLine line : ordered) {
            line.account().applyPosting(line.direction(), line.amountMinor());
            accountRepository.save(line.account());
        }

        LedgerEntryEntity savedEntry = entryRepository.save(
                new LedgerEntryEntity(idempotencyKey, referenceType, referenceId, description));

        List<LedgerPostingEntity> postings = ordered.stream()
                .map(line -> new LedgerPostingEntity(
                        savedEntry.getId(),
                        line.account().getId(),
                        line.direction(),
                        line.amountMinor()))
                .toList();
        postingRepository.saveAll(postings);

        return savedEntry.toReceipt();
    }

    private WalletAccountEntity getOrCreateUserAccount(UUID userId, AccountType type, String currency) {
        return accountRepository.findByOwnerUserIdAndAccountTypeAndCurrency(userId, type, currency)
                .orElseGet(() -> accountRepository.save(
                        new WalletAccountEntity(userId, type, currency, defaultDebtLimitMinor)));
    }

    private WalletAccountEntity getOrCreateUserAccountForUpdate(UUID userId, AccountType type, String currency) {
        return accountRepository.findForUpdateByOwnerUserIdAndAccountTypeAndCurrency(userId, type, currency)
                .orElseGet(() -> accountRepository.save(
                        new WalletAccountEntity(userId, type, currency, defaultDebtLimitMinor)));
    }

    private WalletAccountEntity getOrCreateSystemAccount(AccountType type, String currency) {
        return accountRepository.findByOwnerUserIdIsNullAndAccountTypeAndCurrency(type, currency)
                .orElseGet(() -> accountRepository.save(
                        new WalletAccountEntity(null, type, currency, 0L)));
    }

    private static void requirePositive(Money money) {
        if (money == null || money.amountMinor() <= 0) {
            throw new IllegalArgumentException("Money amount must be positive");
        }
        normalizeCurrency(money.currency());
    }

    private static String normalizeCurrency(String currency) {
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("Unsupported currency");
        }
        String normalized = currency.trim().toUpperCase(Locale.ROOT);
        if (!SUPPORTED_CURRENCIES.contains(normalized)) {
            throw new IllegalArgumentException("Unsupported currency");
        }
        return normalized;
    }

    private record PostingLine(WalletAccountEntity account, PostingDirection direction, long amountMinor) {
    }
}
