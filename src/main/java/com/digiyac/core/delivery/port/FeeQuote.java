package com.digiyac.core.delivery.port;

import com.digiyac.core.common.Money;

public record FeeQuote(
        Money deliveryFee,
        int commissionBps
) {
}
