package com.digiyac.core.campus.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.campus.dto.FareConfigRequest;
import com.digiyac.core.campus.dto.FareConfigResponse;
import com.digiyac.core.campus.entity.UniversityFareConfigEntity;
import com.digiyac.core.campus.repository.UniversityFareConfigRepository;
import com.digiyac.core.campus.repository.UniversityRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class FareConfigService {

    private final UniversityRepository universityRepository;
    private final UniversityFareConfigRepository fareConfigRepository;

    public FareConfigService(
            UniversityRepository universityRepository,
            UniversityFareConfigRepository fareConfigRepository
    ) {
        this.universityRepository = universityRepository;
        this.fareConfigRepository = fareConfigRepository;
    }

    @Transactional
    public FareConfigResponse createOrUpdate(UUID universityId, FareConfigRequest request) {
        requireUniversity(universityId);
        if (request.commissionBps() > 10_000) {
            throw new IllegalArgumentException("Commission basis points must be between 0 and 10000");
        }
        UniversityFareConfigEntity fare = fareConfigRepository.findByUniversityId(universityId)
                .orElseGet(() -> new UniversityFareConfigEntity(
                        universityId,
                        request.currency(),
                        request.baseFeeMinor(),
                        request.includedDistanceMeters(),
                        request.additionalFeeMinor(),
                        request.minimumFeeMinor(),
                        request.commissionBps(),
                        request.surgeMultiplier()
                ));
        fare.update(
                request.currency(),
                request.baseFeeMinor(),
                request.includedDistanceMeters(),
                request.additionalFeeMinor(),
                request.minimumFeeMinor(),
                request.commissionBps(),
                request.surgeMultiplier()
        );
        return FareConfigResponse.from(fareConfigRepository.save(fare));
    }

    public FareConfigResponse get(UUID universityId) {
        requireUniversity(universityId);
        UniversityFareConfigEntity fare = fareConfigRepository.findByUniversityId(universityId)
                .orElseThrow(() -> DomainException.notFound("Fare configuration not found"));
        return FareConfigResponse.from(fare);
    }

    private void requireUniversity(UUID universityId) {
        if (!universityRepository.existsById(universityId)) {
            throw DomainException.notFound("University not found");
        }
    }
}
