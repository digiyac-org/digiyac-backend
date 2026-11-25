package com.digiyac.core.wallet;

import com.digiyac.core.common.Money;

/**
 * Pure domain calculator for DIGIYAC's dual-mode settlement engine:
 * 1) Mode A (Escrow): Item price goes to Seller, (Delivery Fee - Commission) goes to Runner, Commission to Platform.
 * 2) Mode B (Bolt Pay-on-Delivery): Runner keeps cash in hand; Runner wallet is debited (-Commission).
 */
public final class CommissionCalculator {

    private CommissionCalculator() {
    }

    public static SettlementBreakdown calculateEscrowSettlement(
            Money itemAmount,
            Money deliveryFee,
            int commissionBps,
            Money currentRunnerBalance,
            Money debtLimit
    ) {
        Money commission = deliveryFee.percentageBps(commissionBps);
        Money runnerEarnings = deliveryFee.minus(commission);
        Money newBalance = currentRunnerBalance.plus(runnerEarnings);
        boolean cashLocked = isCashLocked(newBalance, debtLimit);

        return new SettlementBreakdown(
                itemAmount,
                commission,
                runnerEarnings,
                newBalance,
                cashLocked
        );
    }

    public static SettlementBreakdown calculateCashOnDeliverySettlement(
            Money deliveryFee,
            int commissionBps,
            Money currentRunnerBalance,
            Money debtLimit
    ) {
        Money commission = deliveryFee.percentageBps(commissionBps);
        Money walletDebit = Money.ofMinor(-commission.amountMinor(), deliveryFee.currency());
        Money newBalance = currentRunnerBalance.plus(walletDebit);
        boolean cashLocked = isCashLocked(newBalance, debtLimit);

        return new SettlementBreakdown(
                Money.ofMinor(0, deliveryFee.currency()),
                commission,
                walletDebit,
                newBalance,
                cashLocked
        );
    }

    private static boolean isCashLocked(Money newBalance, Money debtLimit) {
        if (debtLimit.amountMinor() < 0) {
            throw new IllegalArgumentException("debtLimit must be non-negative");
        }
        return newBalance.amountMinor() <= -debtLimit.amountMinor();
    }
}
