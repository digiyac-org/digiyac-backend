package com.digiyac.core.identity.repository;

import com.digiyac.core.identity.entity.RunnerProfileEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface RunnerProfileRepository extends JpaRepository<RunnerProfileEntity, UUID> {

    boolean existsByUniversityIdAndMatricNumberIgnoreCase(UUID universityId, String matricNumber);

    boolean existsByBankAccountHash(String bankAccountHash);
}
