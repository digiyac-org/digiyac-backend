package com.digiyac.core.delivery;

import com.digiyac.core.common.Money;

public record FeeQuote(
        Money deliveryFee,
        int commissionBps
) {
}
