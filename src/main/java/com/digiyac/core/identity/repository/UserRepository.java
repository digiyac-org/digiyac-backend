package com.digiyac.core.identity.repository;

import com.digiyac.core.identity.entity.UserEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM UserEntity u WHERE u.id = :id")
    Optional<UserEntity> findByIdForUpdate(@Param("id") UUID id);

    /** Scalar ID lookup avoids populating Hibernate L1 cache before acquiring a FOR UPDATE lock. */
    @Query("SELECT u.id FROM UserEntity u WHERE u.phone = :phone")
    Optional<UUID> findIdByPhone(@Param("phone") String phone);

    /** Scalar ID lookup avoids populating Hibernate L1 cache before acquiring a FOR UPDATE lock. */
    @Query("SELECT u.id FROM UserEntity u WHERE LOWER(u.email) = LOWER(:email)")
    Optional<UUID> findIdByEmailIgnoreCase(@Param("email") String email);

    Optional<UserEntity> findByPhone(String phone);

    Optional<UserEntity> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);
}
