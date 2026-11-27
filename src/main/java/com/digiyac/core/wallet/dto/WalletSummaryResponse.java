package com.digiyac.core.wallet.dto;

import java.util.UUID;

public record WalletSummaryResponse(
        UUID userId,
        String currency,
        long availableBalanceMinor,
        long lockedBalanceMinor,
        long debtLimitMinor,
        boolean cashDeliveriesLocked
) {
}
