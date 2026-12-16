package com.digiyac.core.campus.repository;

import com.digiyac.core.campus.entity.UniversityFareConfigEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UniversityFareConfigRepository extends JpaRepository<UniversityFareConfigEntity, UUID> {

    Optional<UniversityFareConfigEntity> findByUniversityId(UUID universityId);
}
