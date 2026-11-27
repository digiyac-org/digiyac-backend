package com.digiyac.core.wallet.dto;

import com.digiyac.core.wallet.LedgerReferenceType;
import com.digiyac.core.wallet.PostingDirection;

import java.time.Instant;
import java.util.UUID;

public record WalletTransactionResponse(
        UUID postingId,
        UUID ledgerEntryId,
        PostingDirection direction,
        long amountMinor,
        long signedDeltaMinor,
        String currency,
        LedgerReferenceType referenceType,
        UUID referenceId,
        String description,
        Instant createdAt
) {
}
