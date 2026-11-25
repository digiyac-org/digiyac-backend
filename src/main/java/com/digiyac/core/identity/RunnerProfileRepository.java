package com.digiyac.core.identity;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

interface RunnerProfileRepository extends JpaRepository<RunnerProfileEntity, UUID> {

    boolean existsByUniversityIdAndMatricNumberIgnoreCase(UUID universityId, String matricNumber);

    boolean existsByBankAccountHash(String bankAccountHash);
}
