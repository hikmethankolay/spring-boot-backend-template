package com.hikmethankolay.template.common;

import java.net.URI;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/**
 * The {@code type} of the problem details this API returns, so clients can tell errors apart without
 * parsing {@code detail}. Each type is the URN {@code urn:problem:<code>}; errors raised by Spring MVC
 * itself (malformed JSON, unsupported media type, ...) keep {@code about:blank}.
 *
 * <p>The list is published in the OpenAPI document, in the description of {@code Problem.type}.</p>
 */
public enum ProblemType {

    /** The request body failed Bean Validation; the fields are listed in {@code errors}. */
    VALIDATION_FAILED("validation-failed", "The request body is invalid; the fields are listed in `errors`"),

    /** The {@code sort} parameter names a property that cannot be sorted by. */
    INVALID_SORT("invalid-sort", "The `sort` parameter names a property that cannot be sorted by"),

    /** The {@code page} parameter is so large that the page would start past the last row the database can skip. */
    PAGE_TOO_LARGE("page-too-large", "The `page` parameter times `size` is too large"),

    /** Wrong login credentials, or a refresh token that is missing, invalid, expired or already used. */
    INVALID_CREDENTIALS(
            "invalid-credentials",
            "Wrong username, email or password, or a refresh token that is missing, invalid, expired or already used"),

    /** The access token is missing, invalid, expired or revoked. */
    UNAUTHENTICATED("unauthenticated", "The access token is missing, invalid, expired or revoked"),

    /** A state-changing request authenticated by cookie came from an unknown origin (CSRF protection). */
    CROSS_SITE_REQUEST(
            "cross-site-request",
            "A request authenticated by cookie needs an allowed Origin or the header X-Requested-With: XMLHttpRequest"),

    /** The caller is authenticated but lacks the required role. */
    FORBIDDEN("forbidden", "The caller is authenticated but lacks the required role"),

    /** Login refused because the email address is not verified yet. */
    EMAIL_NOT_VERIFIED("email-not-verified", "The email address must be verified before logging in"),

    /** Login refused because an administrator suspended the account. */
    ACCOUNT_SUSPENDED("account-suspended", "An administrator suspended this account; it cannot log in"),

    /** The caller's current password, required to confirm a change, is missing or wrong. */
    WRONG_PASSWORD(
            "wrong-password", "The caller's current password, required to confirm the change, is missing or wrong"),

    /** The new password is shorter than 15 characters and the user has no two-factor authentication. */
    PASSWORD_TOO_SHORT(
            "password-too-short", "The new password needs 15 characters, or 8 with two-factor authentication"),

    /** The new password is on the list of common and breached passwords. */
    PASSWORD_BREACHED("password-breached", "The new password is common or appeared in a data breach; choose another"),

    /** An email verification or password reset token is unknown, used or expired. */
    INVALID_TOKEN("invalid-token", "The email verification or password reset token is unknown, used or expired"),

    /** The owner sent a broadcast while another was being queued, or less than a minute after the previous one. */
    BROADCAST_IN_PROGRESS(
            "broadcast-in-progress",
            "Another broadcast is still being queued or started less than a minute ago; wait and retry"),

    /** An unsubscribe link's token is malformed or was not issued by this server. */
    UNSUBSCRIBE_TOKEN_INVALID(
            "unsubscribe-token-invalid", "The unsubscribe link's token is malformed or was not issued by this server"),

    /** The username belongs to another account. */
    USERNAME_TAKEN("username-taken", "The username belongs to another account"),

    /** The email address belongs to another account. */
    EMAIL_TAKEN("email-taken", "The email address belongs to another account"),

    /** Only the owner can change roles and manage administrators. */
    OWNER_REQUIRED("owner-required", "Only the owner can change roles and manage administrators"),

    /**
     * The owner account cannot be deleted, demoted or suspended, and the OWNER role cannot be assigned, through the
     * API.
     */
    OWNER_PROTECTED(
            "owner-protected",
            "The owner account cannot be deleted, demoted or suspended, and the OWNER role cannot be assigned, through "
                    + "the API"),

    /** An administrator tried to change, delete or suspend their own account through the admin endpoints. */
    OWN_ACCOUNT(
            "own-account",
            "Administrators cannot change, delete or suspend their own account through the admin endpoints"),

    /** No user has the requested id. */
    USER_NOT_FOUND("user-not-found", "No user has this id"),

    /** The caller has no note with the requested id; other users' notes look the same as missing ones. */
    NOTE_NOT_FOUND("note-not-found", "The caller has no note with this id"),

    /** The caller already has {@code app.notes.max-per-user} notes. */
    NOTE_LIMIT_REACHED("note-limit-reached", "Delete a note before creating another"),

    /** The caller has no file with the requested id; other users' files look the same as missing ones. */
    FILE_NOT_FOUND("file-not-found", "The caller has no file with this id"),

    /** The caller already has the most files allowed. */
    FILE_LIMIT_REACHED("file-limit-reached", "Delete a file before uploading another"),

    /** The upload is larger than {@code app.files.max-size}. */
    FILE_TOO_LARGE("file-too-large", "The uploaded file is too large"),

    /** The contents of the upload are not of an accepted type. */
    FILE_TYPE_NOT_ALLOWED("file-type-not-allowed", "The uploaded file is not of an accepted type"),

    /** The object storage did not answer or refused the request. */
    FILE_STORAGE_UNAVAILABLE("file-storage-unavailable", "The file storage is not available; retry later"),

    /** {@code app.files.enabled} is {@code false}. */
    FILES_DISABLED("files-disabled", "File uploads are turned off on this server"),

    /** The caller has no session with the requested id; other users' sessions look the same as missing ones. */
    SESSION_NOT_FOUND("session-not-found", "The caller has no session with this id"),

    /** The caller has no linked provider account with the requested id; other users' look the same as missing. */
    SOCIAL_ACCOUNT_NOT_FOUND("social-account-not-found", "The caller has no linked provider account with this id"),

    /** The caller has no passkey with this id. */
    PASSKEY_NOT_FOUND("passkey-not-found", "The caller has no passkey with this id"),

    /** The caller has the most passkeys allowed. */
    PASSKEY_LIMIT_REACHED("passkey-limit-reached", "Remove a passkey before adding another"),

    /** A new passkey does not verify. */
    INVALID_PASSKEY(
            "invalid-passkey",
            "The new passkey does not verify, or the options it was created with expired or were used"),

    /** The caller has no access token with the requested id; other users' tokens look the same as missing ones. */
    ACCESS_TOKEN_NOT_FOUND("access-token-not-found", "The caller has no access token with this id"),

    /** A new access token would outlive {@code app.access-tokens.max-lifetime}. */
    ACCESS_TOKEN_LIFETIME_TOO_LONG(
            "access-token-lifetime-too-long", "The requested lifetime is longer than this server allows"),

    /** The caller already has {@code app.access-tokens.max-per-user} unexpired tokens. */
    ACCESS_TOKEN_LIMIT_REACHED("access-token-limit-reached", "Revoke an access token before creating another"),

    /** The caller has no webhook endpoint with the requested id; other users' look the same as missing ones. */
    WEBHOOK_NOT_FOUND("webhook-not-found", "The caller has no webhook endpoint with this id"),

    /** The endpoint has no delivery with the requested id. */
    WEBHOOK_DELIVERY_NOT_FOUND("webhook-delivery-not-found", "The webhook endpoint has no delivery with this id"),

    /** The delivery is still queued or being sent; only sent and failed deliveries can be sent again. */
    WEBHOOK_DELIVERY_PENDING("webhook-delivery-pending", "The webhook delivery is still queued or being sent"),

    /** The endpoint URL is malformed, not HTTPS where required, or does not resolve to a public address. */
    WEBHOOK_URL_INVALID("webhook-url-invalid", "The webhook URL is invalid or points to a non-public address"),

    /** An unknown event type was requested. */
    WEBHOOK_EVENT_TYPE_INVALID("webhook-event-type-invalid", "There is no webhook event type with this name"),

    /** Application-wide events need {@code app.webhooks.admin-events-min-role}. */
    WEBHOOK_EVENT_NOT_ALLOWED("webhook-event-not-allowed", "The caller's role cannot receive this webhook event"),

    /** The caller already has {@code app.webhooks.max-endpoints-per-user} endpoints. */
    WEBHOOK_LIMIT_REACHED("webhook-limit-reached", "Delete a webhook endpoint before registering another"),

    /** The endpoint is turned off; turn it on before sending to it. */
    WEBHOOK_ENDPOINT_DISABLED("webhook-endpoint-disabled", "The webhook endpoint is turned off"),

    /** {@code app.webhooks.enabled} is {@code false}. */
    WEBHOOKS_DISABLED("webhooks-disabled", "Webhooks are turned off on this server"),

    /** {@code app.access-tokens.enabled} is {@code false}. */
    ACCESS_TOKENS_DISABLED("access-tokens-disabled", "Personal access tokens are turned off on this server"),

    /** The authenticator or recovery code is wrong, expired or already used. */
    INVALID_MFA_CODE("invalid-mfa-code", "The authenticator or recovery code is wrong, expired or already used"),

    /** The MFA token from the login response is unknown, used or expired. */
    MFA_CHALLENGE_EXPIRED("mfa-challenge-expired", "The MFA token is unknown, used or expired; log in again"),

    /** Two-factor authentication is already on. */
    TOTP_ALREADY_ENABLED("totp-already-enabled", "Two-factor authentication is already enabled"),

    /** Two-factor authentication is off, or no enrollment is pending. */
    TOTP_NOT_ENABLED("totp-not-enabled", "Two-factor authentication is not enabled, or no enrollment is pending"),

    /** The social login provider in the path is unknown or not configured. */
    PROVIDER_NOT_CONFIGURED("provider-not-configured", "This login provider is not configured"),

    /** The provider did not return a verified email address. */
    SOCIAL_EMAIL_UNVERIFIED(
            "social-email-unverified", "The provider account has no verified email address to log in with"),

    /** The provider's email belongs to an account whose own email is not verified, so it is not linked. */
    SOCIAL_ACCOUNT_CONFLICT(
            "social-account-conflict",
            "An account with this email exists but its email is not verified; log in with its password first"),

    /** The change conflicts with data written concurrently. */
    CONFLICT("conflict", "The change conflicts with data written at the same time; retry it"),

    /** The {@code If-Match} header does not match the resource's current {@code ETag}. */
    PRECONDITION_FAILED(
            "precondition-failed",
            "The `If-Match` header does not match the resource's current `ETag`: it changed since it was read; reload "
                    + "it and retry"),

    /** Too many failed logins for the IP or the account. */
    LOGIN_LOCKED("login-locked", "Too many failed logins for this IP or account; wait for `Retry-After` seconds"),

    /** Login is refused because the brute-force counters cannot be checked (Redis is unavailable). */
    LOGIN_UNAVAILABLE("login-unavailable", "Login is temporarily unavailable; retry later"),

    /** The Idempotency-Key header is empty or too long. */
    IDEMPOTENCY_KEY_INVALID(
            "idempotency-key-invalid", "The `Idempotency-Key` header is empty or longer than 255 characters"),

    /** A request with the same Idempotency-Key is still running, or cannot be checked right now. */
    IDEMPOTENCY_KEY_IN_USE(
            "idempotency-key-in-use", "A request with this `Idempotency-Key` is still running; retry it later"),

    /** The Idempotency-Key was used before for a request with another path or body. */
    IDEMPOTENCY_KEY_REUSED(
            "idempotency-key-reused", "This `Idempotency-Key` was used for a different request; use a new key"),

    /** The client exceeded the request rate limit. */
    RATE_LIMITED("rate-limited", "Too many requests from this IP; wait for `Retry-After` seconds"),

    /** An unexpected server error. */
    INTERNAL_ERROR("internal-error", "Unexpected server error; quote `X-Trace-Id` when reporting it");

    private static final String URN_PREFIX = "urn:problem:";

    private final URI uri;

    private final String description;

    /**
     * Creates a problem type.
     *
     * @param code        the last part of the URN
     * @param description when the problem occurs
     */
    ProblemType(String code, String description) {
        this.uri = URI.create(URN_PREFIX + code);
        this.description = description;
    }

    /**
     * Returns the value of the {@code type} member.
     *
     * @return the URN, e.g. {@code urn:problem:username-taken}
     */
    public URI uri() {
        return uri;
    }

    /**
     * Returns when the problem occurs.
     *
     * @return a one-line description
     */
    public String description() {
        return description;
    }

    /**
     * Builds a problem detail of this type.
     *
     * @param status the response status
     * @param detail human-readable explanation, sent to the client
     * @return the problem detail
     */
    public ProblemDetail problem(HttpStatusCode status, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(uri);
        return problem;
    }
}
