package com.hikmethankolay.template.audit;

import org.slf4j.event.Level;

/**
 * Security-relevant events recorded by {@link AuditLog}. Add an entry here for every new action
 * that should be traceable after an incident.
 */
public enum AuditEvent {

    /** A new account was registered. */
    USER_REGISTERED("user.registered", Level.INFO),

    /** Someone signed up with the email address of an existing account; its owner was told by email. */
    REGISTRATION_REPEATED("user.registration_repeated", Level.INFO),

    /** A user confirmed their email address. */
    EMAIL_VERIFIED("user.email_verified", Level.INFO),

    /** A user asked to change their email address; a confirmation link went to the new one. */
    EMAIL_CHANGE_REQUESTED("user.email_change_requested", Level.INFO),

    /** A user opened the link sent to their new address, which replaced the old one. */
    EMAIL_CHANGED("user.email_changed", Level.WARN),

    /** Correct credentials; a session was started. */
    LOGIN_SUCCEEDED("auth.login_succeeded", Level.INFO),

    /** Wrong username, email or password. */
    LOGIN_FAILED("auth.login_failed", Level.WARN),

    /** A login was rejected because the IP or account is locked after too many failures. */
    LOGIN_BLOCKED("auth.login_blocked", Level.WARN),

    /** Correct credentials, but the email address is not verified yet. */
    LOGIN_UNVERIFIED("auth.login_unverified", Level.WARN),

    /** Correct credentials, but an administrator suspended the account. */
    LOGIN_SUSPENDED("auth.login_suspended", Level.WARN),

    /** A session was ended by the user. */
    LOGOUT("auth.logout", Level.INFO),

    /** An already used refresh token was presented again: likely stolen. Its session was revoked. */
    REFRESH_TOKEN_REUSED("auth.refresh_token_reused", Level.WARN),

    /** All sessions of a user were revoked, e.g. after a password change. */
    SESSIONS_REVOKED("auth.sessions_revoked", Level.INFO),

    /** A refresh was refused because the session reached its absolute lifetime ({@code app.jwt.max-session-ttl}). */
    SESSION_EXPIRED_ABSOLUTE("auth.session_expired_absolute", Level.INFO),

    /** A user ended one of their sessions ({@code DELETE /api/v1/users/me/sessions/{id}}). */
    SESSION_REVOKED("auth.session_revoked", Level.INFO),

    /** A user ended all their other sessions ({@code DELETE /api/v1/users/me/sessions}; details: sessions). */
    OTHER_SESSIONS_REVOKED("auth.other_sessions_revoked", Level.INFO),

    /** A user changed their own password. */
    PASSWORD_CHANGED("user.password_changed", Level.INFO),

    /** A password reset email was requested for an existing account. */
    PASSWORD_RESET_REQUESTED("user.password_reset_requested", Level.INFO),

    /** A password was set with a reset link. */
    PASSWORD_RESET_COMPLETED("user.password_reset_completed", Level.INFO),

    /** The owner account was created at startup from {@code app.admin.*} (details: username). */
    OWNER_BOOTSTRAPPED("admin.owner_bootstrapped", Level.WARN),

    /** An administrator changed a user's username, email or password. */
    USER_UPDATED_BY_ADMIN("admin.user_updated", Level.INFO),

    /** An administrator changed a user's role. */
    ROLE_CHANGED("admin.role_changed", Level.WARN),

    /** An administrator deleted a user. */
    USER_DELETED_BY_ADMIN("admin.user_deleted", Level.WARN),

    /** An administrator suspended a user; their sessions ended. */
    USER_SUSPENDED("admin.user_suspended", Level.WARN),

    /** An administrator lifted a user's suspension. */
    USER_UNSUSPENDED("admin.user_unsuspended", Level.INFO),

    /** A user deleted their own account. */
    ACCOUNT_DELETED("user.account_deleted", Level.INFO),

    /** A user downloaded an export of their personal data. */
    DATA_EXPORTED("user.data_exported", Level.INFO),

    /** Two-factor authentication was turned on. */
    MFA_ENABLED("user.mfa_enabled", Level.INFO),

    /** Two-factor authentication was turned off. */
    MFA_DISABLED("user.mfa_disabled", Level.WARN),

    /** The recovery codes were replaced with new ones; the old ones stopped working. */
    RECOVERY_CODES_REGENERATED("user.recovery_codes_regenerated", Level.INFO),

    /** A wrong second-factor code was entered at login. */
    MFA_FAILED("auth.mfa_failed", Level.WARN),

    /** A recovery code was used instead of the authenticator. */
    RECOVERY_CODE_USED("auth.recovery_code_used", Level.WARN),

    /** An external provider account was linked to a user. */
    SOCIAL_ACCOUNT_LINKED("auth.social_account_linked", Level.INFO),

    /** A user unlinked an external provider account, which can no longer sign in to theirs. */
    SOCIAL_ACCOUNT_UNLINKED("auth.social_account_unlinked", Level.INFO),

    /** A passkey was added, which can now sign in (details: passkeyId). */
    PASSKEY_ADDED("user.passkey_added", Level.INFO),

    /** A passkey was removed and can no longer sign in (details: passkeyId). */
    PASSKEY_REMOVED("user.passkey_removed", Level.INFO),

    /** An optional email category was turned on or off (details: category, enabled, source). */
    EMAIL_PREFERENCES_CHANGED("user.email_preferences_changed", Level.INFO),

    /** The owner emailed an announcement to many users (details: broadcastId, category, queued, suppressed). */
    BROADCAST_SENT("mail.broadcast_sent", Level.INFO),

    /** A personal access token was created (details: tokenId, scope). */
    ACCESS_TOKEN_CREATED("auth.access_token_created", Level.INFO),

    /** The user revoked one of their access tokens (details: tokenId). */
    ACCESS_TOKEN_REVOKED("auth.access_token_revoked", Level.INFO),

    /** Every access token of the user was deleted because their sessions ended (details: accessTokens). */
    ACCESS_TOKENS_REVOKED("auth.access_tokens_revoked", Level.INFO),

    /** A webhook endpoint was registered (details: endpointId, events). */
    WEBHOOK_CREATED("webhook.created", Level.INFO),

    /** A webhook endpoint was changed by its owner (details: endpointId). */
    WEBHOOK_UPDATED("webhook.updated", Level.INFO),

    /** A webhook endpoint was deleted (details: endpointId). */
    WEBHOOK_DELETED("webhook.deleted", Level.INFO),

    /** A webhook signing secret was replaced (details: endpointId). */
    WEBHOOK_SECRET_ROTATED("webhook.secret_rotated", Level.INFO),

    /** The application turned a webhook endpoint off: 410 Gone or repeated failures (details: endpointId, reason). */
    WEBHOOK_DISABLED("webhook.disabled", Level.WARN),

    /** A user uploaded a file (details: fileId, contentType, size). */
    FILE_UPLOADED("file.uploaded", Level.INFO),

    /** A user deleted one of their files (details: fileId). */
    FILE_DELETED("file.deleted", Level.INFO);

    private final String action;

    private final Level level;

    /**
     * Creates an event type.
     *
     * @param action name used in logs and metrics
     * @param level  log level
     */
    AuditEvent(String action, Level level) {
        this.action = action;
        this.level = level;
    }

    /**
     * Returns the event name used in logs and metrics.
     *
     * @return the action, e.g. {@code auth.login_failed}
     */
    public String action() {
        return action;
    }

    /**
     * Returns the log level of the event.
     *
     * @return {@code WARN} for events worth alerting on, {@code INFO} otherwise
     */
    public Level level() {
        return level;
    }
}
