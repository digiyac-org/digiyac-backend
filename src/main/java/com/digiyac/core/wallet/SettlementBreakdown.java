package com.digiyac.core.wallet;

import com.digiyac.core.common.Money;

/**
 * Immutable settlement result for both Escrow and Pay-on-Delivery orders.
 *
 * @param platformCommission      Platform revenue earned on the delivery fee
 * @param runnerWalletDelta       Signed delta applied to courier's in-app wallet (+earnings on Escrow, -commission on Cash)
 * @param newRunnerWalletBalance  Courier's resulting wallet balance after applying runnerWalletDelta
 * @param cashPingsLocked         True if courier's resulting balance breached the campus debt ceiling
 */
public record SettlementBreakdown(
        Money platformCommission,
        Money runnerWalletDelta,
        Money newRunnerWalletBalance,
        boolean cashPingsLocked
) {
}
