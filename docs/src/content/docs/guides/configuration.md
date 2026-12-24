---
title: Configuration
description: Environment variables and the .env file.
---

Everything is set through environment variables, or a `.env` file in the working directory, which both the app and
Docker Compose read. Tests never read `.env`: the build points `DOTENV_PATH` at a file that does not exist, and you
can use the same variable to load another file, e.g. `DOTENV_PATH=staging.env java -jar target/*.jar`. [`.env.example`](https://github.com/hikmethankolay/spring-boot-backend-template/blob/main/.env.example)
lists the common variables, and `scripts/setup.sh` creates `.env` from it with generated secrets.

The `app.*` settings are bound to validated records (`AppProperties`, plus `AccessTokenProperties`,
`WebhookProperties`, `FileProperties` and `NoteProperties` next to their features), so a missing or invalid value such as a short
`JWT_SECRET` or a lifetime of `0s` stops the application at startup with a clear message. The token and session
lifetimes, `LOGIN_LOCK_DURATION`, `MFA_CHALLENGE_TTL` and the rate limit route windows must be positive, and `JWT_REMEMBER_ME_MAX_SESSION_TTL` must not be shorter than `JWT_REMEMBER_ME_TTL`.
The `prod` profile also refuses the local defaults marked *prod: must change* below, and logs a warning for each
protection turned off (see [Production](../production/#the-prod-profile)).

| Variable | Default | Purpose |
|----------|---------|---------|
| `SPRING_PROFILES_ACTIVE` | *(none)* | `prod` for production defaults, see [Production](../production/) |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | `jdbc:postgresql://localhost:5432/app`, `app`, `app` | Database connection (*prod: must change* `DB_PASSWORD`); add `?sslmode=verify-full` for a database on another machine, or the prod profile warns |
| `DB_NAME` / `DB_PORT` | `app` / `5432` | Database name and host port of the local `db` container (compose only; the app uses `DB_URL`) |
| `DB_POOL_SIZE` / `DB_CONNECTION_TIMEOUT_MS` | `10` / `5000` | Connections per instance; how long a request waits for one |
| `DB_STATEMENT_TIMEOUT` / `DB_IDLE_IN_TRANSACTION_TIMEOUT` | `30s` / `60s` | PostgreSQL cancels longer queries and idle transactions (`0` disables) |
| `FLYWAY_ENABLED` | `true` | Run the migrations at startup; `false` when a separate migration Job (profile `migrate`) owns the schema, see [Production](../production/#kubernetes) |
| `FLYWAY_BASELINE_ON_MIGRATE` | `false` | `true` once, to baseline a database created before Flyway (it already has the `users` table) at version 1 |
| `DB_MIGRATE_LOCK_TIMEOUT` | `5s` | The migration Job (profile `migrate`) gives up on a lock it waits for longer, instead of blocking the app's queries queued behind it |
| `REDIS_HOST`, `REDIS_PORT` | `localhost`, `6379` | Redis: cache, lockout, rate limit, token revocation, `Idempotency-Key` responses |
| `REDIS_PASSWORD` / `REDIS_SSL_ENABLED` | *(none)* / `false` | Managed Redis with authentication and TLS; add `SPRING_DATA_REDIS_USERNAME` for an ACL user |
| `CACHE_TTL` | `10m` | How long cached entries live |
| `JWT_ALGORITHM` | `HS256` | `HS256` (shared secret) or `RS256` (private key, public keys at `/.well-known/jwks.json`) |
| `JWT_SECRET` | *(required for HS256)* | HMAC-SHA256 signing secrets, each at least 43 random characters (256 bits of entropy, e.g. `openssl rand -base64 48`); comma-separated, the first signs ([key rotation](../security/#key-rotation)) |
| `JWT_AUDIENCE` | `spring.application.name` | The `aud` claim of access tokens; tokens for another audience are rejected |
| `JWT_PRIVATE_KEY` | *(required for RS256)* | RSA private keys in PEM format; comma-separated, the first signs |
| `JWT_ACCESS_TOKEN_TTL` | `15m` | Access token (JWT) lifetime; keep it short |
| `JWT_REFRESH_TOKEN_TTL` / `JWT_REMEMBER_ME_TTL` | `1d` / `30d` | Session lifetime without activity, normal / remember-me |
| `JWT_MAX_SESSION_TTL` / `JWT_REMEMBER_ME_MAX_SESSION_TTL` | `7d` / `90d` | Absolute session lifetime after the login, however often it is refreshed |
| `MFA_ENCRYPTION_KEY` | *(required; `setup` fills it in)* | Encrypts two-factor secrets in the database and signs unsubscribe links, each key at least 32 characters; comma-separated, the first encrypts ([key rotation](../security/#rotating-mfa_encryption_key)). Dropping a key breaks what it encrypted and signed |
| `MFA_CHALLENGE_TTL` | `5m` | Time to enter the authenticator code after the password |
| `PASSKEY_RP_ID` | host of `MAIL_LINK_BASE_URL` | The domain [passkeys](../security/#passkeys) belong to: the frontend's host or a parent domain. Changing it makes every existing passkey unusable |
| `ACCESS_TOKENS_ENABLED` | `true` | [Personal access tokens](../security/#personal-access-tokens); `false` rejects every token and the endpoints that create them |
| `ACCESS_TOKENS_MAX_ROLE` | `USER` | Highest role a token acts with (`USER`, `ADMIN`, `OWNER`); `USER` keeps administrator and owner endpoints for interactive logins |
| `ACCESS_TOKENS_ALLOW_WRITE` | `true` | `false` makes every token read-only (`GET`, `HEAD`, `OPTIONS`), whatever its scope |
| `ACCESS_TOKENS_MAX_LIFETIME` / `ACCESS_TOKENS_MAX_PER_USER` | `365d` / `20` | Longest lifetime a token may be created with (at least `1d`) / unexpired tokens per user |
| `WEBHOOK_ENCRYPTION_KEY` | *(required while webhooks are on; `setup` fills it in)* | Encrypts webhook signing secrets in the database, each key at least 32 characters and separate from `MFA_ENCRYPTION_KEY`; comma-separated, the first encrypts. An endpoint whose key is dropped is turned off until its secret is rotated |
| `WEBHOOKS_ENABLED` | `true` | [Outbound webhooks](../webhooks/); `false` stops queuing and sending and refuses the endpoints |
| `WEBHOOKS_ADMIN_EVENTS_MIN_ROLE` | `ADMIN` | Role needed to receive application-wide events such as `user.registered` |
| `WEBHOOKS_REQUIRE_HTTPS` | `false` (`true` in prod) | Refuse `http://` endpoint URLs |
| `WEBHOOKS_ALLOW_PRIVATE_ADDRESSES` | `false` | Deliver to loopback and private addresses; local development only, never in production (SSRF) |
| `WEBHOOKS_MAX_ENDPOINTS_PER_USER` | `10` | Endpoints per user |
| `WEBHOOKS_CONNECT_TIMEOUT` / `WEBHOOKS_RESPONSE_TIMEOUT` | `5s` / `10s` | Time to connect to / hear back from a receiver |
| `WEBHOOKS_MAX_ATTEMPTS` / `WEBHOOKS_DISABLE_AFTER_FAILURES` | `8` / `24` | Attempts per delivery / failed attempts in a row before an endpoint is turned off |
| `WEBHOOKS_POLL_INTERVAL` / `WEBHOOKS_DELIVERY_RETENTION` | `5s` / `7d` | How often each instance sends due deliveries / how long finished ones stay in the delivery log |
| `FILES_ENABLED` | `false` | [File uploads](../files/) into S3-compatible storage; `false` refuses the endpoints and never contacts the storage |
| `FILES_MAX_SIZE` / `FILES_MAX_PER_USER` | `10MB` / `100` | Largest upload / files per user; multiplied, the most one user can store |
| `S3_ENDPOINT` / `S3_REGION` | *(empty: Amazon S3)* / `us-east-1` | URL of another S3-compatible server / region of the bucket |
| `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY` | *(required while files are on)* | An existing private bucket, and a key that may put, get and delete its objects |
| `OAUTH2_REDIRECT_URI`, `GITHUB_CLIENT_ID` / `GITHUB_CLIENT_SECRET`, `GOOGLE_CLIENT_ID` / `GOOGLE_CLIENT_SECRET` | `http://localhost:3000/oauth2/callback`, *(none)* | Login with GitHub and Google; a provider is on when both of its values are set ([details](../security/#login-with-github-and-google)); *prod: must change* the redirect URI when a provider is on |
| `COOKIE_SECURE` | `false` (`true` in prod) | Send the auth cookies over HTTPS only |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:3000` | Comma-separated browser origins (*prod: must change*) |
| `LOGIN_MAX_ATTEMPTS` / `LOGIN_ACCOUNT_MAX_ATTEMPTS` / `LOGIN_LOCK_DURATION` | `10` / `100` / `1h` | Brute-force lockout: failed logins per IP, per account, and how long a block lasts ([details](../security/#brute-force-protection)) |
| `LOGIN_MFA_MAX_ATTEMPTS` | `10` | Wrong two-factor codes per account at login before it is locked for `LOGIN_LOCK_DURATION` |
| `NOTES_MAX_PER_USER` | `1000` | Notes one user may keep; creating more gives 409 |
| `RATE_LIMIT_ENABLED` / `RATE_LIMIT_PER_MINUTE` | `true` / `120` | Per-IP API rate limit |
| `REQUIRE_VERIFIED_EMAIL` | `false` (`true` in prod) | Block login until a changed email address is confirmed (sign-ups are verified by their link) |
| `AUDIT_RETENTION` | `365d` | How long the `audit_events` table keeps security events (at least 90 days) |
| `PWNED_CHECK_ENABLED` | `false` | Also check new passwords against Have I Been Pwned ([details](../security/#passwords)) |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_FROM` | `localhost`, `1025`, `no-reply@example.com` | Outgoing mail (Mailpit by default). Set `SPRING_MAIL_USERNAME` / `SPRING_MAIL_PASSWORD` for a real SMTP server (*prod: Mailpit's `localhost:1025` and `example.com` senders are refused*) |
| `MAIL_STARTTLS_REQUIRED` | `true` (*prod only*) | The prod profile refuses to send without STARTTLS on port 587; port 465 with implicit TLS (`SPRING_MAIL_PROPERTIES_MAIL_SMTP_SSL_ENABLE=true`) also works. Set `false` only for a relay without TLS. Other profiles use STARTTLS when the server offers it. See [Production](../production/#mail-encryption) |
| `MAIL_LINK_BASE_URL` | `http://localhost:3000` | Frontend that handles `/sign-up?token=…`, `/verify-email?token=…`, `/reset-password?token=…`, `/unsubscribe?token=…` and `/settings/emails` (*prod: must change*) |
| `MAIL_UNSUBSCRIBE_BASE_URL` | `http://localhost:8080` | Public URL of this API: the one-click `List-Unsubscribe` header of optional emails points to its `/api/v1/mail/unsubscribe`, which mailbox providers call directly (*prod: must change*) |
| `MAIL_APP_NAME` | `spring.application.name` | Name shown at the top and bottom of every email |
| `MAIL_SECURITY_ALERTS_ENABLED` / `MAIL_NEW_LOGIN_ALERT_ENABLED` | `true` / `true` | Security alert emails ([list](../email-templates/#security-alerts)); the second turns only the new-sign-in alert off |
| `MAIL_NEW_LOGIN_LOOKBACK` | `90d` | A device unused this long is forgotten (except the user's latest), and a sign-in from it is reported again |
| `MAIL_BROADCAST_BATCH_SIZE` | `500` | Owner broadcasts queue this many recipients per transaction |
| `MAIL_MAX_ATTEMPTS` / `MAIL_RETRY_DELAY` / `MAIL_OUTBOX_POLL_INTERVAL` | `10` / `30s` / `10s` | Email outbox retries (the delay doubles after each failure, up to 1 hour). An email given up is kept as a dead letter (see [Runbooks](../runbooks/#emailsdropped)) |
| `MAIL_DEAD_LETTER_RETENTION` | `7d` | How long an email given up after `MAIL_MAX_ATTEMPTS` is kept for re-queuing before it is deleted |
| `ADMIN_USERNAME` / `ADMIN_EMAIL` / `ADMIN_PASSWORD` | *(none; `setup` fills them in)* | The owner account (role `OWNER`, see [Security](../security/#roles)), created only when all three are set and no owner exists; they must pass the registration rules or startup fails |
| `TRACING_SAMPLING_PROBABILITY` | `1.0` (`0.1` in prod) | Share of requests traced |
| `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT` | *(none)* | OTLP collector, e.g. `http://otel-collector:4318/v1/traces` |
| `OTLP_METRICS_EXPORT_ENABLED` / `MANAGEMENT_OTLP_METRICS_EXPORT_URL` | `false` / `http://localhost:4318/v1/metrics` | Also push metrics to an OTLP collector (Prometheus scraping works either way) |
| `MANAGEMENT_PORT` | *(same port; `8081` in prod)* | Actuator port in the prod profile |
| `FORWARD_HEADERS_STRATEGY` | `none` | `native` behind a trusted proxy, so the real client IP is used (`framework` trusts the client-supplied leftmost entry); see [Client IP behind a proxy](../production/#client-ip-behind-a-proxy) |
| `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` | private, loopback and link-local ranges | Regular expression of the proxy addresses whose `X-Forwarded-For` Tomcat trusts with `native`; never empty |
| `SWAGGER_ENABLED` | `true` (`false` in prod) | Swagger UI and API docs |
| `PORT` | `8080` | HTTP port |

All properties are in
[`application.yml`](https://github.com/hikmethankolay/spring-boot-backend-template/blob/main/src/main/resources/application.yml),
and the production overrides are in
[`application-prod.yml`](https://github.com/hikmethankolay/spring-boot-backend-template/blob/main/src/main/resources/application-prod.yml).

## Database migrations

The schema is managed by Flyway (`src/main/resources/db/migration`), and Hibernate only validates that the entities
match it. A database created before Flyway was introduced fails the migration; start once with
`FLYWAY_BASELINE_ON_MIGRATE=true` to baseline it at version 1.

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/data-model-light.svg" width="720" height="1258" alt="Database tables: account_tokens, recovery_codes, notes, access_tokens, refresh_tokens, social_identities, passkeys, email_preferences, webhook_endpoints, stored_files and known_devices point to users through user_id with ON DELETE CASCADE; webhook_deliveries point to webhook_endpoints and are deleted with them; a trigger on stored_files queues removed files in file_deletions; mail_broadcasts keeps its sender as a nullable reference; email_outbox, whose broadcast emails are sent last, and the append-only audit_events have no foreign key to users." />
  <img class="light:sl-hidden" src="../../diagrams/data-model-dark.svg" width="720" height="1258" alt="Database tables: account_tokens, recovery_codes, notes, access_tokens, refresh_tokens, social_identities, passkeys, email_preferences, webhook_endpoints, stored_files and known_devices point to users through user_id with ON DELETE CASCADE; webhook_deliveries point to webhook_endpoints and are deleted with them; a trigger on stored_files queues removed files in file_deletions; mail_broadcasts keeps its sender as a nullable reference; email_outbox, whose broadcast emails are sent last, and the append-only audit_events have no foreign key to users." />
</figure>

Migrations run with the same `statement_timeout` as the application. For a migration that needs longer (a large
backfill or index), start that release once with `DB_STATEMENT_TIMEOUT=0`, or use `SET LOCAL statement_timeout` inside
the migration. The migration Job also sets `lock_timeout` (`DB_MIGRATE_LOCK_TIMEOUT`, 5s): a migration waiting for a
table lock fails instead of queueing every query on that table behind it; run the Job again when traffic is lower.
