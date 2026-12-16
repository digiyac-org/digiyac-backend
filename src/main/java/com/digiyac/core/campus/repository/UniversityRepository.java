package com.digiyac.core.campus.repository;

import com.digiyac.core.campus.entity.UniversityEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UniversityRepository extends JpaRepository<UniversityEntity, UUID> {

    Optional<UniversityEntity> findBySlug(String slug);

    boolean existsBySlug(String slug);

    @Query(value = """
            SELECT CASE
                       WHEN campus_boundary IS NULL THEN FALSE
                       ELSE ST_Covers(campus_boundary,
                                      ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography)
                   END
            FROM universities
            WHERE id = :universityId
            """, nativeQuery = true)
    Boolean isCoordinateInsideBoundary(
            @Param("universityId") UUID universityId,
            @Param("lat") double lat,
            @Param("lng") double lng
    );

    @Query(value = "SELECT campus_boundary IS NOT NULL FROM universities WHERE id = :universityId",
            nativeQuery = true)
    Boolean hasCampusBoundary(@Param("universityId") UUID universityId);
}
