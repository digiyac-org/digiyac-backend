package com.digiyac.core.campus.service;

import com.digiyac.core.campus.dto.CampusLandmarkResponse;
import com.digiyac.core.campus.dto.CreateLandmarkRequest;
import com.digiyac.core.campus.dto.CreateUniversityRequest;
import com.digiyac.core.campus.dto.UniversityResponse;
import com.digiyac.core.campus.dto.UpdateUniversityPricingRequest;
import com.digiyac.core.campus.entity.CampusLandmarkEntity;
import com.digiyac.core.campus.entity.UniversityEntity;
import com.digiyac.core.campus.repository.CampusLandmarkRepository;
import com.digiyac.core.campus.repository.UniversityRepository;
import com.digiyac.core.common.DomainException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class CampusService {

    private final UniversityRepository universityRepository;
    private final CampusLandmarkRepository landmarkRepository;

    public CampusService(
            UniversityRepository universityRepository,
            CampusLandmarkRepository landmarkRepository
    ) {
        this.universityRepository = universityRepository;
        this.landmarkRepository = landmarkRepository;
    }

    @Transactional(readOnly = true)
    public List<UniversityResponse> listActiveUniversities() {
        return universityRepository.findByActiveTrueOrderByNameAsc().stream()
                .map(UniversityResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<UniversityResponse> listAllUniversities() {
        return universityRepository.findAllByOrderByNameAsc().stream()
                .map(UniversityResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public UniversityResponse getUniversity(UUID universityId) {
        return UniversityResponse.from(requireUniversity(universityId));
    }

    @Transactional
    public UniversityResponse createUniversity(CreateUniversityRequest request) {
        String slug = request.slug().trim().toLowerCase(Locale.ROOT);
        if (universityRepository.existsBySlugIgnoreCase(slug)) {
            throw DomainException.conflict("University slug already exists: " + slug);
        }

        UniversityEntity entity = new UniversityEntity(
                request.name().trim(),
                slug,
                request.currency() != null ? request.currency().toUpperCase(Locale.ROOT) : "GHS",
                request.baseFeeMinor() != null ? request.baseFeeMinor() : 500L,
                request.commissionBps() != null ? request.commissionBps() : 2000,
                request.debtLimitMinor() != null ? request.debtLimitMinor() : 5000L,
                request.surgeMultiplier() != null ? request.surgeMultiplier() : new BigDecimal("1.00")
        );
        return UniversityResponse.from(universityRepository.save(entity));
    }

    @Transactional
    public UniversityResponse updateUniversityPricing(UUID universityId, UpdateUniversityPricingRequest request) {
        UniversityEntity university = requireUniversity(universityId);
        university.updatePricing(
                request.baseFeeMinor(),
                request.commissionBps(),
                request.debtLimitMinor(),
                request.surgeMultiplier(),
                request.active()
        );
        return UniversityResponse.from(universityRepository.save(university));
    }

    @Transactional(readOnly = true)
    public List<CampusLandmarkResponse> listLandmarks(UUID universityId) {
        requireUniversity(universityId);
        return landmarkRepository.findByUniversityIdAndActiveTrueOrderByZoneCodeAscNameAsc(universityId).stream()
                .map(CampusLandmarkResponse::from)
                .toList();
    }

    @Transactional
    public CampusLandmarkResponse createLandmark(UUID universityId, CreateLandmarkRequest request) {
        requireUniversity(universityId);
        String trimmedName = request.name().trim();
        if (landmarkRepository.existsByUniversityIdAndNameIgnoreCaseAndActiveTrue(universityId, trimmedName)) {
            throw DomainException.conflict("Active landmark already exists on this campus: " + trimmedName);
        }

        CampusLandmarkEntity landmark = new CampusLandmarkEntity(
                universityId,
                trimmedName,
                request.zoneCode().trim(),
                request.lat(),
                request.lng()
        );
        return CampusLandmarkResponse.from(landmarkRepository.save(landmark));
    }

    @Transactional
    public void deactivateLandmark(UUID universityId, UUID landmarkId) {
        CampusLandmarkEntity landmark = landmarkRepository.findByIdAndUniversityId(landmarkId, universityId)
                .orElseThrow(() -> DomainException.notFound("Campus landmark not found"));
        landmark.deactivate();
        landmarkRepository.save(landmark);
    }

    private UniversityEntity requireUniversity(UUID universityId) {
        return universityRepository.findById(universityId)
                .orElseThrow(() -> DomainException.notFound("University not found"));
    }
}
