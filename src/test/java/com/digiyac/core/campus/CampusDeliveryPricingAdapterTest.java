package com.digiyac.core.campus;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.campus.entity.UniversityEntity;
import com.digiyac.core.campus.entity.UniversityFareConfigEntity;
import com.digiyac.core.campus.repository.CampusLandmarkRepository;
import com.digiyac.core.campus.repository.UniversityFareConfigRepository;
import com.digiyac.core.campus.repository.UniversityRepository;
import com.digiyac.core.campus.service.CampusDeliveryPricingAdapter;
import com.digiyac.core.delivery.port.FeeQuote;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CampusDeliveryPricingAdapterTest {

    private UUID universityId;
    private Map<UUID, UniversityEntity> universities;
    private Map<UUID, UniversityFareConfigEntity> fares;
    private CampusDeliveryPricingAdapter adapter;

    @BeforeEach
    void setUp() {
        universityId = UUID.randomUUID();
        universities = new HashMap<>();
        fares = new HashMap<>();

        UniversityEntity university = new UniversityEntity(
                "Takoradi Technical University",
                "ttu-main",
                "GHS",
                1_000L,
                2000,
                5_000L,
                new BigDecimal("1.0000")
        );
        university.setIdForTest(universityId);
        universities.put(universityId, university);

        UniversityRepository universityRepository = (UniversityRepository) Proxy.newProxyInstance(
                UniversityRepository.class.getClassLoader(),
                new Class<?>[]{UniversityRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findById" -> Optional.ofNullable(universities.get((UUID) args[0]));
                    case "hasCampusBoundary" -> true;
                    case "isCoordinateInsideBoundary" -> true;
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        CampusLandmarkRepository landmarkRepository = (CampusLandmarkRepository) Proxy.newProxyInstance(
                CampusLandmarkRepository.class.getClassLoader(),
                new Class<?>[]{CampusLandmarkRepository.class},
                (proxy, method, args) -> {
                    throw new UnsupportedOperationException(method.getName());
                }
        );

        UniversityFareConfigRepository fareRepository = (UniversityFareConfigRepository) Proxy.newProxyInstance(
                UniversityFareConfigRepository.class.getClassLoader(),
                new Class<?>[]{UniversityFareConfigRepository.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("findByUniversityId")) {
                        return Optional.ofNullable(fares.get((UUID) args[0]));
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
        );

        adapter = new CampusDeliveryPricingAdapter(
                universityRepository,
                landmarkRepository,
                fareRepository
        );
    }

    @Test
    void preservesLegacyBaseFareWhenDistanceIsWithinIncludedRange() {
        fares.put(universityId, fare(
                1_000L, 500L, 300L, 1_000L, 2000, new BigDecimal("1.0000")));

        FeeQuote quote = adapter.quote(
                universityId, null, null,
                5.0000, -1.0000,
                5.0000, -1.0000
        );

        assertThat(quote.deliveryFee().amountMinor()).isEqualTo(1_000L);
        assertThat(quote.deliveryFee().currency()).isEqualTo("GHS");
        assertThat(quote.commissionBps()).isEqualTo(2000);
    }

    @Test
    void calculatesAdditionalDistanceSurgeAndMinimumFare() {
        fares.put(universityId, fare(
                1_000L, 500L, 300L, 2_500L, 2000, new BigDecimal("1.2500")));

        FeeQuote quote = adapter.quote(
                universityId, null, null,
                5.0000, -1.0000,
                5.0050, -1.0000
        );

        assertThat(quote.deliveryFee().amountMinor()).isGreaterThanOrEqualTo(2_500L);
        assertThat(quote.deliveryFee().currency()).isEqualTo("GHS");
    }

    @Test
    void rejectsInactiveUniversity() {
        universities.get(universityId).setActive(false);
        fares.put(universityId, fare(
                1_000L, 500L, 300L, 1_000L, 2000, new BigDecimal("1.0000")));

        assertThatThrownBy(() -> adapter.quote(
                universityId, null, null,
                5.0, -1.0, 5.0, -1.0
        ))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("inactive");
    }

    @Test
    void rejectsMissingOrInactiveFareConfiguration() {
        assertThatThrownBy(() -> adapter.quote(
                universityId, null, null,
                5.0, -1.0, 5.0, -1.0
        ))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("missing");

        UniversityFareConfigEntity inactive = fare(
                1_000L, 500L, 300L, 1_000L, 2000, new BigDecimal("1.0000"));
        inactive.setActive(false);
        fares.put(universityId, inactive);

        assertThatThrownBy(() -> adapter.quote(
                universityId, null, null,
                5.0, -1.0, 5.0, -1.0
        ))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("inactive");
    }

    private UniversityFareConfigEntity fare(
            long baseFee,
            long includedDistance,
            long additionalFee,
            long minimumFee,
            int commissionBps,
            BigDecimal surge
    ) {
        return new UniversityFareConfigEntity(
                universityId,
                "GHS",
                baseFee,
                includedDistance,
                additionalFee,
                minimumFee,
                commissionBps,
                surge
        );
    }
}
