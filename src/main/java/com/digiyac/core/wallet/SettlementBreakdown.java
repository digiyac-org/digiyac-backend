package com.digiyac.core.wallet;

import com.digiyac.core.common.Money;

/**
 * Immutable settlement result for both Escrow and Bolt Pay-on-Delivery orders.
 *
 * @param sellerCredit            Amount credited to seller's wallet (0 for delivery-only / cash-on-delivery)
 * @param platformCommission      Platform revenue earned on the delivery fee
 * @param runnerWalletDelta       Signed delta applied to runner's in-app wallet (+earnings on Escrow, -commission on Cash)
 * @param newRunnerWalletBalance  Runner's resulting wallet balance after applying runnerWalletDelta
 * @param cashPingsLocked         True if runner's resulting balance breached the campus debt ceiling
 */
public record SettlementBreakdown(
        Money sellerCredit,
        Money platformCommission,
        Money runnerWalletDelta,
        Money newRunnerWalletBalance,
        boolean cashPingsLocked
) {
}
