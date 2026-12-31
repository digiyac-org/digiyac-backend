package com.digiyac.core.identity;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.dto.GuestCheckoutRequest;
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
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IdentityServiceTest {

    private Map<UUID, UserEntity> users;
    private Map<UUID, RunnerProfileEntity> runners;
    private IdentityService identityService;

    @BeforeEach
    void setUp() {
        users = new HashMap<>();
        runners = new HashMap<>();

        UserRepository userRepository = (UserRepository) Proxy.newProxyInstance(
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

        RunnerProfileRepository runnerRepo = (RunnerProfileRepository) Proxy.newProxyInstance(
                RunnerProfileRepository.class.getClassLoader(),
                new Class<?>[]{RunnerProfileRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        RunnerProfileEntity r = (RunnerProfileEntity) args[0];
                        runners.put(r.getUserId(), r);
                        yield r;
                    }
                    case "findById" -> Optional.ofNullable(runners.get((UUID) args[0]));
                    case "existsById" -> runners.containsKey((UUID) args[0]);
                    case "existsByUniversityIdAndNationalIdNumberIgnoreCase" -> runners.values().stream()
                            .anyMatch(r -> r.getUniversityId().equals(args[0])
                                    && r.getNationalIdNumber().equalsIgnoreCase((String) args[1]));
                    case "existsByBankAccountHash" -> runners.values().stream()
                            .anyMatch(r -> r.getBankAccountHash().equals(args[0]));
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
        JwtTokenService jwtTokenService = new JwtTokenService(
                "super-secret-test-signing-key-32-bytes-minimum",
                3600,
                new ObjectMapper(),
                Clock.fixed(Instant.parse("2026-11-25T03:00:00Z"), ZoneOffset.UTC)
        );
        identityService = new IdentityService(userRepository, runnerRepo, passwordEncoder, jwtTokenService);
    }

    @Test
    void registerCustomerRejectsExistingLightGuestAccountWithoutHijacking() {
        UUID campusId = UUID.randomUUID();
        AuthTokenResponse guestSession = identityService.guestCheckoutAuth(
                new GuestCheckoutRequest("Guest Sender", "+233241112222", campusId));
        assertThat(guestSession.user().accountTier()).isEqualTo(AccountTier.LIGHT);

        assertThatThrownBy(() -> identityService.registerCustomer(
                new RegisterUserRequest("Attacker", "+233 24 111 2222", "attacker@example.com", "Password123!", campusId)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("already registered; please sign in");

        UserEntity original = users.get(guestSession.user().id());
        assertThat(original.getAccountTier()).isEqualTo(AccountTier.LIGHT);
        assertThat(original.getEmail()).isNull();
        assertThat(original.getPasswordHash()).isNull();
    }

    @Test
    void guestCheckoutBlocksHijackOfRegisteredStandardAccount() {
        UUID campusId = UUID.randomUUID();
        identityService.registerCustomer(
                new RegisterUserRequest("Ama", "+233241112222", "ama@example.com", "Password123!", campusId));

        assertThatThrownBy(() -> identityService.guestCheckoutAuth(new GuestCheckoutRequest("Attacker", "+233241112222", campusId)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("already exists; please sign in");
    }

    @Test
    void guestCheckoutBlocksHijackOfExistingLightAccount() {
        UUID campusId = UUID.randomUUID();
        identityService.guestCheckoutAuth(
                new GuestCheckoutRequest("Real Guest", "+233241119999", campusId));

        assertThatThrownBy(() -> identityService.guestCheckoutAuth(
                new GuestCheckoutRequest("Attacker", "+233 24 111 9999", campusId)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("already exists; please sign in");
    }

    @Test
    void submitRunnerKycRejectsUnsafeImageUrlsAndAcceptsRasterDataUrl() {
        UUID campusId = UUID.randomUUID();
        AuthTokenResponse user = identityService.registerCustomer(
                new RegisterUserRequest("Safe Runner", "+233247778888", "safe@example.com", "Password123!", campusId));

        assertThatThrownBy(() -> identityService.submitRunnerKyc(user.user().id(), new SubmitRunnerKycRequest(
                campusId, "GHA-111222333-4", "MTN", "0247778888",
                "javascript:alert(1)", "https://cdn.digiyac.gh/selfie.jpg", "+233240001111", TransportMode.FOOT)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> identityService.submitRunnerKyc(user.user().id(), new SubmitRunnerKycRequest(
                campusId, "GHA-111222333-4", "MTN", "0247778888",
                "https://cdn.digiyac.gh/id.jpg", "data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=", "+233240001111", TransportMode.FOOT)))
                .isInstanceOf(IllegalArgumentException.class);

        var kyc = identityService.submitRunnerKyc(user.user().id(), new SubmitRunnerKycRequest(
                campusId, "GHA-111222333-4", "MTN", "0247778888",
                "data:image/png;base64,iVBORw0KGgo=", "https://cdn.digiyac.gh/selfie.jpg", "+233240001111", TransportMode.FOOT));
        assertThat(kyc.kycStatus()).isEqualTo(RunnerKycStatus.PENDING_APPROVAL);
    }

    @Test
    void submitRunnerKycBlocksDuplicateNationalIdOrBankHash() {
        UUID campusId = UUID.randomUUID();
        AuthTokenResponse r1 = identityService.registerCustomer(
                new RegisterUserRequest("Kofi", "+233242223333", "k@example.com", "Password123!", campusId));
        AuthTokenResponse r2 = identityService.registerCustomer(
                new RegisterUserRequest("Yaw", "+233244445555", "y@example.com", "Password123!", campusId));

        identityService.submitRunnerKyc(r1.user().id(), new SubmitRunnerKycRequest(
                campusId, "gha-123456789-0", "MTN", "0242223333", "https://id1", "https://selfie1", "+233249998888", TransportMode.BICYCLE));

        assertThatThrownBy(() -> identityService.submitRunnerKyc(r2.user().id(), new SubmitRunnerKycRequest(
                campusId, "GHA-123456789-0", "MTN", "0249999999", "https://id2", "https://selfie2", "+233247776666", TransportMode.FOOT)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("National ID");

        assertThatThrownBy(() -> identityService.submitRunnerKyc(r2.user().id(), new SubmitRunnerKycRequest(
                campusId, "GHA-987654321-0", "MTN", "0242223333", "https://id2", "https://selfie2", "+233247776666", TransportMode.FOOT)))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("Bank account");
    }

    @Test
    void verifyEligibleRunnerRequiresApprovedKycAndMatchingServiceArea() {
        UUID campusId = UUID.randomUUID();
        AuthTokenResponse r1 = identityService.registerCustomer(
                new RegisterUserRequest("Runner", "+233243334444", "r@example.com", "Password123!", campusId));
        identityService.submitRunnerKyc(r1.user().id(), new SubmitRunnerKycRequest(
                campusId, "GHA-555555555-1", "MTN", "0243334444", "https://id", "https://selfie", "+233240000000", TransportMode.FOOT));

        assertThatThrownBy(() -> identityService.verifyEligibleRunner(r1.user().id(), campusId))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("not approved");

        runners.get(r1.user().id()).setKycStatusForTest(RunnerKycStatus.APPROVED);

        RunnerEligibility eligibility = identityService.verifyEligibleRunner(r1.user().id(), campusId);
        assertThat(eligibility.runnerId()).isEqualTo(r1.user().id());
        assertThat(eligibility.transportMode()).isEqualTo(TransportMode.FOOT);

        assertThatThrownBy(() -> identityService.verifyEligibleRunner(r1.user().id(), UUID.randomUUID()))
                .isInstanceOf(DomainException.class)
                .hasMessageContaining("campus");
    }
}
