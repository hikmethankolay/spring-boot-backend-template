---
title: Security
description: Tokens and sessions, revocation, account flows, lockout, rate limiting, headers and the audit log.
---

Every request passes the same checks, in this order. Each rejection is an RFC 9457 problem detail (see
[Errors](../api/#errors)).

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/request-pipeline-light.svg" width="720" height="944" alt="A request passes RateLimitFilter (429) and CookieCsrfFilter (403); public paths then go straight to the controller, others need a valid, unrevoked JWT or a pat_ personal access token (401) and the required role or token scope (403); IdempotencyFilter then replays the stored response for a repeated Idempotency-Key or refuses it (409, 422); every rejection and exception becomes an RFC 9457 problem detail." />
  <img class="light:sl-hidden" src="../../diagrams/request-pipeline-dark.svg" width="720" height="944" alt="A request passes RateLimitFilter (429) and CookieCsrfFilter (403); public paths then go straight to the controller, others need a valid, unrevoked JWT or a pat_ personal access token (401) and the required role or token scope (403); IdempotencyFilter then replays the stored response for a repeated Idempotency-Key or refuses it (409, 422); every rejection and exception becomes an RFC 9457 problem detail." />
</figure>

## Tokens and sessions

Authentication is stateless, using JWTs and Spring Security's OAuth2 resource server, plus a refresh token per session.
Scripts and integrations use [personal access tokens](#personal-access-tokens) instead.

- `POST /api/v1/auth/login` accepts a username or an email address and returns two tokens, in the body
  (`{"accessToken", "tokenType", "expiresIn", "refreshToken"}`) and as HttpOnly `SameSite=Strict` cookies.
- The **access token** is a JWT signed with `JWT_SECRET` (HS256, the default) or `JWT_PRIVATE_KEY` (RS256, see
  [Signing keys](#signing-keys)) with the header `typ: at+jwt` (RFC 9068). It carries `iss`, `aud` (`JWT_AUDIENCE`), `sub`, `roles`, `username`, the session id `sid` and a unique `jti`, and expires after `JWT_ACCESS_TOKEN_TTL` (15 minutes). A token without `typ: at+jwt`, or for another audience, is rejected (RFC 8725), so a JWT issued for something else (a sign-up link, another service) cannot be used as an access token. Services that verify these tokens with the published keys must accept `typ: at+jwt`. Send it as `Authorization: Bearer …` or as the
  `auth_token` cookie.
- The **refresh token** is an opaque 256-bit random value; only its SHA-256 hash is stored (table `refresh_tokens`).
  Exchange it at `POST /api/v1/auth/refresh` (body `{"refreshToken": "…"}`, or the `refresh_token` cookie, which the
  browser only sends to `/api/v1/auth`) for a new access token **and** a new refresh token.
- A session ends after `JWT_REFRESH_TOKEN_TTL` (1 day) without a refresh, or `JWT_REMEMBER_ME_TTL` (30 days) when
  logging in with `"rememberMe": true`. Remember-me sessions get persistent cookies; others get session cookies.
- However often it is refreshed, a session also ends `JWT_MAX_SESSION_TTL` (7 days) after the login, or
  `JWT_REMEMBER_ME_MAX_SESSION_TTL` (90 days) for remember-me sessions. Refresh tokens never outlive that point; a
  refresh after it is refused like any invalid token, the session is deleted and `auth.session_expired_absolute` is
  audited.
- Public endpoints, including `/refresh`, have their own filter chain without token processing, so an expired or stale
  access token can never block login or refresh.
- Everything else requires a valid access token. Role checks use `@PreAuthorize("hasRole('ADMIN')")`.
- CORS exposes every response header the API documents (`ETag`, `X-Trace-Id`, `RateLimit-*`, `Retry-After`,
  `Location`, `Content-Disposition`, `Idempotent-Replayed`) to the origins in `CORS_ALLOWED_ORIGINS`, and lets them
  send `Authorization`, `Content-Type`, `Idempotency-Key`, `If-Match`, `If-None-Match` and `X-Requested-With`.
- The cookies are `HttpOnly` and `SameSite=Strict`. With `COOKIE_SECURE=true` (prod) they are named
  `__Host-auth_token` and `__Secure-refresh_token`: browsers then accept them only over HTTPS, and the access cookie
  only for this host, so a sibling subdomain cannot set or shadow it.
- `SameSite` does not stop sibling subdomains, which count as the same site, so a state-changing request
  authenticated by cookie (not by an `Authorization` header) must also carry `X-Requested-With: XMLHttpRequest` or
  come from an `Origin` in `CORS_ALLOWED_ORIGINS` (or the API's own). Otherwise it is refused with
  `403 cross-site-request` (OWASP CSRF Prevention). Browsers send `Origin` on every `POST`, `PUT`, `PATCH` and
  `DELETE`, so frontends on an allowed origin need nothing extra. Spring's CSRF tokens stay off: the API is stateless.

A client keeps calling the API with the access token, and when it gets `401`, calls `/refresh` once and retries.

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/auth-sequence-light.svg" width="720" height="628" alt="The client posts its credentials to /auth/login; with two-factor authentication on, the API stores a challenge in Redis and answers 202 with an mfaToken, which the client sends with a code to /login/mfa; the API saves a refresh-token hash and returns an access JWT and a refresh token; when the access token expires, /auth/refresh marks the old refresh token used and returns a new pair." />
  <img class="light:sl-hidden" src="../../diagrams/auth-sequence-dark.svg" width="720" height="628" alt="The client posts its credentials to /auth/login; with two-factor authentication on, the API stores a challenge in Redis and answers 202 with an mfaToken, which the client sends with a code to /login/mfa; the API saves a refresh-token hash and returns an access JWT and a refresh token; when the access token expires, /auth/refresh marks the old refresh token used and returns a new pair." />
</figure>

How long a session lasts without and with refreshing:

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/session-lifetime-light.svg" width="720" height="364" alt="Session timeline: a session that stops refreshing ends one day after its last refresh, while one that keeps refreshing is still cut off seven days after login; remember-me uses 30 and 90 days." />
  <img class="light:sl-hidden" src="../../diagrams/session-lifetime-dark.svg" width="720" height="364" alt="Session timeline: a session that stops refreshing ends one day after its last refresh, while one that keeps refreshing is still cut off seven days after login; remember-me uses 30 and 90 days." />
</figure>

### Listing and ending sessions

`GET /api/v1/users/me/sessions` lists the caller's active sessions, newest first: when each started and was last
refreshed, when it expires, and the `User-Agent` and IP of its login or last refresh, so users can recognise their
devices. `current` marks the session making the request. `DELETE /api/v1/users/me/sessions/{id}` ends one: its refresh
tokens are deleted and its access tokens are rejected through Redis (by their `sid`), so that device is logged out at
once. Ending the current session works like logging out. Another user's session id answers `404`, like an unknown one.
`DELETE /api/v1/users/me/sessions` ends every session except the one making the request, the same way (audited as
`auth.other_sessions_revoked` with the number of sessions ended).

The client IP is `request.getRemoteAddr()`: behind a proxy, set `FORWARD_HEADERS_STRATEGY` (see
[Rate limiting](#rate-limiting)), or every session shows the proxy's address.

### Personal access tokens

Scripts, CLIs, cron jobs and integrations cannot log in interactively or refresh a 15-minute JWT. They use a personal
access token instead: a long-lived API key a user creates for one purpose and revokes when done
([ADR 10](../../adr/0010-personal-access-tokens/)).

```bash
# Create one (needs a signed-in session and the password); the token is shown only in this response.
curl -s -X POST localhost:8080/api/v1/users/me/access-tokens -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"name":"backup script","scope":"READ","expiresInDays":90,"currentPassword":"..."}'
# {"token":"pat_…","details":{"id":7,"name":"backup script","scope":"READ",...}}

# Use it like any bearer token.
curl -s localhost:8080/api/v1/notes -H "Authorization: Bearer pat_…"
```

- **Format and storage.** `pat_` plus 43 random characters (256 bits). Only its SHA-256 is stored, like refresh
  tokens; the prefix lets secret scanners spot a leaked one.
- **What it acts as.** The token's user with their *current* role, read from the database on every request, capped by
  `ACCESS_TOKENS_MAX_ROLE` (default `USER`), so administrator and owner endpoints stay with interactive logins unless
  the deployment raises the cap. Creating a token needs the password and, when two-factor authentication is on, a
  code from the app; turning two-factor authentication on revokes every token. A
  `READ` token may only send `GET`, `HEAD` and `OPTIONS`; `ACCESS_TOKENS_ALLOW_WRITE=false` makes every token
  read-only.
- **What it can never do.** Account self-service under `/api/v1/users/me/**` (password, two-factor, sessions, linked
  accounts, email preferences, data export and the tokens themselves) answers `403` to a token: a leaked token cannot
  take the account over or mint more tokens. Only `GET /api/v1/users/me` is open, so a script can tell whose token it
  holds. The same applies to the token's own account by id (`/api/v1/users/{its id}/**`, such as its security
  events): only `GET /api/v1/users/{its id}` is open, while an administrator's token still reaches other accounts.
- **Lifetime.** Every token expires (`expiresInDays`, at most `ACCESS_TOKENS_MAX_LIFETIME`, 365 days), and a user
  holds at most `ACCESS_TOKENS_MAX_PER_USER` (20). `ACCESS_TOKENS_ENABLED=false` refuses them all. Revoking one with
  `DELETE /api/v1/users/me/access-tokens/{id}` takes effect on the next request. Everything that ends a user's
  sessions (password change or reset, role change, suspension, deletion) deletes all their tokens too.
- **Oversight.** Creating a token needs the password (wrong ones count towards the [login lockout](#brute-force-protection)),
  emails the user a security alert and is audited (`auth.access_token_created`, `auth.access_token_revoked`,
  `auth.access_tokens_revoked`). `last_used_at` is updated at most once a minute; the data export lists the tokens
  without their values.

Under the hood `SecurityConfig.jwtDecoder` is wrapped by `AccessTokenDecoder`: a `pat_` bearer value is looked up in
`access_tokens` and turned into a `Jwt` with the same `sub` and `roles` claims as a login, so controllers keep reading
the caller with `@AuthenticationPrincipal Jwt` whichever credential was sent. `AccessTokenPolicy` adds the path and
scope rules above to the authenticated filter chain.

## Signing keys

`JWT_ALGORITHM` picks how access tokens are signed:

| | `HS256` (default) | `RS256` |
|---|---|---|
| Key | `JWT_SECRET`, a shared secret | `JWT_PRIVATE_KEY`, an RSA private key (PEM, 2048 bits or more) |
| Who can verify tokens | only this application | anyone with the public key from `GET /.well-known/jwks.json` |
| Who can sign tokens | anyone holding the secret | only this application |
| Use when | one service issues and checks the tokens | other services must check tokens without being able to mint them |

A second service with `RS256` needs only the JWK Set URL:

```java
JwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri("https://api.example.com/.well-known/jwks.json").build();
```

Generate a key with `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072`. With `HS256` the JWK Set is
empty: a shared secret is never published.

### Key rotation

Both settings take a comma-separated list. The **first** key signs new tokens; **every** key verifies them. Each token
names its key in the `kid` header (the key's RFC 7638 thumbprint). To rotate without logging anyone out:

1. Deploy with the new key first and the old one second: `JWT_SECRET=<new>,<old>`.
2. After one `JWT_ACCESS_TOKEN_TTL` (15 minutes), every token signed with the old key has expired. Deploy with
   `JWT_SECRET=<new>` alone.

`JWT_PRIVATE_KEY` works the same way, and both public keys appear in the JWK Set during the overlap. Refresh tokens
are random values stored as hashes, not signed, so they are not affected. If a key leaked, skip the overlap: deploy
the new key alone, which ends every access token at once (refresh tokens keep working).

## Roles

| Role | Can |
|------|-----|
| `USER` | Manage their own account (`/api/v1/users/me`) |
| `ADMIN` | Everything a user can, plus list, read, update, suspend and delete **regular users** |
| `OWNER` | Everything an admin can, plus change roles and update, suspend or delete administrators |

The owner is the account `AdminBootstrap` creates from `ADMIN_USERNAME` / `ADMIN_EMAIL` / `ADMIN_PASSWORD`, which must
follow the registration rules (otherwise the application does not start); there is at most one (a partial unique
index enforces it). `OWNER` implies `ADMIN`, which implies `USER` (a `RoleHierarchy` bean), so `hasRole('ADMIN')`
lets the owner through. The owner-only rules live in `UserService`, which reads the caller's
role from the database, so they apply even while an older access token still carries a previous role.

- **Only the owner** changes roles (`PATCH /api/v1/users/{id}` with `role`) and updates or deletes administrators.
  Anyone else gets `403` with `urn:problem:owner-required`.
- **Sensitive changes are confirmed with a password**: a role change needs the owner's `currentPassword` in the
  same body, and deleting an administrator needs a `{"password": "…"}` body, like `DELETE /api/v1/users/me`. A missing
  or wrong password is `400` with `urn:problem:wrong-password`, so a stolen access token alone cannot hand out
  admin rights or remove administrators.
- **Nobody removes the owner through the API**: the owner cannot be demoted, suspended or deleted, not even by
  themselves, and `OWNER` cannot be assigned (`409`, `urn:problem:owner-protected`). Transferring ownership is a
  database operation.

### Suspending a user

`PUT /api/v1/users/{id}/suspension` blocks an account without deleting it; `DELETE` on the same path lifts it. Both
return the user, whose `suspendedAt` is set while it is suspended. Suspending ends every session at once (like a
password change) and refuses the user's logins, by password, second factor or GitHub/Google, with `403` and
`urn:problem:account-suspended`. That answer comes only after a correct password, so it does not tell anyone else
that the account exists. The data stays, so a suspension can be undone, unlike `DELETE /api/v1/users/{id}`.
Administrators suspend regular users and the owner also administrators; nobody suspends the owner or their own
account. Each change is audited (`admin.user_suspended`, `admin.user_unsuspended`), as is each refused login
(`auth.login_suspended`).

Migration `V5__owner_role.sql` turns the oldest administrator of an existing installation, the one `AdminBootstrap`
created, into the owner.

### Rotation and reuse detection

Each refresh token can be exchanged **once**. Every token issued from one login belongs to the same family (the
session). If an already exchanged token is presented again, someone has copied it: the whole session is revoked,
including its access tokens, both parties must log in again, and an `auth.refresh_token_reused` audit event is written. Exchanged
tokens are kept until they expire, so replaying any of them, not only the latest, is caught.

Two requests refreshing the same token at the same time (for example two browser tabs, or a client that retries a
refresh whose answer it did not receive) look the same as reuse and end the session. This is deliberate: a grace
window in which the old token still works would also let a thief who replays it quickly go unnoticed. Clients must
serialise refreshes: let one tab refresh and share the result, for example with a `BroadcastChannel` or a lock, and
do not retry a refresh automatically with the same token.

## Revocation

| Event | Effect |
|-------|--------|
| Logout | The session of the presented access token and of the refresh token ends: its refresh tokens are deleted and its `sid` is denylisted, so older access tokens of that session stop working too |
| Ending a session (`DELETE /api/v1/users/me/sessions/{id}`), or all others (`DELETE /api/v1/users/me/sessions`), reused refresh token | The session's refresh tokens are deleted and its `sid` is denylisted |
| Password change, password reset | Every session of the user ends: refresh tokens are deleted and all access tokens issued so far are rejected |
| Admin changes a user's password, or the owner changes a role | Same, so a demoted administrator loses access immediately |
| User suspended | Same; logins are refused until the suspension is lifted |
| User deleted (by an admin, the owner or themselves) | Same; the refresh tokens are deleted with the user |

Access-token revocation lives in Redis: denylisted session ids and per-user cut-off times are kept only until the
affected tokens would have expired, and the JWT decoder checks both in one round trip on every request, on every
instance. After a password change the client must log in again.

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/session-invalidation-light.svg" width="720" height="700" alt="A password change or reset, a role change, a suspension or deleting the account raises the user's session version and, in the same transaction, deletes the refresh tokens, personal access tokens and pending reset and email-change links; after the commit a cut-off in Redis rejects older access JWTs with 401, and a refresh token or personal access token gets 401." />
  <img class="light:sl-hidden" src="../../diagrams/session-invalidation-dark.svg" width="720" height="700" alt="A password change or reset, a role change, a suspension or deleting the account raises the user's session version and, in the same transaction, deletes the refresh tokens, personal access tokens and pending reset and email-change links; after the commit a cut-off in Redis rejects older access JWTs with 401, and a refresh token or personal access token gets 401." />
</figure>

## Passwords

New passwords follow NIST SP 800-63B-4:

- **Length, no composition rules.** 15 to 128 characters, counted as Unicode code points; 8 are enough for a user
  with two-factor authentication. A shorter one is refused with `urn:problem:password-too-short`.
  Two-factor authentication cannot be turned off while the password is shorter than 15 characters (also
  `password-too-short`): change the password first, so no account is left with a short password and one factor.
- **Blocklist.** Every new password (registration, change, reset, admin update) is checked, ignoring case, against
  the bundled `breached-passwords.txt`: the 46,000 entries of 8 or more characters from the NCSC top 100,000 list.
  A match is refused with `urn:problem:password-breached`. With `PWNED_CHECK_ENABLED=true` the password is also
  looked up in [Have I Been Pwned](https://haveibeenpwned.com/API/v3#PwnedPasswords): only the first 5 hex digits of
  its SHA-1 are sent, with padding. If the API is unreachable, only the bundled list applies.
- **Hashing.** Argon2id with 19 MiB of memory, 2 iterations and 1 lane (the OWASP minimum) and a random 16-byte salt
  per hash, stored with the algorithm id: `{argon2}$argon2id$...`. Hashes from 3.2.x and earlier
  (`{bcrypt}...`) still work and are rewritten as Argon2id at the user's next successful login. Argon2id costs
  more memory per login than BCrypt: size pods for about 20 MiB per concurrent login.

3.2.x and earlier cannot check `{argon2}` hashes. After a rollback to them, users who registered, changed their
password or logged in on a newer version cannot log in until they reset their password.

## Account flows

| Endpoint | Purpose |
|----------|---------|
| `POST /api/v1/auth/verify-email` | Confirm an address with the token from the email |
| `POST /api/v1/auth/verify-email/resend` | Send a new verification email (`202`) |
| `POST /api/v1/auth/password-reset` | Send a reset email (`202`) |
| `POST /api/v1/auth/password-reset/confirm` | Set a new password with the reset token |
| `DELETE /api/v1/users/me` | Delete the own account; body `{"password": "…"}` |
| `GET /api/v1/users/me/export` | Download everything stored about the user as JSON |

- Tokens are 256-bit random values. Only their SHA-256 hash is stored.
- Tokens are single-use and expire after 24 hours (verification) or 1 hour (reset). Requesting a new one invalidates
  the previous one.
- The `202` endpoints answer the same way for unknown addresses, so they cannot be used to find accounts. They send at
  most one email per account per minute, so nobody can flood an inbox. Their emails are left to the outbox poller
  (`MAIL_OUTBOX_POLL_INTERVAL`, 10 seconds by default) instead of being sent before the response, so a known address
  is not answered measurably later than an unknown one.
- Concurrent requests with the same link cannot both use it: the token row is locked while it is redeemed.
- Sign-up is email-first. `POST /api/v1/auth/register` takes only the address and always answers `202` with no
  body: a new address gets a link to finish the sign-up, an address that already has an account gets a notice
  without a link (and `user.registration_repeated` is audited). Nothing is created or stored, so registration
  cannot be used to find out which addresses are registered.
- The link's page chooses the username and password and calls `POST /api/v1/auth/register/complete`, which
  creates the account with the address already verified (`201`). Whoever opens the link sets the credentials, so
  nobody can prepare an account on someone else's address. The token is a JWT of its own type (`sign-up+jwt`)
  holding the address, signed with the JWT keys and valid for 24 hours. Nothing is stored in the database; Redis
  remembers a used link until it expires, so a link used twice answers `400 invalid-token`. `409 email-taken` means
  the
  address got an account in the meantime (another sign-up link was used, or Redis was down when this one was). A taken
  username answers `409 username-taken` (usernames are public).
- Changing an email (`PATCH /api/v1/users/me`) needs `currentPassword` and is not immediate. The new address is
  kept as `pendingEmail` and gets a link (to the same `/verify-email` page as a verification link); the account keeps
  its old address, for logins and password resets, until the link is opened. Then the new address replaces the old
  one, already verified, the old address is told, and every reset and verification link sent to it stops working. A
  mistyped address therefore never takes over the account's mail, and sending the current address again cancels the
  change. A lost link is sent again by `POST /api/v1/auth/verify-email/resend` with the new address, like a
  verification link. Whatever ends every session (a password change or reset, a role change, a suspension) also
  cancels a pending change and its link, so someone who got hold of the password and asked to move the account to
  their address cannot finish that once the owner has taken it back. An administrator's change (`PATCH /api/v1/users/{id}`) is immediate and marks the new address unverified.
- Changing a password, or an administrator changing the password or role, ends every session and revokes outstanding
  reset links. A login or refresh running at the same moment cannot keep a session alive.
- With `REQUIRE_VERIFIED_EMAIL=true` (the prod default), users whose address an administrator changed and who have not
  confirmed it get `403` at login. Sign-ups are verified when the account is created, and a user's own change takes
  effect only once confirmed, so this applies only after an administrator's change.
- Emails go through an outbox with retries, see [Observability](../observability/#email-outbox).
- Email templates print values with `th:text` and `th:href`, which escape them; `th:utext` and `[(...)]` are
  banned in HTML templates and a test enforces it. See [Email templates](../email-templates/).
- Unsubscribe links carry `v1.<base64url(userId.category)>.<base64url(HMAC-SHA256)>`, keyed by HKDF from
  `MFA_ENCRYPTION_KEY` ([ADR 8](../../adr/0008-unsubscribe/)); after a [rotation](#rotating-mfa_encryption_key) any
  listed key verifies them. They need no login and never expire, so they can only
  turn off an optional category; `GET` changes nothing (mail scanners open links). The endpoints are public paths
  and pass the CSRF filter because mail clients send them without cookies, which is the only case that filter
  checks. Tokens are never logged.
- Security alerts ([ADR 9](../../adr/0009-security-alerts-and-broadcast/)) tell a user about a sign-in from a new
  device and about changes to the password, email address (sent to the old address, without the new one), two-factor
  authentication (including new recovery codes) and linked accounts (linked or unlinked), about a new personal access
  token, and about a webhook endpoint that was turned off. They are queued in the transaction of the change, cannot be
  turned off by
  users, and never contain tokens, codes or new values (`MAIL_SECURITY_ALERTS_ENABLED`,
  `MAIL_NEW_LOGIN_ALERT_ENABLED`).
- A device is recognized by a device cookie set at login (random, stored as its SHA-256, HttpOnly, sent only to
  `/api/v1/auth`), as in OWASP's device cookies; no client fingerprint is collected. A client without it is
  recognized by browser family, operating system and public network (/24 or /64) seen within
  `MAIL_NEW_LOGIN_LOOKBACK`. The network check is skipped for private addresses, which may be a proxy's: behind a
  proxy, set `FORWARD_HEADERS_STRATEGY` so the alert shows the client's address.
- Broadcasts are for the owner only, need their password, go out in an optional category with a fixed template and
  a plain-text body, and are limited to one at a time; there is no endpoint that emails an address of the caller's
  choosing. The endpoints are rate limited to 30 requests an hour per IP.

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/sign-up-light.svg" width="720" height="684" alt="POST /auth/register claims a Redis cooldown, looks up the address and emails either an already-registered notice or a sign-up link, answering 202 either way; the link's page posts to /register/complete, which checks the link is unused, inserts a verified user, marks the link used and answers 201." />
  <img class="light:sl-hidden" src="../../diagrams/sign-up-dark.svg" width="720" height="684" alt="POST /auth/register claims a Redis cooldown, looks up the address and emails either an already-registered notice or a sign-up link, answering 202 either way; the link's page posts to /register/complete, which checks the link is unused, inserts a verified user, marks the link used and answers 201." />
</figure>

## Two-factor authentication

Users can protect their account with an authenticator app (TOTP, RFC 6238: Google Authenticator, 1Password, Aegis…).

| Endpoint | Purpose |
|----------|---------|
| `POST /api/v1/users/me/mfa/totp` | New secret and its `otpauth://` URI; show the URI as a QR code |
| `POST /api/v1/users/me/mfa/totp/confirm` | Password and the first code from the app: turns 2FA on and returns ten recovery codes, once. Ends the user's other sessions and revokes their personal access tokens, which were made with the password alone |
| `POST /api/v1/users/me/mfa/totp/recovery-codes` | Replaces every recovery code with ten new ones, returned once; needs the password **and** a code from the app (not a recovery code) |
| `DELETE /api/v1/users/me/mfa/totp` | Turns 2FA off; needs the password **and** a code or recovery code |

Wrong codes on these routes count against the same per-account limit as `/login/mfa` (`LOGIN_MFA_MAX_ATTEMPTS`), so
guessing cannot move from a locked login step to them.
| `POST /api/v1/auth/login/mfa` | Second login step: `{"mfaToken": "…", "code": "123456"}` |

Once it is on, a correct password (or GitHub/Google login) answers `202` with an `mfaToken` instead of tokens; the
client sends it with a code to `/login/mfa` within `MFA_CHALLENGE_TTL` (5 minutes) and gets the usual token response.

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/totp-states-light.svg" width="720" height="496" alt="Two-factor states: POST /totp moves Off to Pending, where it can be repeated for a new secret; POST /confirm with password and code turns it on and returns 10 recovery codes; DELETE /totp with password and code turns it back off." />
  <img class="light:sl-hidden" src="../../diagrams/totp-states-dark.svg" width="720" height="496" alt="Two-factor states: POST /totp moves Off to Pending, where it can be repeated for a new secret; POST /confirm with password and code turns it on and returns 10 recovery codes; DELETE /totp with password and code turns it back off." />
</figure>

- Secrets are encrypted with AES-256-GCM under a key derived from `MFA_ENCRYPTION_KEY` with HKDF-SHA256 (RFC 5869),
  bound to the user id, so a database dump alone does not reveal them. Stored values carry a version prefix (`v1:`),
  so a later key or scheme can coexist with this one; values from before 4.0 (no prefix, key = SHA-256 of the
  setting) still decrypt. Keep the key out of database backups. Rotate it as below; replacing it outright breaks
  every enrolled authenticator (the affected users log in with a recovery code and enroll again) and every unsubscribe
  link already sent.
- A code is accepted within one 30-second step of the server clock, and only once: the step of the last accepted code
  is stored. Recovery codes are stored as SHA-256 hashes and work once.
- Wrong codes count as failed logins of the IP and the account ([brute-force protection](#brute-force-protection)),
  and a correct password does not reset the account counter while the second factor is pending, so codes cannot be
  guessed by logging in again and again.
- The MFA token lives in Redis; without Redis, users with 2FA cannot log in (`503`), as with the failed-login counters.

### Rotating MFA_ENCRYPTION_KEY

Like `JWT_SECRET`, `MFA_ENCRYPTION_KEY` takes a comma-separated list: the **first** key encrypts new two-factor secrets
and signs new unsubscribe links, **every** key decrypts and verifies. The stored values carry no key id; AES-GCM's tag
tells which key fits. A single key, as before, is a list of one, and existing values keep working.

1. Generate a key (`openssl rand -base64 48`) and deploy it first, the old one second:
   `MFA_ENCRYPTION_KEY=<new>,<old>`.
2. Each time a user signs in with their authenticator, their secret is encrypted again with the new key. Users who
   do not sign in keep a secret under the old key, which keeps working while that key is listed.
3. Keep the old key in the list: unsubscribe links never expire, and those in emails sent before the rotation are
   signed with it. Drop it only when you accept that those links stop working and that users who have not signed
   in since must use a recovery code and enroll again.

If the key leaked but the database did not, rotate as above and drop the old key once enough users have signed in:
the key alone reveals no secret, it only lets someone forge unsubscribe links. If the database leaked as well, the
two-factor secrets are exposed whatever the key: ask the users to turn two-factor authentication off and on again,
which creates a new secret.
- Nobody can turn off another user's 2FA. A user who lost both the app and the recovery codes needs an administrator
  to act in the database; decide and document that procedure.

## Passkeys

Users can add passkeys (WebAuthn) and sign in with a fingerprint, face or PIN instead of a password and code. They
cannot be phished: the browser signs only for the site the passkey was made for
([ADR 19](../../adr/0019-passkeys/)).

| Step | Request | Then, in the browser |
|------|---------|----------------------|
| Add: options | `POST /api/v1/users/me/passkeys/options` with `{"currentPassword": "…"}`, plus `code` when 2FA is on | `navigator.credentials.create()` |
| Add: store | `POST /api/v1/users/me/passkeys` with `{"name": "Laptop", "credential": …}` | |
| Log in: options | `POST /api/v1/auth/login/passkey/options`, no body | `navigator.credentials.get()` |
| Log in: finish | `POST /api/v1/auth/login/passkey` with `{"credential": …, "rememberMe": false}` | |

- A passkey must check its user, so it counts as both factors: no authenticator code is asked for. That is why adding
  one needs both when two-factor authentication is on.
- Accepted origins are `CORS_ALLOWED_ORIGINS`. The domain is the host of `MAIL_LINK_BASE_URL`, or `PASSKEY_RP_ID`:
  the frontend's host or a parent domain of it. **Changing it makes every existing passkey unusable.** Browsers need
  HTTPS (or `localhost`) and refuse IP addresses.
- Each set of options works once, for 5 minutes, and lives in Redis; without Redis passkeys answer `503`.
- A signature counter that does not grow is refused, the sign of a copied security key. Synced passkeys keep none.
- Adding and removing one is emailed to the user and audited. Removing one needs the password.
- A password change ends the sessions but **keeps the passkeys**. A user who thinks someone else had access should
  also check the list.
- `passkeys` holds public keys only: a database dump cannot sign in.

## Login with GitHub and Google

Set `GITHUB_CLIENT_ID`/`GITHUB_CLIENT_SECRET` and/or `GOOGLE_CLIENT_ID`/`GOOGLE_CLIENT_SECRET`, and register
`OAUTH2_REDIRECT_URI` (a page of your frontend) as the callback URL at the provider. The API stays stateless: the
frontend runs the redirect and hands the code to the API.

1. `GET /api/v1/auth/oauth2/providers` lists the configured providers with an `authorizationUri`.
2. The frontend adds a random `state` and a PKCE `code_challenge` (`S256`), keeps `state` and the `code_verifier` in
   `sessionStorage`, and sends the user there.
3. The provider redirects to `OAUTH2_REDIRECT_URI?code=…&state=…`. The frontend checks `state`, then calls
   `POST /api/v1/auth/oauth2/{provider}` with `{"code": "…", "codeVerifier": "…"}`. The verifier is required
   (RFC 9700): a request without one gets `400` and the code is never sent to the provider.
4. The API exchanges the code (with the client secret, which never leaves the server), reads the profile and answers
   like `/login`: `200` with tokens and cookies, or `202` when the user has 2FA.

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/social-login-light.svg" width="720" height="612" alt="The frontend gets the providers' authorization URIs, keeps state and a PKCE code_verifier and redirects to GitHub or Google; back on its redirect page it checks state and posts the code and verifier to the API, which exchanges them with the client secret, links or creates the user and answers 200 with tokens or 202 with an mfaToken." />
  <img class="light:sl-hidden" src="../../diagrams/social-login-dark.svg" width="720" height="612" alt="The frontend gets the providers' authorization URIs, keeps state and a PKCE code_verifier and redirects to GitHub or Google; back on its redirect page it checks state and posts the code and verifier to the API, which exchanges them with the client secret, links or creates the user and answers 200 with tokens or 202 with an mfaToken." />
</figure>

```ts
// Step 2, in the browser
const verifier = base64url(crypto.getRandomValues(new Uint8Array(32)));
const challenge = base64url(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier))));
const state = base64url(crypto.getRandomValues(new Uint8Array(16)));
sessionStorage.setItem("oauth", JSON.stringify({ state, verifier }));
location.href = `${authorizationUri}&state=${state}&code_challenge=${challenge}&code_challenge_method=S256`;
// base64url(bytes) = btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "")
```

Who logs in:

- A provider account used before logs in as the user it is linked to, matched by the provider's user id, not the email.
- Otherwise the provider must report a **verified** email (`403 social-email-unverified` if not). A user with that
  email who has verified it here gets the provider account linked. A user who has not verified it gets nothing linked
  (`409 social-account-conflict`): whoever registered the address may not own it.
- Otherwise a new `USER` is created with the email marked verified and a random password; it can set a password
  through the password reset, which it needs to delete the account, change its email or turn on 2FA.

`GET /api/v1/users/me/social-accounts` lists the linked accounts (`id`, `provider`, `linkedAt`; never the provider's
user id). `DELETE /api/v1/users/me/social-accounts/{id}` with `{"currentPassword": "…"}` unlinks one, audited as
`auth.social_account_unlinked` and reported by a security alert. Wrong passwords count as failed logins. Requiring the
password means the account always keeps a way to sign in, so there is no "last login method" check: a user created
by a social login sets a password through the reset first. Signing in with an unlinked provider account later works
like a first social login (linked again if its verified email is the account's, otherwise a new account).

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/social-account-resolution-light.svg" width="712" height="728" alt="A provider account linked before logs in as its user; otherwise an unverified provider email gets 403, an email whose local account is unverified gets 409, an email with a verified account is linked to it, and an unknown email creates a new user; then the login proceeds." />
  <img class="light:sl-hidden" src="../../diagrams/social-account-resolution-dark.svg" width="712" height="728" alt="A provider account linked before logs in as its user; otherwise an unverified provider email gets 403, an email whose local account is unverified gets 409, an email with a verified account is linked to it, and an unknown email creates a new user; then the login proceeds." />
</figure>

## Personal data (GDPR / KVKK)

`DELETE /api/v1/users/me` implements the right to erasure: it needs the current password (a stolen token alone is not
enough), deletes the user and everything that references it with `ON DELETE CASCADE`, and ends its sessions. The owner
cannot delete their own account (`409 owner-protected`).

`GET /api/v1/users/me/export` implements the rights of access and portability. It returns the profile plus one section
per `PersonalDataProvider` bean, as a `personal-data.json` attachment; the template contributes the active sessions
(with their `User-Agent` and IP), the linked GitHub and Google accounts, and the sample notes. A session's `User-Agent`
and IP are deleted with the session: at logout, when it is ended, or when it expires.
When you add a feature that stores user data, implement `PersonalDataProvider` and reference `users(id)` with
`ON DELETE CASCADE`, see [Using the template](../new-project/).

Audit events outlive the account: the `audit_events` rows of a deleted user keep its user id, client IP and `details`
(for example `identifierHash`, the login method or a session id), and administrators can still read them, until
`AUDIT_RETENTION` removes them (365 days by default, at least 90). The `audit` log lines in your log storage keep
them as long as you store the logs. That is personal data: check that your legal basis covers keeping it after an
erasure request, state the period in your privacy policy, and lower `AUDIT_RETENTION` if a year is more than you need.

## Brute-force protection

Failed logins are counted per client IP and per account in Redis. An IP is blocked after `LOGIN_MAX_ATTEMPTS`
failures (default 10), an account after `LOGIN_ACCOUNT_MAX_ATTEMPTS` (default 100). While either is blocked, the login
is rejected with `429` and `Retry-After`, even with the right password, until `LOGIN_LOCK_DURATION` has passed without
new failures. A successful login clears the account counter; the IP keeps its earlier failures and only the successful
attempt itself is not counted. Wrong two-factor codes at login
also count against a separate per-account limit, `LOGIN_MFA_MAX_ATTEMPTS` (default 10): whoever reaches that step
already has the password, and a six-digit code needs far fewer guesses than the account limit would allow.

Each attempt is counted before the password is checked, so concurrent requests cannot all pass a stale count, and a
successful one takes its attempt back. So at most `LOGIN_MAX_ATTEMPTS` logins from one IP can be in progress at once.
Only wrong passwords and codes stay counted: an attempt that ends in a server error (for example, no free database
connection) is given back and answered `500`, so an outage does not leave clients locked out after it is over.

Wherever a signed-in user confirms an action with the current password, a wrong password counts as a failed login of
the IP and the account, the same way: changing the password or the email, deleting the account, turning two-factor
authentication on or off, and, for the owner, changing a role, deleting an administrator or sending a broadcast.
Otherwise a stolen access token could guess the password there without the lockout and then take the account over.
These endpoints answer `429` while the IP or account is blocked and `503` when Redis is down, like the login.

An IPv6 client counts as its whole `/64` network, here and in the rate limit below: one host usually gets a `/64`
and could otherwise use a new address for every attempt.

The account limit is the higher one so that a single client cannot lock a real user out by typing wrong passwords for
their username: its IP is blocked long before the account. Locking an account takes failures from at least
`LOGIN_ACCOUNT_MAX_ATTEMPTS / LOGIN_MAX_ATTEMPTS` IPs within the lock duration, and the account limit still caps
distributed guessing against one account. Lower `LOGIN_ACCOUNT_MAX_ATTEMPTS` if you prefer stricter protection over
availability for targeted users.

The other side of this trade-off is the one every per-account lockout has: with the defaults, an attacker with about
10 IPs (100 / 10) who knows a username can lock its user out for `LOGIN_LOCK_DURATION` (1 hour) after the last
failure, and do it again afterwards. Raising `LOGIN_ACCOUNT_MAX_ATTEMPTS` or shortening `LOGIN_LOCK_DURATION` makes
that harder and allows more guesses; blocking the sources at the ingress ends it (see the
[LoginFailureSpike runbook](../runbooks/#loginfailurespike)).

## Rate limiting

Every client IP gets `RATE_LIMIT_PER_MINUTE` requests per sliding minute across all instances, so no burst of twice
the limit is possible around the turn of a minute. Responses carry
`RateLimit-Limit`, `RateLimit-Remaining` and `RateLimit-Reset`. Over the limit, the API answers `429` with
`Retry-After`. Actuator is exempt.

The endpoints attackers hammer have stricter limits per IP (`app.rate-limit.routes`), counted on top of the global
one; the headers then describe whichever limit is closest to running out:

| Path | Limit |
|------|-------|
| `/api/v1/auth/register/**` (start and finish a sign-up) | 5 per hour |
| `/api/v1/auth/login/**` (password and second factor) | 30 per minute |
| `/api/v1/auth/refresh` | 60 per minute |
| `/api/v1/auth/password-reset/**` | 5 per hour |
| `/api/v1/mail/unsubscribe/**` | 60 per minute |
| `/api/v1/auth/oauth2/**` (social login; each call reaches the provider) | 30 per minute |
| `/api/v1/auth/verify-email/resend` | 5 per hour |
| `/api/v1/admin/mail/broadcasts/**` | 30 per hour |

Sign-up emails are also limited to one per address per minute, whatever the client IP.

:::caution[Behind a proxy]
Set `FORWARD_HEADERS_STRATEGY=native` and let only the proxy reach the API port. Tomcat then takes the client IP from
the rightmost `X-Forwarded-For` entry that is not an internal proxy, so clients cannot pick their own IP. Without it,
every client appears to have the proxy's IP, and one client can lock out everyone.
:::

## Security headers

Every response carries, on top of Spring Security's defaults (`X-Content-Type-Options: nosniff`,
`X-Frame-Options: DENY`, `Cache-Control: no-store`, and `Strict-Transport-Security` on HTTPS requests):

| Header | Value |
|--------|-------|
| `Content-Security-Policy` | `default-src 'none'; frame-ancestors 'none'; …` (with the sources Swagger UI needs) |
| `Referrer-Policy` | `no-referrer` |
| `Permissions-Policy` | camera, microphone, geolocation, payment and USB disabled |

They are set in `SecurityConfig`. If you serve HTML from the app, extend the policy there.

## Outgoing webhooks

[Webhooks](../webhooks/) make the server call URLs its users choose, which is a server-side request forgery surface.
`WebhookAddressPolicy` refuses hosts that resolve to loopback, private, link-local (cloud metadata), unique local,
multicast, carrier-grade NAT or reserved addresses, when an endpoint is saved and on every connection (DNS
rebinding). Redirects are never followed and response bodies never read. Signing secrets are encrypted under
`WEBHOOK_ENCRYPTION_KEY`, application-wide events (`user.*`) need `WEBHOOKS_ADMIN_EVENTS_MIN_ROLE`, and a suspended
owner's endpoints receive nothing. See [the SSRF guard](../webhooks/#how-it-is-sent-and-the-ssrf-guard).

## File uploads

Uploads are off by default. When on, the file's type is recognized from its first bytes (PNG, JPEG, GIF, WebP or PDF),
never taken from the client; size and count are limited; names lose paths and control characters; objects are stored under
random keys. Downloads go through the API, which checks the owner, and are always an `application/octet-stream`
attachment with `nosniff`, so an uploaded file never renders on the API's origin. Files are **not scanned for
malware**. See [File uploads](../files/).

## Audit log

Security events are written to the `audit` logger and counted in the `security_audit_events_total` metric:

| Event | When |
|-------|------|
| `auth.login_succeeded`, `auth.login_failed`, `auth.login_blocked`, `auth.login_unverified`, `auth.login_suspended` | Login attempts |
| `auth.mfa_failed`, `auth.recovery_code_used`, `auth.social_account_linked`, `auth.social_account_unlinked` | Second factor and social login |
| `auth.logout`, `auth.session_revoked`, `auth.other_sessions_revoked`, `auth.sessions_revoked`, `auth.refresh_token_reused`, `auth.session_expired_absolute` | Session changes |
| `user.mfa_enabled`, `user.mfa_disabled`, `user.recovery_codes_regenerated` | Two-factor authentication turned on or off, new recovery codes |
| `user.passkey_added`, `user.passkey_removed` | Passkeys added and removed; logins with one are `auth.login_succeeded` with `method: passkey` |
| `user.registered`, `user.registration_repeated`, `user.email_verified`, `user.email_change_requested`, `user.email_changed`, `user.password_changed` | Account changes |
| `user.password_reset_requested`, `user.password_reset_completed` | Password reset |
| `user.account_deleted`, `user.data_exported` | Personal data requests |
| `auth.access_token_created`, `auth.access_token_revoked`, `auth.access_tokens_revoked` | Personal access tokens created, revoked, or all deleted when the sessions end |
| `webhook.created`, `webhook.updated`, `webhook.deleted`, `webhook.secret_rotated`, `webhook.disabled` | Webhook endpoints |
| `file.uploaded`, `file.deleted` | [File uploads](../files/) |
| `user.email_preferences_changed`, `mail.broadcast_sent` | Email preferences and owner broadcasts |
| `admin.user_updated`, `admin.role_changed`, `admin.user_deleted`, `admin.user_suspended`, `admin.user_unsuspended` | Administrator actions |
| `admin.owner_bootstrapped` | The owner account was created at startup from `ADMIN_USERNAME`, `ADMIN_EMAIL` and `ADMIN_PASSWORD` |

Each entry has the affected `userId`, the authenticated `actorId`, the `clientIp`, and event-specific fields. Failed
and
blocked logins include `identifierHash`, the first 12 hex characters of the SHA-256 of the lower-cased identifier,
never the identifier itself (users sometimes type their password into it). With the prod profile these are separate
JSON fields, for example:

```json
{"log":{"level":"WARN","logger":"audit"},"message":"event=auth.login_failed clientIp=203.0.113.7 identifierHash=2bd806c97f0e",
 "event":"auth.login_failed","clientIp":"203.0.113.7","identifierHash":"2bd806c97f0e","traceId":"…"}
```

The log line is written after the transaction commits and the table row below is stored inside it, so rolled-back
actions appear in neither. Add an `AuditEvent` and call
`AuditLog.record(...)` for your own sensitive actions, and ship the `audit` logger to long-term storage.

Every entry is also stored in the `audit_events` table (columns for the event, user, actor and IP; the other fields as
JSON in `details`). The table is append-only: a trigger refuses changes and removals from every role but the table
owner, so the app's role (see [Production](../production/#database-roles)) cannot alter the trail even if the app is
compromised. Rows older than `AUDIT_RETENTION` (365 days) are removed daily through the database function
`purge_audit_events`, in batches of 10,000, which keeps the last 90 days whoever calls it. If storing a row fails, the error is logged and
the request goes on; the log line still has the event.

### Reading the audit log through the API

`GET /api/v1/users/me/security-events` shows a user their own events, newest first and paginated: each has
`occurredAt`, `event`, `clientIp` and `actorId` (who caused it: the user's own id, or `admin` when an administrator
did, whose id is not shown).
A "recent activity" page built on it lets users spot a login or failed logins they do not recognize.
`GET /api/v1/users/{id}/security-events` gives administrators the same view of any user, also of a deleted one (the
events outlive the account). The event-specific fields are left out, since `identifierHash` may hash a mistyped
password. The events are also part of the personal data export (`securityEvents`). Searching across all users is
left to the `audit` log lines and your log tooling; the Grafana dashboard only has the per-event counts.

## Redis outages

The rate limit and revocation checks fail open: if Redis is unreachable, requests are allowed and a warning is
logged. That keeps the API available, at the cost of briefly disabling these protections. Login fails closed instead:
it answers `503` (`urn:problem:login-unavailable`) until Redis is back, so an outage is never a window for unlimited
password guessing; the second login step of users with 2FA and passkeys also need Redis, and so does every action confirmed with
the current password (`503` too). The `Idempotency-Key` header is ignored while Redis is down, so a retried `POST`
may run twice. Signed-in clients are unaffected, and refresh tokens live in PostgreSQL and keep working. See
[ADR 2](../../adr/0002-redis-fail-open/) and [Production](../production/).
