package com.hikmethankolay.template.passkey;

import com.hikmethankolay.template.audit.AuditEvent;
import com.hikmethankolay.template.audit.AuditLog;
import com.hikmethankolay.template.common.ApiException;
import com.hikmethankolay.template.common.ProblemType;
import com.hikmethankolay.template.config.AppProperties;
import com.hikmethankolay.template.mail.SecurityMailer;
import com.hikmethankolay.template.mfa.MfaService;
import com.hikmethankolay.template.passkey.dto.AddPasskeyRequest;
import com.hikmethankolay.template.passkey.dto.PasskeyResponse;
import com.hikmethankolay.template.user.User;
import com.hikmethankolay.template.user.UserRepository;
import com.hikmethankolay.template.user.UserService;
import com.webauthn4j.WebAuthnManager;
import com.webauthn4j.converter.AttestedCredentialDataConverter;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.credential.CredentialRecordImpl;
import com.webauthn4j.data.AuthenticationData;
import com.webauthn4j.data.AuthenticationParameters;
import com.webauthn4j.data.PublicKeyCredentialParameters;
import com.webauthn4j.data.PublicKeyCredentialType;
import com.webauthn4j.data.RegistrationData;
import com.webauthn4j.data.RegistrationParameters;
import com.webauthn4j.data.attestation.statement.COSEAlgorithmIdentifier;
import com.webauthn4j.data.attestation.statement.NoneAttestationStatement;
import com.webauthn4j.data.client.CollectedClientData;
import com.webauthn4j.data.client.Origin;
import com.webauthn4j.server.ServerProperty;
import com.webauthn4j.util.exception.WebAuthnException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Adds, lists and removes passkeys, and checks the ones used to sign in (WebAuthn, verified by WebAuthn4J).
 *
 * <ul>
 *   <li>Every passkey must verify its user (PIN, fingerprint, face), so it is two factors in one: a login with it asks
 *       for no authenticator code. Adding one therefore needs the password, and a code when two-factor authentication
 *       is on.</li>
 *   <li>Accepted origins are {@code app.cors.allowed-origins}, the frontends that may call the API.</li>
 *   <li>Attestation (proof of the authenticator's make) is not requested: any authenticator is welcome.</li>
 * </ul>
 */
@Service
public class PasskeyService {

    private static final Logger log = LoggerFactory.getLogger(PasskeyService.class);

    private static final String LOGIN = "login";

    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

    /** ES256, which nearly every authenticator has, and RS256 for older Windows Hello. */
    private static final List<PublicKeyCredentialParameters> ALGORITHMS = List.of(
            new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.ES256),
            new PublicKeyCredentialParameters(PublicKeyCredentialType.PUBLIC_KEY, COSEAlgorithmIdentifier.RS256));

    private final PasskeyRepository passkeys;

    private final PasskeyChallenges challenges;

    private final UserRepository users;

    private final UserService userService;

    private final MfaService mfa;

    private final AuditLog audit;

    private final SecurityMailer securityMailer;

    private final PasskeyProperties properties;

    private final String rpId;

    private final String rpName;

    private final Set<Origin> origins;

    private final WebAuthnManager webAuthn;

    private final AttestedCredentialDataConverter credentialData;

    /**
     * Creates the service.
     *
     * @param passkeys       passkey storage
     * @param challenges     the challenges passkeys sign
     * @param users          user storage
     * @param userService    checks the password
     * @param mfa            checks both factors when two-factor authentication is on
     * @param audit          audit trail
     * @param securityMailer tells the user about added and removed passkeys
     * @param properties     passkey settings
     * @param appProperties  the frontend's origins and URL, and the application's name
     */
    public PasskeyService(
            PasskeyRepository passkeys,
            PasskeyChallenges challenges,
            UserRepository users,
            UserService userService,
            MfaService mfa,
            AuditLog audit,
            SecurityMailer securityMailer,
            PasskeyProperties properties,
            AppProperties appProperties) {
        this.passkeys = passkeys;
        this.challenges = challenges;
        this.users = users;
        this.userService = userService;
        this.mfa = mfa;
        this.audit = audit;
        this.securityMailer = securityMailer;
        this.properties = properties;
        this.rpId = StringUtils.hasText(properties.rpId())
                ? properties.rpId()
                : URI.create(appProperties.mail().linkBaseUrl()).getHost();
        this.rpName = appProperties.mail().appName();
        List<String> allowed = appProperties.cors().allowedOrigins();
        this.origins =
                allowed == null ? Set.of() : allowed.stream().map(Origin::new).collect(Collectors.toSet());
        ObjectConverter converter = new ObjectConverter();
        this.webAuthn = WebAuthnManager.createNonStrictWebAuthnManager(converter);
        this.credentialData = new AttestedCredentialDataConverter(converter);
    }

    /**
     * Confirms the user and prepares a new passkey.
     *
     * @param userId          the user
     * @param currentPassword the user's password
     * @param code            a code from the authenticator app; needed when two-factor authentication is on
     * @return the options for {@code PublicKeyCredential.parseCreationOptionsFromJSON()}
     * @throws ApiException 400 if the password or code is wrong, 409 if the user has the most passkeys allowed, 429
     *                      after repeated failures, 503 without Redis
     */
    @Transactional
    public Map<String, Object> creationOptions(long userId, String currentPassword, String code) {
        if (!mfa.confirmBothFactorsIfEnabled(userId, currentPassword, code)) {
            userService.confirmPassword(userId, currentPassword);
        }
        User user = findUser(users.findById(userId));
        List<Passkey> existing = passkeys.findAllByUserIdOrderByIdAsc(userId);
        requireRoom(existing.size());
        return Map.of(
                "rp", Map.of("id", rpId, "name", rpName),
                "user",
                        Map.of(
                                "id", BASE64.encodeToString(userHandle(userId)),
                                "name", user.getUsername(),
                                "displayName", user.getUsername()),
                "challenge", challenges.issue(addPurpose(userId)),
                "pubKeyCredParams",
                        ALGORITHMS.stream()
                                .map(algorithm -> Map.of(
                                        "type",
                                        "public-key",
                                        "alg",
                                        algorithm.getAlg().getValue()))
                                .toList(),
                "timeout", properties.challengeTtl().toMillis(),
                // The browser refuses an authenticator that already holds one of these.
                "excludeCredentials",
                        existing.stream()
                                .map(passkey -> Map.of(
                                        "type", "public-key", "id", BASE64.encodeToString(passkey.getCredentialId())))
                                .toList(),
                "authenticatorSelection",
                        Map.of("residentKey", "required", "requireResidentKey", true, "userVerification", "required"),
                "attestation", "none");
    }

    /**
     * Stores a new passkey.
     *
     * @param userId  the user {@link #creationOptions} confirmed
     * @param request the name and what the browser returned
     * @return the passkey
     * @throws ApiException 400 if the passkey does not verify or its options expired, 409 if the user has the most
     *                      passkeys allowed, 503 without Redis
     */
    @Transactional
    public PasskeyResponse add(long userId, AddPasskeyRequest request) {
        RegistrationData data;
        try {
            data = parse(() ->
                    webAuthn.parseRegistrationResponseJSON(request.credential().toString()));
            verify(
                    data.getCollectedClientData(),
                    addPurpose(userId),
                    server -> webAuthn.verify(data, new RegistrationParameters(server, ALGORITHMS, true, true)));
        } catch (InvalidPasskeyException ex) {
            throw ApiException.badRequest(
                    ProblemType.INVALID_PASSKEY, "The passkey does not verify, or its options expired. Start again.");
        }
        // Serializes concurrent adds, so the count below sees them.
        User user = findUser(users.findLockedById(userId));
        requireRoom(passkeys.findAllByUserIdOrderByIdAsc(userId).size());
        // Verified above, so none of these is missing.
        var authenticator = Objects.requireNonNull(data.getAttestationObject()).getAuthenticatorData();
        var credential = Objects.requireNonNull(authenticator.getAttestedCredentialData());
        Passkey passkey = passkeys.save(new Passkey(
                userId,
                request.name().strip(),
                credential.getCredentialId(),
                credentialData.convert(credential),
                authenticator.getSignCount(),
                authenticator.isFlagBE(),
                authenticator.isFlagBS()));
        audit.record(AuditEvent.PASSKEY_ADDED, userId, "passkeyId", passkey.getId());
        securityMailer.passkeyAdded(user.getEmail(), passkey.getName());
        return PasskeyResponse.from(passkey);
    }

    /**
     * Lists the user's passkeys.
     *
     * @param userId the user
     * @return the passkeys, oldest first
     */
    @Transactional(readOnly = true)
    public List<PasskeyResponse> list(long userId) {
        return passkeys.findAllByUserIdOrderByIdAsc(userId).stream()
                .map(PasskeyResponse::from)
                .toList();
    }

    /**
     * Removes a passkey. Needs the password, so the account keeps a way to sign in.
     *
     * @param userId          the user
     * @param id              the passkey
     * @param currentPassword the user's password
     * @throws ApiException 400 if the password is wrong, 404 if the user has no such passkey, 429 after repeated wrong
     *                      passwords
     */
    @Transactional
    public void remove(long userId, long id, String currentPassword) {
        Passkey passkey = passkeys.findByIdAndUserId(id, userId)
                .orElseThrow(() ->
                        ApiException.notFound(ProblemType.PASSKEY_NOT_FOUND, "You have no passkey with this id."));
        userService.confirmPassword(userId, currentPassword);
        passkeys.delete(passkey);
        audit.record(AuditEvent.PASSKEY_REMOVED, userId, "passkeyId", id);
        securityMailer.passkeyRemoved(findUser(users.findById(userId)).getEmail(), passkey.getName());
    }

    /**
     * Prepares a login. It names no account, so it tells nothing about who has one.
     *
     * @return the options for {@code PublicKeyCredential.parseRequestOptionsFromJSON()}
     * @throws ApiException 503 without Redis
     */
    public Map<String, Object> requestOptions() {
        return Map.of(
                "challenge",
                challenges.issue(LOGIN),
                "timeout",
                properties.challengeTtl().toMillis(),
                "rpId",
                rpId,
                "userVerification",
                "required");
    }

    /**
     * Checks a passkey used to sign in. The caller still has to check that the account may sign in.
     *
     * @param credential what the browser returned, as JSON
     * @return the user it belongs to, or empty if it is unknown, does not verify or its options expired
     * @throws ApiException 503 without Redis
     */
    @Transactional
    public Optional<Long> authenticate(String credential) {
        try {
            AuthenticationData data = parse(() -> webAuthn.parseAuthenticationResponseJSON(credential));
            Passkey passkey = passkeys.findByCredentialId(data.getCredentialId())
                    // The passkey also names its user; WebAuthn asks to compare both.
                    .filter(found -> Arrays.equals(userHandle(found.getUserId()), data.getUserHandle()))
                    .orElseThrow(() -> new InvalidPasskeyException("unknown credential or user handle"));
            var stored = new CredentialRecordImpl(
                    new NoneAttestationStatement(),
                    true,
                    passkey.isBackupEligible(),
                    passkey.isBackedUp(),
                    passkey.getSignCount(),
                    credentialData.convert(passkey.getCredentialData()),
                    null,
                    null,
                    null,
                    null);
            verify(
                    data.getCollectedClientData(),
                    LOGIN,
                    // Also refuses a counter that did not grow: the sign of a copied authenticator.
                    server -> webAuthn.verify(data, new AuthenticationParameters(server, stored, null, true, true)));
            var authenticator = Objects.requireNonNull(data.getAuthenticatorData());
            passkey.used(authenticator.getSignCount(), authenticator.isFlagBS());
            return Optional.of(passkey.getUserId());
        } catch (InvalidPasskeyException ex) {
            return Optional.empty();
        }
    }

    /**
     * Uses the signed challenge up, then verifies the rest: origin, domain, signature, user verification.
     *
     * @param client  what the browser signed
     * @param purpose what the challenge must have been issued for
     * @param check   the WebAuthn4J verification, given what this server expects
     */
    private void verify(CollectedClientData client, String purpose, Consumer<ServerProperty> check) {
        if (client == null
                || !challenges.consume(
                        BASE64.encodeToString(client.getChallenge().getValue()), purpose)) {
            throw new InvalidPasskeyException("unknown, used or expired challenge");
        }
        try {
            check.accept(ServerProperty.builder()
                    .origins(origins)
                    .rpId(rpId)
                    .challenge(client.getChallenge())
                    .build());
        } catch (WebAuthnException ex) {
            throw new InvalidPasskeyException(ex.getClass().getSimpleName());
        }
    }

    /**
     * Reads what the browser returned.
     *
     * @param parser the WebAuthn4J parser
     * @param <T>    registration or authentication data
     * @return the parsed data
     */
    private static <T> T parse(Supplier<T> parser) {
        try {
            return parser.get();
        } catch (RuntimeException ex) {
            // Untrusted input read without any I/O: whatever the parser trips over, the input is malformed.
            throw new InvalidPasskeyException(ex.getClass().getSimpleName());
        }
    }

    private void requireRoom(int count) {
        if (count >= properties.maxPerUser()) {
            throw ApiException.conflict(
                    ProblemType.PASSKEY_LIMIT_REACHED,
                    "You have " + properties.maxPerUser() + " passkeys; remove one before adding another.");
        }
    }

    private static String addPurpose(long userId) {
        return "add:" + userId;
    }

    private static byte[] userHandle(long userId) {
        return ByteBuffer.allocate(Long.BYTES).putLong(userId).array();
    }

    private static User findUser(Optional<User> user) {
        return user.orElseThrow(() -> ApiException.notFound(ProblemType.USER_NOT_FOUND, "User not found."));
    }

    /** The browser's answer is malformed or does not verify. Never leaves this class. */
    private static final class InvalidPasskeyException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        InvalidPasskeyException(String reason) {
            super(reason);
            log.debug("Passkey refused: {}", reason);
        }
    }
}
