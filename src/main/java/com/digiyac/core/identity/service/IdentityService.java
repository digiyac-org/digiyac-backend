package com.digiyac.core.identity.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.ImageUrlValidator;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.AdminIdentityFacade;
import com.digiyac.core.identity.AdminRunnerKycView;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.RunnerEligibility;
import com.digiyac.core.identity.RunnerKycRevokedEvent;
import com.digiyac.core.identity.RunnerKycStatus;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.dto.GuestCheckoutRequest;
import com.digiyac.core.identity.dto.LoginRequest;
import com.digiyac.core.identity.dto.RegisterUserRequest;
import com.digiyac.core.identity.dto.RunnerKycResponse;
import com.digiyac.core.identity.dto.SubmitRunnerKycRequest;
import com.digiyac.core.identity.entity.RunnerProfileEntity;
import com.digiyac.core.identity.entity.UserEntity;
import com.digiyac.core.identity.repository.RunnerProfileRepository;
import com.digiyac.core.identity.repository.UserRepository;
import com.digiyac.core.identity.security.JwtTokenService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class IdentityService implements IdentityFacade, AdminIdentityFacade {

    private final UserRepository userRepository;
    private final RunnerProfileRepository runnerProfileRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;
    private final ApplicationEventPublisher eventPublisher;
    private final RefreshTokenRotationTx refreshTokenRotationTx;
    private final Supplier<OtpVerificationService> otpVerificationServiceSupplier;

    public IdentityService(
            UserRepository userRepository,
            RunnerProfileRepository runnerProfileRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService
    ) {
        this(userRepository, runnerProfileRepository, passwordEncoder, jwtTokenService, null, null, () -> null);
    }

    public IdentityService(
            UserRepository userRepository,
            RunnerProfileRepository runnerProfileRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            ApplicationEventPublisher eventPublisher
    ) {
        this(userRepository, runnerProfileRepository, passwordEncoder, jwtTokenService, eventPublisher, null, () -> null);
    }

    public IdentityService(
            UserRepository userRepository,
            RunnerProfileRepository runnerProfileRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            ApplicationEventPublisher eventPublisher,
            RefreshTokenRotationTx refreshTokenRotationTx
    ) {
        this(userRepository, runnerProfileRepository, passwordEncoder, jwtTokenService, eventPublisher, refreshTokenRotationTx, () -> null);
    }

    public IdentityService(
            UserRepository userRepository,
            RunnerProfileRepository runnerProfileRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            ApplicationEventPublisher eventPublisher,
            RefreshTokenRotationTx refreshTokenRotationTx,
            OtpVerificationService otpVerificationService
    ) {
        this(
                userRepository,
                runnerProfileRepository,
                passwordEncoder,
                jwtTokenService,
                eventPublisher,
                refreshTokenRotationTx,
                () -> otpVerificationService
        );
    }

    @Autowired
    public IdentityService(
            UserRepository userRepository,
            RunnerProfileRepository runnerProfileRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            ApplicationEventPublisher eventPublisher,
            @Autowired(required = false) RefreshTokenRotationTx refreshTokenRotationTx,
            ObjectProvider<OtpVerificationService> otpVerificationServiceProvider
    ) {
        this(
                userRepository,
                runnerProfileRepository,
                passwordEncoder,
                jwtTokenService,
                eventPublisher,
                refreshTokenRotationTx,
                () -> otpVerificationServiceProvider != null ? otpVerificationServiceProvider.getIfAvailable() : null
        );
    }

    private IdentityService(
            UserRepository userRepository,
            RunnerProfileRepository runnerProfileRepository,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService,
            ApplicationEventPublisher eventPublisher,
            RefreshTokenRotationTx refreshTokenRotationTx,
            Supplier<OtpVerificationService> otpVerificationServiceSupplier
    ) {
        this.userRepository = userRepository;
        this.runnerProfileRepository = runnerProfileRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
        this.eventPublisher = eventPublisher;
        this.refreshTokenRotationTx = refreshTokenRotationTx;
        this.otpVerificationServiceSupplier = otpVerificationServiceSupplier;
    }

    @Transactional
    public AuthTokenResponse registerCustomer(RegisterUserRequest request) {
        String phone = normalizePhone(request.phone());
        String email = normalizeEmail(request.email());
        if (request.password().indexOf('\0') >= 0
                || request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Password contains unsupported characters or exceeds byte limit");
        }
        String passwordHash = passwordEncoder.encode(request.password());

        OtpVerificationService otpService = otpVerificationServiceSupplier.get();
        boolean hasOtpToken = request.otpVerificationToken() != null && !request.otpVerificationToken().isBlank();
        if (hasOtpToken && otpService == null) {
            throw new DomainException(HttpStatus.SERVICE_UNAVAILABLE, "OTP verification service is unavailable");
        }

        Optional<UserEntity> existingByPhone = userRepository.findByPhone(phone);
        if (existingByPhone.isPresent()) {
            UserEntity existing = userRepository.findByIdForUpdate(existingByPhone.get().getId())
                    .orElse(existingByPhone.get());
            if (existing.getAccountTier() != AccountTier.LIGHT || existing.isSuspended()) {
                throw DomainException.conflict("Phone number is already registered; please sign in");
            }
            // Only allow upgrading a LIGHT guest account when ownership of this phone number
            // is cryptographically proven via a verified SMS/WhatsApp SIGNUP OTP token.
            if (!hasOtpToken) {
                throw DomainException.conflict("Phone number is already registered; please sign in");
            }
            if (userRepository.existsByEmailIgnoreCase(email)) {
                throw DomainException.conflict("Email is already registered");
            }
            otpService.consumeSignupVerificationToken(request.otpVerificationToken(), phone, email, true);
            existing.upgradeToStandard(request.universityId(), request.fullName().trim(), email, passwordHash);
            existing.markPhoneVerified(Instant.now());
            // Invalidate every pre-upgrade guest JWT and refresh token to prevent session fixation / pre-account takeover.
            existing.incrementTokenVersion();
            if (refreshTokenRotationTx != null) {
                refreshTokenRotationTx.revokeAllActiveTokensForUser(existing.getId());
            }
            UserEntity upgraded = userRepository.save(existing);
            return buildAuthResponse(upgraded);
        }

        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw DomainException.conflict("Email is already registered");
        }

        Optional<OtpChannel> verifiedChannel = otpService != null
                ? otpService.consumeSignupVerificationToken(request.otpVerificationToken(), phone, email, false)
                : Optional.empty();

        UserEntity created = new UserEntity(
                request.universityId(),
                request.fullName().trim(),
                phone,
                email,
                passwordHash,
                UserRole.CUSTOMER,
                AccountTier.STANDARD
        );
        if (verifiedChannel.isPresent()) {
            Instant verifiedAt = Instant.now();
            if (verifiedChannel.get() == OtpChannel.EMAIL) {
                created.markEmailVerified(verifiedAt);
            } else {
                created.markPhoneVerified(verifiedAt);
            }
        }
        UserEntity saved = userRepository.save(created);
        return buildAuthResponse(saved);
    }

    @Transactional
    public AuthTokenResponse login(LoginRequest request) {
        if (request.password() == null
                || request.password().indexOf('\0') >= 0
                || request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw DomainException.unauthorized("Invalid credentials");
        }
        String raw = request.identifier().trim();
        Optional<UUID> userIdOpt = raw.contains("@")
                ? userRepository.findIdByEmailIgnoreCase(normalizeEmail(raw))
                : userRepository.findIdByPhone(normalizePhoneForLookup(raw));

        UUID userId = userIdOpt.orElseThrow(() -> DomainException.unauthorized("Invalid credentials"));
        // Lock users row before hydrating entity & verifying password/minting refresh token (no stale L1 cache).
        UserEntity user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> DomainException.unauthorized("Invalid credentials"));
        if (user.isSuspended()) {
            throw DomainException.forbidden("Account is suspended");
        }
        if (user.getPasswordHash() == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw DomainException.unauthorized("Invalid credentials");
        }
        return buildAuthResponse(user);
    }

    @Transactional
    public AuthTokenResponse guestCheckoutAuth(GuestCheckoutRequest request) {
        String phone = normalizePhone(request.phone());
        if (userRepository.findByPhone(phone).isPresent()) {
            throw DomainException.conflict("An account with this phone number already exists; please sign in");
        }

        UserEntity guest = new UserEntity(
                request.universityId(),
                request.fullName().trim(),
                phone,
                null,
                null,
                UserRole.CUSTOMER,
                AccountTier.LIGHT
        );
        UserEntity saved = userRepository.save(guest);
        return buildAuthResponse(saved);
    }

    @Transactional
    public RunnerKycResponse submitRunnerKyc(UUID userId, SubmitRunnerKycRequest request) {
        String idDocumentUrl = ImageUrlValidator.validate(request.idDocumentUrl(), "idDocumentUrl");
        String liveSelfieUrl = ImageUrlValidator.validate(request.liveSelfieUrl(), "liveSelfieUrl");

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> DomainException.notFound("User not found"));
        if (user.isSuspended()) {
            throw DomainException.forbidden("Suspended users cannot apply as runners");
        }
        if (user.getAccountTier() == AccountTier.LIGHT) {
            throw DomainException.forbidden("Complete standard account registration before applying as a courier");
        }
        String nationalId = request.nationalIdNumber().trim().toUpperCase(Locale.ROOT);
        String bankHash = sha256Hex(request.bankCode().trim() + ":" + request.accountNumber().trim());

        Optional<RunnerProfileEntity> existingOpt = runnerProfileRepository.findById(userId);
        if (existingOpt.isPresent()) {
            RunnerProfileEntity existing = existingOpt.get();
            if (existing.getKycStatus() == RunnerKycStatus.SUSPENDED) {
                throw DomainException.forbidden("Suspended courier profiles cannot resubmit KYC");
            }
            if (existing.getKycStatus() != RunnerKycStatus.REJECTED) {
                throw DomainException.conflict("Runner KYC profile already submitted");
            }
            if (runnerProfileRepository.existsByUniversityIdAndNationalIdNumberIgnoreCaseAndUserIdNot(
                    request.universityId(), nationalId, userId
            )) {
                throw DomainException.conflict("National ID is already registered in this service area");
            }
            if (runnerProfileRepository.existsByBankAccountHashAndUserIdNot(bankHash, userId)) {
                throw DomainException.conflict("Bank account is already linked to another runner profile");
            }

            existing.resubmit(
                    request.universityId(),
                    nationalId,
                    bankHash,
                    idDocumentUrl,
                    liveSelfieUrl,
                    normalizePhone(request.guarantorPhone()),
                    request.transportMode()
            );
            return RunnerKycResponse.from(runnerProfileRepository.save(existing));
        }

        if (runnerProfileRepository.existsByUniversityIdAndNationalIdNumberIgnoreCase(request.universityId(), nationalId)) {
            throw DomainException.conflict("National ID is already registered in this service area");
        }
        if (runnerProfileRepository.existsByBankAccountHash(bankHash)) {
            throw DomainException.conflict("Bank account is already linked to another runner profile");
        }

        RunnerProfileEntity profile = new RunnerProfileEntity(
                userId,
                request.universityId(),
                nationalId,
                bankHash,
                idDocumentUrl,
                liveSelfieUrl,
                normalizePhone(request.guarantorPhone()),
                request.transportMode()
        );
        return RunnerKycResponse.from(runnerProfileRepository.save(profile));
    }

    public RunnerKycResponse getMyRunnerKyc(UUID userId) {
        RunnerProfileEntity profile = runnerProfileRepository.findById(userId)
                .orElseThrow(() -> DomainException.notFound("Runner KYC profile not found"));
        return RunnerKycResponse.from(profile);
    }

    @Transactional
    public AuthTokenResponse refreshSession(UUID userId) {
        UserEntity user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> DomainException.notFound("User not found"));
        if (user.isSuspended()) {
            throw DomainException.forbidden("User account is suspended");
        }
        return buildAuthResponse(user);
    }

    @Override
    public UserSummary requireActiveUser(UUID userId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> DomainException.notFound("User not found"));
        if (user.isSuspended()) {
            throw DomainException.forbidden("User account is suspended");
        }
        return user.toSummary();
    }

    @Override
    public UserSummary requireActiveUserForSession(UUID userId, long tokenVersion) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> DomainException.notFound("User not found"));
        if (user.isSuspended()) {
            throw DomainException.forbidden("User account is suspended");
        }
        if (user.getTokenVersion() != tokenVersion) {
            throw DomainException.unauthorized("Session has been revoked");
        }
        return user.toSummary();
    }

    @Override
    public RunnerEligibility verifyEligibleRunner(UUID runnerId, UUID universityId) {
        UserEntity user = userRepository.findById(runnerId)
                .orElseThrow(() -> DomainException.notFound("Runner user not found"));
        if (user.isSuspended()) {
            throw DomainException.forbidden("Runner account is suspended");
        }

        RunnerProfileEntity profile = runnerProfileRepository.findById(runnerId)
                .orElseThrow(() -> DomainException.forbidden("Runner KYC profile is required"));
        if (profile.getKycStatus() != RunnerKycStatus.APPROVED) {
            throw DomainException.forbidden("Runner KYC is not approved");
        }
        if (!profile.getUniversityId().equals(universityId)) {
            throw DomainException.forbidden("Runner is not registered for this campus");
        }

        return new RunnerEligibility(
                profile.getUserId(),
                profile.getUniversityId(),
                profile.getTrustTier(),
                profile.getTransportMode()
        );
    }

    @Override
    public List<AdminRunnerKycView> listRunnerKycApplications(RunnerKycStatus status) {
        List<RunnerProfileEntity> profiles = status == null
                ? runnerProfileRepository.findAllByOrderByCreatedAtDesc()
                : runnerProfileRepository.findByKycStatusOrderByCreatedAtDesc(status);

        if (profiles.isEmpty()) {
            return List.of();
        }

        List<UUID> userIds = profiles.stream().map(RunnerProfileEntity::getUserId).toList();
        Map<UUID, UserEntity> usersById = userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(UserEntity::getId, Function.identity()));

        return profiles.stream()
                .map(profile -> toAdminKycView(profile, usersById.get(profile.getUserId())))
                .toList();
    }

    @Override
    @Transactional
    public AdminRunnerKycView reviewRunnerKyc(UUID runnerUserId, RunnerKycStatus targetStatus) {
        if (targetStatus == null || targetStatus == RunnerKycStatus.PENDING_APPROVAL) {
            throw new IllegalArgumentException("Target KYC status must be APPROVED, REJECTED, or SUSPENDED");
        }
        RunnerProfileEntity profile = runnerProfileRepository.findById(runnerUserId)
                .orElseThrow(() -> DomainException.notFound("Runner KYC profile not found"));
        UserEntity user = userRepository.findById(runnerUserId)
                .orElseThrow(() -> DomainException.notFound("Runner user not found"));

        profile.updateKycStatus(targetStatus);
        RunnerProfileEntity savedProfile = runnerProfileRepository.save(profile);

        if (targetStatus == RunnerKycStatus.APPROVED) {
            user.promoteToRunner();
            userRepository.save(user);
        } else if ((targetStatus == RunnerKycStatus.REJECTED || targetStatus == RunnerKycStatus.SUSPENDED)
                && eventPublisher != null) {
            eventPublisher.publishEvent(new RunnerKycRevokedEvent(runnerUserId, savedProfile.getUniversityId()));
        }

        return toAdminKycView(savedProfile, user);
    }

    @Override
    @Transactional
    public boolean bootstrapSuperAdminIfConfigured(String email, String phone, String rawPassword, String fullName) {
        if (rawPassword == null || rawPassword.isBlank() || email == null || email.isBlank() || phone == null || phone.isBlank()) {
            return false;
        }
        String normalizedEmail = normalizeEmail(email);
        String normalizedPhone = normalizePhone(phone);

        if (userRepository.existsByEmailIgnoreCase(normalizedEmail) || userRepository.findByPhone(normalizedPhone).isPresent()) {
            return false;
        }

        UserEntity admin = new UserEntity(
                null,
                fullName == null || fullName.isBlank() ? "DIGIYAC Lead Admin" : fullName.trim(),
                normalizedPhone,
                normalizedEmail,
                passwordEncoder.encode(rawPassword),
                UserRole.SUPER_ADMIN,
                AccountTier.STANDARD
        );
        userRepository.save(admin);
        return true;
    }

    private AdminRunnerKycView toAdminKycView(RunnerProfileEntity profile, UserEntity user) {
        return new AdminRunnerKycView(
                profile.getUserId(),
                profile.getUniversityId(),
                user != null ? user.getFullName() : "Unknown Customer",
                user != null ? user.getPhone() : "",
                user != null ? user.getEmail() : null,
                profile.getNationalIdNumber(),
                profile.getTransportMode(),
                profile.getIdDocumentUrl(),
                profile.getLiveSelfieUrl(),
                profile.getGuarantorPhone(),
                profile.getKycStatus(),
                profile.getTrustTier(),
                profile.getRatingAvg(),
                profile.isOnline(),
                profile.getCreatedAt()
        );
    }

    private AuthTokenResponse buildAuthResponse(UserEntity user) {
        if (refreshTokenRotationTx != null) {
            return refreshTokenRotationTx.issueSessionTokens(user);
        }
        String token = jwtTokenService.issueToken(user.toAuthenticatedUser(), user.getTokenVersion());
        return new AuthTokenResponse(token, jwtTokenService.getAccessTtlSeconds(), user.toSummary());
    }

    static String normalizePhone(String phone) {
        return OtpVerificationService.normalizePhoneE164(phone);
    }

    /**
     * Non-throwing canonicalization for lookup paths ({@code login}, {@code requestPasswordReset})
     * so malformed identifiers return uniform {@code 401}/silent responses instead of leaking validation errors.
     */
    static String normalizePhoneForLookup(String phone) {
        if (phone == null || phone.isBlank()) {
            return "";
        }
        String compact = phone.trim().replaceAll("[\\s()-]+", "");
        if (compact.matches("^0[0-9]{9}$")) {
            return "+233" + compact.substring(1);
        }
        if (compact.matches("^233[0-9]{9}$")) {
            return "+" + compact;
        }
        return compact;
    }

    static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
