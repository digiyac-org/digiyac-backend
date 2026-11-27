package com.digiyac.core.wallet.dto;

import com.digiyac.core.wallet.LedgerReferenceType;

import java.time.Instant;
import java.util.UUID;

public record LedgerReceipt(
        UUID ledgerEntryId,
        String idempotencyKey,
        LedgerReferenceType referenceType,
        UUID referenceId,
        Instant createdAt
) {
}
