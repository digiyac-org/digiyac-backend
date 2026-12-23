package com.digiyac.core.delivery;

import com.digiyac.core.delivery.port.FeeQuote;
import com.digiyac.core.delivery.service.DefaultDeliveryPricingAdapter;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultDeliveryPricingAdapterTest {

    private final DefaultDeliveryPricingAdapter pricing = new DefaultDeliveryPricingAdapter();
    private final UUID ttuId = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Test
    void calculatesTaperedDistanceFeeAcrossCampusAndCityTiers() {
        // ~148m => 2 x 100m steps => GH₵5.00 + GH₵1.00 = GH₵6.00 (600 pesewas)
        FeeQuote shortRoute = pricing.quote(ttuId, 4.9089, -1.7549, 4.9102, -1.7552);
        // ~479m => 5 x 100m steps => GH₵5.00 + GH₵2.50 = GH₵7.50 (750 pesewas)
        FeeQuote longRoute = pricing.quote(ttuId, 4.9083, -1.7574, 4.9114, -1.7544);

        assertThat(shortRoute.deliveryFee().currency()).isEqualTo("GHS");
        assertThat(shortRoute.deliveryFee().amountMinor()).isEqualTo(600L);
        assertThat(longRoute.deliveryFee().amountMinor()).isEqualTo(750L);
        assertThat(longRoute.deliveryFee().amountMinor()).isGreaterThan(shortRoute.deliveryFee().amountMinor());

        // Off-campus town (5 km = GH₵20.00) & city (15 km = GH₵35.00)
        assertThat(DefaultDeliveryPricingAdapter.calculateTaperedFeeMinor(5_000.0)).isEqualTo(2_000L);
        assertThat(DefaultDeliveryPricingAdapter.calculateTaperedFeeMinor(15_000.0)).isEqualTo(3_500L);
    }

    @Test
    void returnsBaseFeeWhenPickupAndDropoffMatch() {
        FeeQuote samePoint = pricing.quote(ttuId, 4.9094, -1.7561, 4.9094, -1.7561);
        assertThat(samePoint.deliveryFee().amountMinor()).isEqualTo(DefaultDeliveryPricingAdapter.BASE_FEE_MINOR);
    }
}
