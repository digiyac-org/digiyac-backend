package com.digiyac.core.wallet;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.delivery.PaymentMode;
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
import com.digiyac.core.wallet.service.LedgerService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LedgerServiceTest {

    private Map<UUID, WalletAccountEntity> accounts;
    private Map<UUID, LedgerEntryEntity> entries;
    private List<LedgerPostingEntity> postings;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        accounts = new HashMap<>();
        entries = new HashMap<>();
        postings = new ArrayList<>();

        WalletAccountRepository accountRepo = (WalletAccountRepository) Proxy.newProxyInstance(
                WalletAccountRepository.class.getClassLoader(),
                new Class<?>[]{WalletAccountRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        WalletAccountEntity a = (WalletAccountEntity) args[0];
                        if (a.getId() == null) a.setIdForTest(UUID.randomUUID());
                        accounts.put(a.getId(), a);
                        yield a;
                    }
                    case "findByOwnerUserIdAndAccountTypeAndCurrency",
                         "findForUpdateByOwnerUserIdAndAccountTypeAndCurrency" -> accounts.values().stream()
                            .filter(a -> args[0].equals(a.getOwnerUserId())
                                    && a.getAccountType() == args[1]
                                    && a.getCurrency().equals(args[2]))
                            .findFirst();
                    case "findByOwnerUserIdIsNullAndAccountTypeAndCurrency" -> accounts.values().stream()
                            .filter(a -> a.getOwnerUserId() == null
                                    && a.getAccountType() == args[0]
                                    && a.getCurrency().equals(args[1]))
                            .findFirst();
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        LedgerEntryRepository entryRepo = (LedgerEntryRepository) Proxy.newProxyInstance(
                LedgerEntryRepository.class.getClassLoader(),
                new Class<?>[]{LedgerEntryRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        LedgerEntryEntity e = (LedgerEntryEntity) args[0];
                        if (e.getId() == null) e.setIdForTest(UUID.randomUUID());
                        entries.put(e.getId(), e);
                        yield e;
                    }
                    case "findByIdempotencyKey" -> entries.values().stream()
                            .filter(e -> e.getIdempotencyKey().equals(args[0]))
                            .findFirst();
                    case "findAllById" -> {
                        @SuppressWarnings("unchecked")
                        Iterable<UUID> ids = (Iterable<UUID>) args[0];
                        List<LedgerEntryEntity> result = new ArrayList<>();
                        for (UUID id : ids) {
                            if (entries.containsKey(id)) result.add(entries.get(id));
                        }
                        yield result;
                    }
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        LedgerPostingRepository postingRepo = (LedgerPostingRepository) Proxy.newProxyInstance(
                LedgerPostingRepository.class.getClassLoader(),
                new Class<?>[]{LedgerPostingRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "saveAll" -> {
                        @SuppressWarnings("unchecked")
                        Iterable<LedgerPostingEntity> list = (Iterable<LedgerPostingEntity>) args[0];
                        List<LedgerPostingEntity> saved = new ArrayList<>();
                        for (LedgerPostingEntity p : list) {
                            if (p.getId() == null) p.setIdForTest(UUID.randomUUID());
                            postings.add(p);
                            saved.add(p);
                        }
                        yield saved;
                    }
                    case "findTop50ByWalletAccountIdOrderByCreatedAtDesc" -> postings.stream()
                            .filter(p -> p.getWalletAccountId().equals(args[0]))
                            .sorted(Comparator.comparing(LedgerPostingEntity::getCreatedAt).reversed())
                            .limit(50)
                            .toList();
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        ledgerService = new LedgerService(accountRepo, entryRepo, postingRepo, 250_000L);
    }

    @Test
    void escrowLockAndSettlementBalancesSystemAndCourierAccountsIdempotently() {
        UUID orderId = UUID.randomUUID();
        UUID courierId = UUID.randomUUID();
        Money fee = Money.ofMinor(100_000L, "NGN");

        LedgerReceipt lock1 = ledgerService.lockOrderEscrow("PAYSTACK:ref_1", orderId, fee);
        LedgerReceipt lock2 = ledgerService.lockOrderEscrow("PAYSTACK:ref_1", orderId, fee);
        assertThat(lock2.ledgerEntryId()).isEqualTo(lock1.ledgerEntryId());

        PlatformFinanceSnapshot mid = ledgerService.getPlatformFinanceSnapshot("NGN");
        assertThat(mid.escrowHeldMinor()).isEqualTo(100_000L);
        assertThat(mid.gatewayClearingMinor()).isEqualTo(100_000L);

        LedgerReceipt settle1 = ledgerService.settleOrderDelivery(orderId, courierId, PaymentMode.ESCROW, fee, 2000);
        LedgerReceipt settle2 = ledgerService.settleOrderDelivery(orderId, courierId, PaymentMode.ESCROW, fee, 2000);
        assertThat(settle2.ledgerEntryId()).isEqualTo(settle1.ledgerEntryId());

        PlatformFinanceSnapshot after = ledgerService.getPlatformFinanceSnapshot("NGN");
        assertThat(after.escrowHeldMinor()).isZero();
        assertThat(after.platformRevenueMinor()).isEqualTo(20_000L);

        WalletSummaryResponse courierWallet = ledgerService.getOrCreateUserWallet(courierId, "NGN");
        assertThat(courierWallet.availableBalanceMinor()).isEqualTo(80_000L);
        assertThat(courierWallet.cashDeliveriesLocked()).isFalse();

        assertEveryLedgerEntryIsBalanced();
    }

    @Test
    void payOnDeliveryDebitsCommissionLocksCashAtCeilingAndAutoOffsetsOnEscrow() {
        UUID courierId = UUID.randomUUID();
        Money fee = Money.ofMinor(125_000L, "NGN"); // 20% = 25,000 minor per trip

        // 10 cash deliveries = -250,000 minor (hits 250,000 debt ceiling)
        for (int i = 0; i < 10; i++) {
            ledgerService.settleOrderDelivery(UUID.randomUUID(), courierId, PaymentMode.PAY_ON_DELIVERY, fee, 2000);
        }

        assertThat(ledgerService.isCourierBlockedFromCashOrders(courierId, "NGN")).isTrue();
        WalletSummaryResponse atCeiling = ledgerService.getOrCreateUserWallet(courierId, "NGN");
        assertThat(atCeiling.availableBalanceMinor()).isEqualTo(-250_000L);

        // Completing one Escrow delivery earns +100,000 and auto-offsets debt to -150,000 (unlocks cash!)
        UUID escrowOrder = UUID.randomUUID();
        ledgerService.lockOrderEscrow("LOCK:" + escrowOrder, escrowOrder, fee);
        ledgerService.settleOrderDelivery(escrowOrder, courierId, PaymentMode.ESCROW, fee, 2000);

        assertThat(ledgerService.isCourierBlockedFromCashOrders(courierId, "NGN")).isFalse();
        WalletSummaryResponse afterOffset = ledgerService.getOrCreateUserWallet(courierId, "NGN");
        assertThat(afterOffset.availableBalanceMinor()).isEqualTo(-150_000L);

        List<WalletTransactionResponse> txs = ledgerService.getRecentTransactions(courierId, "NGN");
        assertThat(txs).hasSize(11);
        assertEveryLedgerEntryIsBalanced();
    }

    @Test
    void withdrawalHoldRejectsInsufficientFundsAndSupportsFinalizeOrReverse() {
        UUID userId = UUID.randomUUID();
        UUID payout1 = UUID.randomUUID();
        UUID payout2 = UUID.randomUUID();

        ledgerService.creditWalletTopUp("TOPUP:1", UUID.randomUUID(), userId, Money.ofMinor(100_000L, "NGN"));

        assertThatThrownBy(() -> ledgerService.initiateWithdrawalHold(
                "HOLD:too-much", UUID.randomUUID(), userId, Money.ofMinor(150_000L, "NGN")))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("Insufficient");

        ledgerService.initiateWithdrawalHold("HOLD:1", payout1, userId, Money.ofMinor(60_000L, "NGN"));
        WalletSummaryResponse held = ledgerService.getOrCreateUserWallet(userId, "NGN");
        assertThat(held.availableBalanceMinor()).isEqualTo(40_000L);
        assertThat(held.lockedBalanceMinor()).isEqualTo(60_000L);

        ledgerService.finalizeWithdrawal("SETTLE:1", payout1, userId, Money.ofMinor(60_000L, "NGN"));
        assertThat(ledgerService.getOrCreateUserWallet(userId, "NGN").lockedBalanceMinor()).isZero();

        ledgerService.initiateWithdrawalHold("HOLD:2", payout2, userId, Money.ofMinor(40_000L, "NGN"));
        ledgerService.reverseFailedWithdrawal("REV:2", payout2, userId, Money.ofMinor(40_000L, "NGN"));

        WalletSummaryResponse finalWallet = ledgerService.getOrCreateUserWallet(userId, "NGN");
        assertThat(finalWallet.availableBalanceMinor()).isEqualTo(40_000L);
        assertThat(finalWallet.lockedBalanceMinor()).isZero();
        assertEveryLedgerEntryIsBalanced();
    }

    @Test
    void escrowRefundReturnsFundsToSender() {
        UUID orderId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        Money fee = Money.ofMinor(75_000L, "NGN");

        ledgerService.lockOrderEscrow("LOCK:" + orderId, orderId, fee);
        ledgerService.refundOrderEscrowToSender("REFUND:" + orderId, orderId, senderId, fee);

        assertThat(ledgerService.getPlatformFinanceSnapshot("NGN").escrowHeldMinor()).isZero();
        assertThat(ledgerService.getOrCreateUserWallet(senderId, "NGN").availableBalanceMinor()).isEqualTo(75_000L);
        assertEveryLedgerEntryIsBalanced();
    }

    @Test
    void reverseSettledWithdrawalRestoresAvailableBalanceAndClearingIdempotently() {
        UUID userId = UUID.randomUUID();
        UUID payoutId = UUID.randomUUID();
        Money amount = Money.ofMinor(50_000L, "GHS");

        ledgerService.creditWalletTopUp("TOPUP:rev", UUID.randomUUID(), userId, amount);
        ledgerService.initiateWithdrawalHold("HOLD:rev", payoutId, userId, amount);
        ledgerService.finalizeWithdrawal("SETTLE:rev", payoutId, userId, amount);

        assertThat(ledgerService.getOrCreateUserWallet(userId, "GHS").availableBalanceMinor()).isZero();
        assertThat(ledgerService.getOrCreateUserWallet(userId, "GHS").lockedBalanceMinor()).isZero();

        LedgerReceipt r1 = ledgerService.reverseSettledWithdrawal(payoutId, userId, amount, "DGY-WDL-REV01");
        LedgerReceipt r2 = ledgerService.reverseSettledWithdrawal(payoutId, userId, amount, "DGY-WDL-REV01");
        assertThat(r2.ledgerEntryId()).isEqualTo(r1.ledgerEntryId());
        assertThat(r1.idempotencyKey()).isEqualTo("WITHDRAWAL_SETTLED_REVERSAL:DGY-WDL-REV01");
        assertThat(r1.referenceId()).isEqualTo(payoutId);

        WalletSummaryResponse restored = ledgerService.getOrCreateUserWallet(userId, "GHS");
        assertThat(restored.availableBalanceMinor()).isEqualTo(50_000L);
        assertThat(restored.lockedBalanceMinor()).isZero();
        assertThat(ledgerService.getPlatformFinanceSnapshot("GHS").gatewayClearingMinor()).isEqualTo(50_000L);
        assertEveryLedgerEntryIsBalanced();
    }

    private void assertEveryLedgerEntryIsBalanced() {
        for (UUID entryId : entries.keySet()) {
            long debits = postings.stream()
                    .filter(p -> p.getLedgerEntryId().equals(entryId) && p.getDirection() == PostingDirection.DEBIT)
                    .mapToLong(LedgerPostingEntity::getAmountMinor)
                    .sum();
            long credits = postings.stream()
                    .filter(p -> p.getLedgerEntryId().equals(entryId) && p.getDirection() == PostingDirection.CREDIT)
                    .mapToLong(LedgerPostingEntity::getAmountMinor)
                    .sum();
            assertThat(debits).isPositive().isEqualTo(credits);
        }
    }
}
