package com.digiyac.core.campus.repository;

import com.digiyac.core.campus.entity.UniversityEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UniversityRepository extends JpaRepository<UniversityEntity, UUID> {

    List<UniversityEntity> findByActiveTrueOrderByNameAsc();

    List<UniversityEntity> findAllByOrderByNameAsc();

    Optional<UniversityEntity> findBySlugIgnoreCase(String slug);

    boolean existsBySlugIgnoreCase(String slug);
}
