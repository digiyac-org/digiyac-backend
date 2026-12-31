package com.digiyac.core.admin;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.AdminRunnerKycView;
import com.digiyac.core.identity.RunnerKycRevokedEvent;
import com.digiyac.core.identity.RunnerKycStatus;
import com.digiyac.core.identity.TransportMode;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.dto.LoginRequest;
import com.digiyac.core.identity.dto.RegisterUserRequest;
import com.digiyac.core.identity.dto.SubmitRunnerKycRequest;
import com.digiyac.core.identity.entity.RunnerProfileEntity;
import com.digiyac.core.identity.entity.UserEntity;
import com.digiyac.core.identity.repository.RunnerProfileRepository;
import com.digiyac.core.identity.repository.UserRepository;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.service.IdentityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.lang.reflect.Proxy;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminKycServiceTest {

    private Map<UUID, UserEntity> users;
    private Map<UUID, RunnerProfileEntity> profiles;
    private List<Object> publishedEvents;
    private IdentityService identityService;
    private UUID ttuId;

    @BeforeEach
    void setUp() {
        users = new HashMap<>();
        profiles = new HashMap<>();
        publishedEvents = new java.util.ArrayList<>();
        ttuId = UUID.fromString("11111111-1111-1111-1111-111111111111");

        UserRepository userRepo = (UserRepository) Proxy.newProxyInstance(
                UserRepository.class.getClassLoader(),
                new Class<?>[]{UserRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        UserEntity u = (UserEntity) args[0];
                        if (u.getId() == null) u.setIdForTest(UUID.randomUUID());
                        users.put(u.getId(), u);
                        yield u;
                    }
                    case "findById", "findByIdForUpdate" -> Optional.ofNullable(users.get((UUID) args[0]));
                    case "findAllById" -> {
                        @SuppressWarnings("unchecked")
                        Iterable<UUID> ids = (Iterable<UUID>) args[0];
                        List<UserEntity> found = new java.util.ArrayList<>();
                        for (UUID id : ids) {
                            if (users.containsKey(id)) found.add(users.get(id));
                        }
                        yield found;
                    }
                    case "findByPhone" -> users.values().stream()
                            .filter(u -> u.getPhone().equals(args[0]))
                            .findFirst();
                    case "findIdByPhone" -> users.values().stream()
                            .filter(u -> u.getPhone().equals(args[0]))
                            .map(UserEntity::getId)
                            .findFirst();
                    case "findByEmailIgnoreCase" -> users.values().stream()
                            .filter(u -> u.getEmail() != null && u.getEmail().equalsIgnoreCase((String) args[0]))
                            .findFirst();
                    case "findIdByEmailIgnoreCase" -> users.values().stream()
                            .filter(u -> u.getEmail() != null && u.getEmail().equalsIgnoreCase((String) args[0]))
                            .map(UserEntity::getId)
                            .findFirst();
                    case "existsByEmailIgnoreCase" -> users.values().stream()
                            .anyMatch(u -> u.getEmail() != null && u.getEmail().equalsIgnoreCase((String) args[0]));
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        RunnerProfileRepository profileRepo = (RunnerProfileRepository) Proxy.newProxyInstance(
                RunnerProfileRepository.class.getClassLoader(),
                new Class<?>[]{RunnerProfileRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        RunnerProfileEntity p = (RunnerProfileEntity) args[0];
                        profiles.put(p.getUserId(), p);
                        yield p;
                    }
                    case "findById" -> Optional.ofNullable(profiles.get((UUID) args[0]));
                    case "existsById" -> profiles.containsKey((UUID) args[0]);
                    case "existsByUniversityIdAndNationalIdNumberIgnoreCase" -> profiles.values().stream()
                            .anyMatch(p -> p.getUniversityId().equals(args[0])
                                    && p.getNationalIdNumber().equalsIgnoreCase((String) args[1]));
                    case "existsByUniversityIdAndNationalIdNumberIgnoreCaseAndUserIdNot" -> profiles.values().stream()
                            .anyMatch(p -> p.getUniversityId().equals(args[0])
                                    && p.getNationalIdNumber().equalsIgnoreCase((String) args[1])
                                    && !p.getUserId().equals(args[2]));
                    case "existsByBankAccountHash" -> profiles.values().stream()
                            .anyMatch(p -> p.getBankAccountHash().equals(args[0]));
                    case "existsByBankAccountHashAndUserIdNot" -> profiles.values().stream()
                            .anyMatch(p -> p.getBankAccountHash().equals(args[0])
                                    && !p.getUserId().equals(args[1]));
                    case "findByKycStatusOrderByCreatedAtDesc" -> profiles.values().stream()
                            .filter(p -> p.getKycStatus() == args[0])
                            .sorted(Comparator.comparing(RunnerProfileEntity::getCreatedAt).reversed())
                            .toList();
                    case "findAllByOrderByCreatedAtDesc" -> profiles.values().stream()
                            .sorted(Comparator.comparing(RunnerProfileEntity::getCreatedAt).reversed())
                            .toList();
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        identityService = new IdentityService(
                userRepo,
                profileRepo,
                new BCryptPasswordEncoder(),
                new JwtTokenService("test-secret-key-at-least-32-characters-long-for-hs256", 3600L, new ObjectMapper()),
                publishedEvents::add
        );
    }

    @Test
    void approvingCourierKycPromotesCustomerToRunnerAndUnlocksEligibility() {
        AuthTokenResponse customer = identityService.registerCustomer(new RegisterUserRequest(
                "Kofi Mensah", "+233241234567", "kofi@example.com", "Secret123!", ttuId
        ));
        UUID userId = customer.user().id();

        identityService.submitRunnerKyc(userId, new SubmitRunnerKycRequest(
                ttuId, "0721000123", "MTN", "0241234567",
                "https://cdn.digiyac.gh/id.jpg", "https://cdn.digiyac.gh/selfie.jpg",
                "+233249999999", TransportMode.FOOT
        ));

        List<AdminRunnerKycView> pending = identityService.listRunnerKycApplications(RunnerKycStatus.PENDING_APPROVAL);
        assertThat(pending).hasSize(1);
        assertThat(pending.getFirst().fullName()).isEqualTo("Kofi Mensah");
        assertThat(pending.getFirst().kycStatus()).isEqualTo(RunnerKycStatus.PENDING_APPROVAL);

        AdminRunnerKycView approved = identityService.reviewRunnerKyc(userId, RunnerKycStatus.APPROVED);
        assertThat(approved.kycStatus()).isEqualTo(RunnerKycStatus.APPROVED);
        assertThat(users.get(userId).getRole()).isEqualTo(UserRole.RUNNER);
        assertThat(identityService.verifyEligibleRunner(userId, ttuId).runnerId()).isEqualTo(userId);
    }

    @Test
    void rejectingOrSuspendingCourierBlocksEligibilityAndMissingProfileThrowsNotFound() {
        AuthTokenResponse customer = identityService.registerCustomer(new RegisterUserRequest(
                "Ama Boateng", "+233240000111", "ama@example.com", "Secret123!", ttuId
        ));
        UUID userId = customer.user().id();

        identityService.submitRunnerKyc(userId, new SubmitRunnerKycRequest(
                ttuId, "0721000456", "GCB", "1029384756",
                "https://cdn.digiyac.gh/id2.jpg", "https://cdn.digiyac.gh/selfie2.jpg",
                "+233248888888", TransportMode.BICYCLE
        ));

        AdminRunnerKycView rejected = identityService.reviewRunnerKyc(userId, RunnerKycStatus.REJECTED);
        assertThat(rejected.kycStatus()).isEqualTo(RunnerKycStatus.REJECTED);
        assertThatThrownBy(() -> identityService.verifyEligibleRunner(userId, ttuId))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("not approved");

        assertThatThrownBy(() -> identityService.reviewRunnerKyc(UUID.randomUUID(), RunnerKycStatus.APPROVED))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void superAdminBootstrapIsIdempotentAndNoOpsWhenPasswordIsBlank() {
        assertThat(identityService.bootstrapSuperAdminIfConfigured("lead@digiyac.local", "+233200000001", "", "Lead")).isFalse();
        assertThat(users).isEmpty();

        assertThat(identityService.bootstrapSuperAdminIfConfigured("lead@digiyac.local", "+233200000001", "AdminPass123!", "Lead Admin")).isTrue();
        assertThat(identityService.bootstrapSuperAdminIfConfigured("lead@digiyac.local", "+233200000001", "AdminPass123!", "Lead Admin")).isFalse();

        AuthTokenResponse login = identityService.login(new LoginRequest("lead@digiyac.local", "AdminPass123!"));
        assertThat(login.user().role()).isEqualTo(UserRole.SUPER_ADMIN);
    }

    @Test
    void rejectedCourierCanResubmitIntoQueueButSuspendedCannot() {
        AuthTokenResponse customer = identityService.registerCustomer(new RegisterUserRequest(
                "Kwame Owusu", "+233240000222", "kwame@example.com", "Secret123!", ttuId
        ));
        UUID userId = customer.user().id();

        identityService.submitRunnerKyc(userId, new SubmitRunnerKycRequest(
                ttuId, "0721000789", "MTN", "0240000222",
                "https://cdn.digiyac.gh/blurry.jpg", "https://cdn.digiyac.gh/selfie.jpg",
                "+233249999000", TransportMode.FOOT
        ));
        identityService.reviewRunnerKyc(userId, RunnerKycStatus.REJECTED);
        assertThat(publishedEvents)
                .containsExactly(new RunnerKycRevokedEvent(userId, ttuId));
        publishedEvents.clear();
        assertThat(identityService.listRunnerKycApplications(RunnerKycStatus.PENDING_APPROVAL)).isEmpty();

        // Resubmit with clearer ID photo using same matric & payout account
        var resubmitted = identityService.submitRunnerKyc(userId, new SubmitRunnerKycRequest(
                ttuId, "0721000789", "MTN", "0240000222",
                "https://cdn.digiyac.gh/clear-id.jpg", "https://cdn.digiyac.gh/clear-selfie.jpg",
                "+233249999000", TransportMode.BICYCLE
        ));
        assertThat(resubmitted.kycStatus()).isEqualTo(RunnerKycStatus.PENDING_APPROVAL);
        assertThat(resubmitted.transportMode()).isEqualTo(TransportMode.BICYCLE);
        assertThat(identityService.listRunnerKycApplications(RunnerKycStatus.PENDING_APPROVAL)).hasSize(1);

        // Approve then refresh session -> role immediately promoted to RUNNER
        identityService.reviewRunnerKyc(userId, RunnerKycStatus.APPROVED);
        assertThat(publishedEvents).isEmpty();
        AuthTokenResponse refreshed = identityService.refreshSession(userId);
        assertThat(refreshed.user().role()).isEqualTo(UserRole.RUNNER);

        // Suspend -> cannot resubmit KYC and publishes revocation event
        identityService.reviewRunnerKyc(userId, RunnerKycStatus.SUSPENDED);
        assertThat(publishedEvents)
                .containsExactly(new RunnerKycRevokedEvent(userId, ttuId));
        assertThatThrownBy(() -> identityService.submitRunnerKyc(userId, new SubmitRunnerKycRequest(
                ttuId, "0721000789", "MTN", "0240000222",
                "https://cdn.digiyac.gh/new.jpg", "https://cdn.digiyac.gh/new-selfie.jpg",
                "+233249999000", TransportMode.FOOT
        )))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("Suspended");
    }
}
