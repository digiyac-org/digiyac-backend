package com.digiyac.core.campus;

import com.digiyac.core.campus.entity.UniversityEntity;
import com.digiyac.core.campus.repository.UniversityRepository;
import com.digiyac.core.campus.service.CampusPricingAdapter;
import com.digiyac.core.delivery.port.FeeQuote;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CampusPricingAdapterTest {

    @Test
    void appliesTaperedTiersAndSurgeMultiplier() {
        UUID ttuId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UniversityEntity ttu = new UniversityEntity(
                "Takoradi Technical University (TTU)",
                "ttu-main",
                "GHS",
                500L,
                2000,
                5000L,
                new BigDecimal("1.50")
        );
        ttu.setIdForTest(ttuId);

        UniversityRepository repo = stubRepo(Map.of(ttuId, ttu));
        CampusPricingAdapter adapter = new CampusPricingAdapter(repo);

        // Engineering (4.907552, -1.7555028) -> Ahanta Hall (4.90699, -1.7552393) is ~69m => 1 step (+50)
        // Subtotal = 500 + 50 = 550; 550 * 1.50 = 825 pesewas (GH₵8.25)
        FeeQuote quote = adapter.quote(ttuId, 4.907552, -1.7555028, 4.90699, -1.7552393);

        assertThat(quote.deliveryFee().amountMinor()).isEqualTo(825L);
        assertThat(quote.deliveryFee().currency()).isEqualTo("GHS");
        assertThat(quote.commissionBps()).isEqualTo(2000);
    }

    @Test
    void taperedCurveKeepsOffCampusAndCityRoutesAffordable() {
        assertThat(CampusPricingAdapter.calculateTaperedSubtotalMinor(500L, 0.0)).isEqualTo(500L);        // GH₵5.00
        assertThat(CampusPricingAdapter.calculateTaperedSubtotalMinor(500L, 400.0)).isEqualTo(700L);      // GH₵7.00
        assertThat(CampusPricingAdapter.calculateTaperedSubtotalMinor(500L, 1_000.0)).isEqualTo(1_000L);  // GH₵10.00
        assertThat(CampusPricingAdapter.calculateTaperedSubtotalMinor(500L, 5_000.0)).isEqualTo(2_000L);  // GH₵20.00
        assertThat(CampusPricingAdapter.calculateTaperedSubtotalMinor(500L, 15_000.0)).isEqualTo(3_500L); // GH₵35.00
        assertThat(CampusPricingAdapter.calculateTaperedSubtotalMinor(500L, 25_000.0)).isEqualTo(4_750L); // GH₵47.50
    }

    @Test
    void fallsBackToDefaultGhanaPricingWhenUniversityMissing() {
        UniversityRepository repo = stubRepo(Map.of());
        CampusPricingAdapter adapter = new CampusPricingAdapter(repo);

        FeeQuote sameSpot = adapter.quote(UUID.randomUUID(), 4.9091, -1.7564, 4.9091, -1.7564);
        assertThat(sameSpot.deliveryFee().amountMinor()).isEqualTo(500L);
        assertThat(sameSpot.deliveryFee().currency()).isEqualTo("GHS");
        assertThat(sameSpot.commissionBps()).isEqualTo(2000);
    }

    private static UniversityRepository stubRepo(Map<UUID, UniversityEntity> store) {
        return (UniversityRepository) Proxy.newProxyInstance(
                UniversityRepository.class.getClassLoader(),
                new Class<?>[]{UniversityRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findById" -> Optional.ofNullable(store.get((UUID) args[0]));
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );
    }
}
