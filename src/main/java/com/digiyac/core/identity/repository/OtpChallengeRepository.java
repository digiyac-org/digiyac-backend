package com.digiyac.core.identity.repository;

import com.digiyac.core.identity.OtpPurpose;
import com.digiyac.core.identity.entity.OtpChallengeEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface OtpChallengeRepository extends JpaRepository<OtpChallengeEntity, UUID> {

    /**
     * Acquires a PostgreSQL transaction-scoped advisory lock keyed by purpose + normalized destination
     * so concurrent {@code /otp/request} calls serialize before cooldown/burst/daily checks.
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:lockKey, 0))", nativeQuery = true)
    Integer acquireDestinationLock(@Param("lockKey") String lockKey);

    Optional<OtpChallengeEntity> findTopByDestinationAndPurposeOrderByCreatedAtDesc(
            String destination,
            OtpPurpose purpose
    );

    long countByDestinationAndPurposeAndCreatedAtAfter(
            String destination,
            OtpPurpose purpose,
            Instant since
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from OtpChallengeEntity c where c.id = :id")
    Optional<OtpChallengeEntity> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from OtpChallengeEntity c where c.verificationTokenHash = :tokenHash")
    Optional<OtpChallengeEntity> findByVerificationTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    @Modifying
    @Query("update OtpChallengeEntity c set c.consumedAt = :now "
            + "where c.destination = :destination and c.purpose = :purpose "
            + "and c.verifiedAt is null and c.consumedAt is null")
    int expirePendingChallenges(
            @Param("destination") String destination,
            @Param("purpose") OtpPurpose purpose,
            @Param("now") Instant now
    );
}
