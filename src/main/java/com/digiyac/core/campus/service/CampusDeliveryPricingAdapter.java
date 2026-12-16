package com.digiyac.core.campus.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.Money;
import com.digiyac.core.campus.entity.CampusLandmarkEntity;
import com.digiyac.core.campus.entity.UniversityEntity;
import com.digiyac.core.campus.entity.UniversityFareConfigEntity;
import com.digiyac.core.campus.repository.CampusLandmarkRepository;
import com.digiyac.core.campus.repository.UniversityFareConfigRepository;
import com.digiyac.core.campus.repository.UniversityRepository;
import com.digiyac.core.delivery.port.DeliveryPricingPort;
import com.digiyac.core.delivery.port.FeeQuote;
import com.digiyac.core.delivery.service.GeoDistance;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Component
public class CampusDeliveryPricingAdapter implements DeliveryPricingPort {

    private final UniversityRepository universityRepository;
    private final CampusLandmarkRepository landmarkRepository;
    private final UniversityFareConfigRepository fareConfigRepository;

    public CampusDeliveryPricingAdapter(
            UniversityRepository universityRepository,
            CampusLandmarkRepository landmarkRepository,
            UniversityFareConfigRepository fareConfigRepository
    ) {
        this.universityRepository = universityRepository;
        this.landmarkRepository = landmarkRepository;
        this.fareConfigRepository = fareConfigRepository;
    }

    @Override
    public FeeQuote quote(
            UUID universityId,
            UUID pickupLandmarkId,
            UUID dropoffLandmarkId,
            double pickupLat,
            double pickupLng,
            double dropoffLat,
            double dropoffLng
    ) {
        UniversityEntity university = universityRepository.findById(universityId)
                .orElseThrow(() -> DomainException.notFound("University not found"));
        if (!university.isActive()) {
            throw DomainException.conflict("University is inactive");
        }

        validateCampusCoordinates(
                universityId,
                pickupLandmarkId,
                dropoffLandmarkId,
                pickupLat,
                pickupLng,
                dropoffLat,
                dropoffLng
        );

        UniversityFareConfigEntity fare = fareConfigRepository.findByUniversityId(universityId)
                .orElseThrow(() -> DomainException.conflict("Active fare configuration is missing"));
        if (!fare.isActive()) {
            throw DomainException.conflict("Fare configuration is inactive");
        }

        double distanceMeters = GeoDistance.distanceMeters(
                pickupLat, pickupLng, dropoffLat, dropoffLng);
        if (distanceMeters > 100_000.0) {
            throw DomainException.conflict("Delivery distance exceeds configured campus maximum");
        }

        long extraDistance = Math.max(0L,
                (long) Math.ceil(distanceMeters) - fare.getIncludedDistanceMeters());
        long distanceBlocks = extraDistance == 0L
                ? 0L
                : (extraDistance + 999L) / 1_000L;
        long basePlusDistance = Math.addExact(
                fare.getBaseFeeMinor(),
                Math.multiplyExact(distanceBlocks, fare.getAdditionalFeeMinor())
        );

        long surgedFee = BigDecimal.valueOf(basePlusDistance)
                .multiply(fare.getSurgeMultiplier())
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
        long finalFee = Math.max(surgedFee, fare.getMinimumFeeMinor());

        return new FeeQuote(
                Money.ofMinor(finalFee, fare.getCurrency()),
                fare.getCommissionBps()
        );
    }

    private void validateCampusCoordinates(
            UUID universityId,
            UUID pickupLandmarkId,
            UUID dropoffLandmarkId,
            double pickupLat,
            double pickupLng,
            double dropoffLat,
            double dropoffLng
    ) {
        GeoDistance.validateCoordinates(pickupLat, pickupLng);
        GeoDistance.validateCoordinates(dropoffLat, dropoffLng);

        Boolean hasBoundary = universityRepository.hasCampusBoundary(universityId);
        if (Boolean.TRUE.equals(hasBoundary)) {
            validateBoundaryPoint(universityId, pickupLat, pickupLng, "pickup");
            validateBoundaryPoint(universityId, dropoffLat, dropoffLng, "drop-off");
            return;
        }

        if (pickupLandmarkId == null || dropoffLandmarkId == null) {
            throw DomainException.conflict(
                    "Campus geography is not configured; select configured pickup and drop-off landmarks");
        }
        validateLandmarkPoint(universityId, pickupLandmarkId, pickupLat, pickupLng, "pickup");
        validateLandmarkPoint(universityId, dropoffLandmarkId, dropoffLat, dropoffLng, "drop-off");
    }

    private void validateBoundaryPoint(UUID universityId, double lat, double lng, String label) {
        Boolean inside = universityRepository.isCoordinateInsideBoundary(universityId, lat, lng);
        if (!Boolean.TRUE.equals(inside)) {
            throw DomainException.conflict(label + " coordinate is outside the configured campus boundary");
        }
    }

    private void validateLandmarkPoint(
            UUID universityId,
            UUID landmarkId,
            double lat,
            double lng,
            String label
    ) {
        CampusLandmarkEntity landmark = landmarkRepository.findById(landmarkId)
                .orElseThrow(() -> DomainException.notFound(label + " landmark not found"));
        if (!landmark.isActive()) {
            throw DomainException.conflict(label + " landmark is inactive");
        }
        if (!landmark.getUniversityId().equals(universityId)) {
            throw DomainException.forbidden("Landmark does not belong to the selected university");
        }
        double distance = GeoDistance.distanceMeters(
                lat, lng,
                landmark.getLocation().getY(),
                landmark.getLocation().getX()
        );
        if (distance > 50.0) {
            throw DomainException.conflict(label + " coordinate is outside the configured landmark");
        }
    }
}
