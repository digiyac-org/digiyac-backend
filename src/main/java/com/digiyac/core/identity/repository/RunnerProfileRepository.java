package com.digiyac.core.identity.repository;

import com.digiyac.core.identity.RunnerKycStatus;
import com.digiyac.core.identity.entity.RunnerProfileEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface RunnerProfileRepository extends JpaRepository<RunnerProfileEntity, UUID> {

    boolean existsByUniversityIdAndMatricNumberIgnoreCase(UUID universityId, String matricNumber);

    boolean existsByUniversityIdAndMatricNumberIgnoreCaseAndUserIdNot(UUID universityId, String matricNumber, UUID userId);

    boolean existsByBankAccountHash(String bankAccountHash);

    boolean existsByBankAccountHashAndUserIdNot(String bankAccountHash, UUID userId);

    List<RunnerProfileEntity> findByKycStatusOrderByCreatedAtDesc(RunnerKycStatus kycStatus);

    List<RunnerProfileEntity> findAllByOrderByCreatedAtDesc();
}
