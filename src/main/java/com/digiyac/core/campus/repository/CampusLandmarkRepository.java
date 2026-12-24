package com.digiyac.core.campus.repository;

import com.digiyac.core.campus.entity.CampusLandmarkEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CampusLandmarkRepository extends JpaRepository<CampusLandmarkEntity, UUID> {

    List<CampusLandmarkEntity> findByUniversityIdAndActiveTrueOrderByZoneCodeAscNameAsc(UUID universityId);

    Optional<CampusLandmarkEntity> findByIdAndUniversityId(UUID id, UUID universityId);

    boolean existsByUniversityIdAndNameIgnoreCaseAndActiveTrue(UUID universityId, String name);
}
