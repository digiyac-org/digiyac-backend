package com.digiyac.core.wallet;

import com.digiyac.core.common.Money;

/**
 * Pure domain calculator for DIGIYAC's dual-mode delivery fee settlement engine:
 * 1) Mode A (Escrow): (Delivery Fee - Commission) goes to Courier, Commission goes to Platform.
 * 2) Mode B (Pay-on-Delivery): Courier keeps cash in hand; Courier wallet is debited (-Commission).
 */
public final class CommissionCalculator {

    private CommissionCalculator() {
    }

    public static SettlementBreakdown calculateEscrowSettlement(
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
