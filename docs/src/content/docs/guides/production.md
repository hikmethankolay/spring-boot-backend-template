---
title: Production
description: The prod profile, deployment and the deliberate trade-offs.
---

## The prod profile

Start the app with `SPRING_PROFILES_ACTIVE=prod` to switch to:

- ECS JSON logs
- `Secure` cookies
- required email verification
- webhook endpoint URLs must use HTTPS
- Swagger UI and API docs disabled
- 10% trace sampling
- Actuator on port `8081`, which must stay internal
- a startup check that refuses the development defaults: the app does not start while `CORS_ALLOWED_ORIGINS`,
  `MAIL_LINK_BASE_URL`, `MAIL_UNSUBSCRIBE_BASE_URL` or (with GitHub or Google login on) `OAUTH2_REDIRECT_URI` point
  to localhost, while
  `DB_PASSWORD` is the local `app`, while `MAIL_HOST`/`MAIL_PORT` are the local Mailpit (`localhost:1025`), or while
  `MAIL_FROM` is an `example.com`, `example.net` or `example.org` address. Without the mail checks, verification
  emails would never arrive and nobody could finish signing up. The error names every variable to set.
- startup warnings (the app still starts) for settings that are legal but weaken it: a `DB_URL` to another machine
  without `sslmode=verify-full` or `verify-ca` (the driver's default, `prefer`, checks no certificate and may fall
  back to plain text), an empty `REDIS_PASSWORD`, `REDIS_SSL_ENABLED=false` for a Redis on another machine,
  `COOKIE_SECURE=false`, `SWAGGER_ENABLED=true`, `RATE_LIMIT_ENABLED=false`, `REQUIRE_VERIFIED_EMAIL=false`,
  `MAIL_STARTTLS_REQUIRED=false`, `WEBHOOKS_ALLOW_PRIVATE_ADDRESSES=true` (SSRF), `WEBHOOKS_REQUIRE_HTTPS=false` and
  `FLYWAY_ENABLED=true` (the app's role then owns the schema and could drop the
  trigger that keeps `audit_events` append-only; see [Database roles](#database-roles)). Search the log for
  `Production setting:`.
- a warning, logged once, when requests come from a private address: see
  [Client IP behind a proxy](#client-ip-behind-a-proxy)

Each setting can still be overridden with its environment variable.

## Deploying

The image starts with a Java AOT cache: the build runs the app once, without a database, and records the classes it
loads. That cut the start from 7.2 to 3.0 seconds (two processors, 1 GiB) and adds about 38 MB to the download. A
cache that does not fit the runtime or the jars is ignored, and the app starts as before.

The Docker image (multi-stage, layered jar) runs a Java runtime cut down with `jlink` to the modules the app uses, on
a distroless base pinned by digest: no shell, no package manager, nothing an attacker could use after getting in. It
runs as the non-root user `10001` and exposes `8080` for the API and `8081` for Actuator. It has no `HEALTHCHECK`
(there is no shell or HTTP client in it); Kubernetes uses its probes, and anything else can poll
`/actuator/health/readiness`. Pushing a `v*` tag runs the release workflow:

1. It runs the tests.
2. It publishes the image to `ghcr.io/<owner>/<repo>` for `linux/amd64` and `linux/arm64`, with an SBOM and build
   provenance attached.
3. It signs the image with [Sigstore cosign](https://docs.sigstore.dev/) (keyless, through GitHub's OIDC identity),
   then runs the verification below against what it just published.
4. It creates a GitHub release with the SBOM (`sbom.spdx.json`), its signature and its SLSA provenance attached, and
   the documentation site is rebuilt.

```bash
docker run -p 8080:8080 -e SPRING_PROFILES_ACTIVE=prod \
  -e DB_URL=... -e DB_USERNAME=... -e DB_PASSWORD=... \
  -e REDIS_HOST=... -e REDIS_PASSWORD=... -e JWT_SECRET=... -e MFA_ENCRYPTION_KEY=... -e WEBHOOK_ENCRYPTION_KEY=... \
  -e MAIL_HOST=... \
  -e CORS_ALLOWED_ORIGINS=https://app.example.com -e MAIL_LINK_BASE_URL=https://app.example.com \
  ghcr.io/hikmethankolay/spring-boot-backend-template:latest
```

`podman run` takes the same arguments.

### Verify the image

Check that an image was built by this repository's release workflow before deploying it. Releases from 4.0.3 on
are signed by cosign 3 in the Sigstore bundle format, so verify them with cosign 3 (cosign 2.6 needs
`--new-bundle-format`); earlier releases verify with either version:

```bash
cosign verify ghcr.io/hikmethankolay/spring-boot-backend-template:5.3.0 \
  --certificate-identity-regexp '^https://github.com/hikmethankolay/spring-boot-backend-template/\.github/workflows/release\.yml@refs/tags/v' \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com

# Build provenance (SLSA) and the SBOM (SPDX) attached to the image; needs Docker with buildx
docker buildx imagetools inspect ghcr.io/hikmethankolay/spring-boot-backend-template:5.3.0 \
  --format '{{ json (index .Provenance "linux/amd64").SLSA }}'
docker buildx imagetools inspect ghcr.io/hikmethankolay/spring-boot-backend-template:5.3.0 \
  --format '{{ json (index .SBOM "linux/amd64").SPDX }}'
```

From 2.9.1 on, the attached SBOM comes with a Sigstore signature bundle and SLSA level 3 provenance.
Verify both before trusting the file
([slsa-verifier](https://github.com/slsa-framework/slsa-verifier) checks the provenance):

```bash
tag=v5.3.0
gh release download "$tag" -R hikmethankolay/spring-boot-backend-template -p 'sbom.spdx.json*'
cosign verify-blob sbom.spdx.json --bundle sbom.spdx.json.sigstore.json \
  --certificate-identity-regexp '^https://github.com/hikmethankolay/spring-boot-backend-template/\.github/workflows/release\.yml@refs/tags/v' \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
slsa-verifier verify-artifact sbom.spdx.json --provenance-path sbom.spdx.json.intoto.jsonl \
  --source-uri github.com/hikmethankolay/spring-boot-backend-template --source-tag "$tag"
```

`cosign` and `docker buildx` work against the registry, so the image does not have to be pulled first. Both
architectures (`linux/amd64`, `linux/arm64`) share one tag; `docker pull` and `podman pull` pick the right one.

### Kubernetes

[`deploy/kubernetes`](https://github.com/hikmethankolay/spring-boot-backend-template/tree/main/deploy/kubernetes) is a
Kustomize base:

- **Deployment:** at least two replicas (the autoscaler sets the count), rolling updates without downtime, and startup, liveness and readiness probes on the
  management port. A `preStop` pause plus graceful shutdown keeps in-flight requests from failing, and
  `terminationGracePeriodSeconds: 70` covers the pause (10 s), graceful shutdown (30 s) and the task executor's wait
  for a broadcast being queued (25 s); raise it if you lengthen any of them. The image runs the JVM with
  `-XX:+ExitOnOutOfMemoryError`, so a pod out of heap restarts instead of running on half-broken.
- **Pod security:** passes the `restricted` Pod Security Standard (non-root, read-only root filesystem, no
  capabilities, `RuntimeDefault` seccomp).
- **Service:** for the API port only.
- **Scaling and disruptions:** a HorizontalPodAutoscaler on CPU and a PodDisruptionBudget.
- **NetworkPolicy:** the API port is reachable only from the ingress controller's namespace (`ingress-nginx`; adjust it) and the management port only from the `monitoring` namespace. Outgoing traffic is limited to DNS, PostgreSQL, Redis, SMTP and HTTPS (social login and webhook deliveries), so a compromised pod cannot roam the cluster.
- **Secrets as files:** `app-secrets` is mounted at `/etc/app/secrets`, one file per key, and read through
  `spring.config.import` (`configtree`). Unlike environment variables, files are not inherited by child processes or
  visible in `/proc/<pid>/environ`. Environment variables still work (Docker, compose), but are deprecated for
  Kubernetes.
- **Migrations as a Job:** `migrate-job.yaml` runs the Flyway migrations with the schema owner's role (profile
  `migrate`: no web server, nothing else starts) and exits; the pods run with `FLYWAY_ENABLED=false` and a role that
  may only read and write rows. Run the Job before every rollout. Its pods do not carry the app's
  `app.kubernetes.io/name` label, so the HPA, PDB and Service ignore them; their own NetworkPolicy in the same file
  allows DNS and PostgreSQL only.
- **Pinned and signed image:** `kustomization.yaml` pins the release by tag and digest, so a moved tag cannot change
  what runs. With the [Sigstore policy-controller](https://docs.sigstore.dev/policy-controller/overview/) installed,
  `deploy/kubernetes/policy/` admits only images this repository's release workflow signed. It needs policy-controller
  v0.15.0 or later, which reads the bundle format of releases from 4.0.3 on.

```bash
kubectl -n backend create secret generic app-secrets --from-literal=JWT_SECRET=... # see deploy/kubernetes/README.md
kubectl -n backend create secret generic app-migrator-secrets --from-literal=DB_USERNAME=app_owner --from-literal=DB_PASSWORD=...
kubectl -n backend apply -f deploy/kubernetes/configmap.yaml   # the Job reads it; needed before the first apply -k
kubectl apply -f deploy/kubernetes/migrate-job.yaml
kubectl -n backend wait --for=condition=complete job/migrate --timeout=10m
kubectl apply -k deploy/kubernetes
```

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/kubernetes-light.svg" width="720" height="584" alt="In namespace backend, ingress-nginx reaches the app pods through Service app (port 8080) and Prometheus scrapes port 8081; secrets are mounted as files; a migrate Job runs Flyway as app_owner under its own NetworkPolicy that allows only DNS and PostgreSQL; the app's egress is limited to Redis, SMTP, HTTPS for social login and webhooks, and PostgreSQL." />
  <img class="light:sl-hidden" src="../../diagrams/kubernetes-dark.svg" width="720" height="584" alt="In namespace backend, ingress-nginx reaches the app pods through Service app (port 8080) and Prometheus scrapes port 8081; secrets are mounted as files; a migrate Job runs Flyway as app_owner under its own NetworkPolicy that allows only DNS and PostgreSQL; the app's egress is limited to Redis, SMTP, HTTPS for social login and webhooks, and PostgreSQL." />
</figure>

#### Database roles

The migrations need a role that owns the schema; the app needs only to read and write rows. Two roles keep a
compromised app from dropping tables or changing the schema:

```sql
-- Owns the schema; used only by the migration Job.
CREATE ROLE app_owner LOGIN PASSWORD '...';
CREATE SCHEMA IF NOT EXISTS public AUTHORIZATION app_owner;
-- Used by the pods: rows only, on every table and sequence app_owner creates now or later.
CREATE ROLE app LOGIN PASSWORD '...';
GRANT CONNECT ON DATABASE app TO app;
GRANT USAGE ON SCHEMA public TO app;
ALTER DEFAULT PRIVILEGES FOR ROLE app_owner IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app;
ALTER DEFAULT PRIVILEGES FOR ROLE app_owner IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO app;
-- Functions (such as the audit purge) run only for the roles granted them, not for every role.
ALTER DEFAULT PRIVILEGES FOR ROLE app_owner REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE app_owner IN SCHEMA public GRANT EXECUTE ON FUNCTIONS TO app;
-- No temporary tables or views: they are searched before the system catalog, which functions could be tricked by.
REVOKE TEMPORARY ON DATABASE app FROM PUBLIC;
```

On a database that already has the audit purge function, also run
`REVOKE EXECUTE ON FUNCTION purge_audit_events(timestamptz) FROM PUBLIC; GRANT EXECUTE ON FUNCTION purge_audit_events(timestamptz) TO app;`.

For an existing database migrated by `app` itself, transfer the tables to `app_owner` first
(`REASSIGN OWNED BY app TO app_owner;`, run as a superuser), then grant as above.

#### Releasing to Kubernetes

1. Write the release notes under `[Unreleased]` in `CHANGELOG.md`, then run `scripts/release.sh <version>`
   (`scripts\release.bat` on Windows) on an up-to-date `main`. It moves the notes under the version, sets `newTag` in
   `kustomization.yaml` and the image tag of `migrate-job.yaml`, updates the version in the guides' examples and
   in `SECURITY.md`, and commits. After asking, it pushes `main` and starts the release workflow on it with the version (with the GitHub
   CLI, `gh`; otherwise it prints the command, or use *Actions > Release > Run workflow*). It makes no tag.
2. The workflow tests and publishes the image, then its `pin-and-tag` job commits the image digest to
   `kustomization.yaml` and `migrate-job.yaml` on `main` (`chore(deploy): pin the <version> image digest`), tags
   that commit `v<version>`, and starts the workflow again on the tag, which signs the image and creates the GitHub
   release. The tag therefore always pins the image it names; deploy from it, or pull `main`.
3. Run the migration Job, then `kubectl apply -k deploy/kubernetes`.

The image is built from `src/`, `pom.xml` and the Maven wrapper only (`.dockerignore`), so the pin commit, which
changes `deploy/` alone, describes exactly the source of the image. Signing runs on the tag, so signatures still name
`release.yml@refs/tags/v<version>`. Pre-releases (`v2.1.0-rc.1`) are tagged and pushed by hand; their run builds,
signs and releases without pinning. Pushing a stable tag by hand fails the workflow: release with `scripts/release.sh`.

<figure>
  <img class="dark:sl-hidden" src="../../diagrams/release-pipeline-light.svg" width="720" height="1020" alt="scripts/release.sh checks and stamps the release, commits, pushes main and starts the release workflow on main; it runs test, build (multi-arch image, SBOM, provenance) and pin-and-tag, which commits the digest, tags that commit and runs the workflow on the tag; there publish checks the pin, signs and creates the GitHub release, then SLSA provenance and pages.yml run; an operator then runs the migrate Job and kubectl apply -k." />
  <img class="light:sl-hidden" src="../../diagrams/release-pipeline-dark.svg" width="720" height="1020" alt="scripts/release.sh checks and stamps the release, commits, pushes main and starts the release workflow on main; it runs test, build (multi-arch image, SBOM, provenance) and pin-and-tag, which commits the digest, tags that commit and runs the workflow on the tag; there publish checks the pin, signs and creates the GitHub release, then SLSA provenance and pages.yml run; an operator then runs the migrate Job and kubectl apply -k." />
</figure>

`pin-and-tag` pushes the pin commit and the tag with the workflow's token. If `main` or `v*` tags are protected, allow
GitHub Actions to push them. It refuses to tag when `main` moved past the release commit while the image was built:
don't push to `main` during a release.

PostgreSQL, Redis and SMTP are expected to be managed services or deployed separately.

### Sizing

On one server with 2 CPUs and 4 GB shared by the app, PostgreSQL and Redis, the
[load test](../testing/#results-on-2-cpus-and-4-gb) measured:

- **About 200 users active at the same moment** with room to spare, and about 300 at the limit. Plan for the first
  number.
- **About 55 password checks per second:** logins, sign-ups and password changes. Argon2id makes them by far the most
  expensive requests, so a burst of logins, such as everyone signing in at 9:00, reaches the limit first.
- **CPU, not memory, is the limit.** To serve more, add CPUs or instances; more memory does not help. Keep the rate
  limit on: it stops a flood of logins before it uses up the database connections.

The Kubernetes manifests size pods differently (a 250m CPU request and a 1 GiB memory limit) and scale out on CPU
with the HorizontalPodAutoscaler, so load test your own pods before relying on these numbers. Without a CPU limit the
JVM would see every core of the node and hash that many passwords at once (19 MiB each), so the Deployment sets
`JAVA_TOOL_OPTIONS=-XX:ActiveProcessorCount=2`; raise it together with the memory limit.

That limit is tested: one container with 1 GiB, two processors for the JVM and 200 users of the load test for a minute
peaked at 940 MiB without a failed request. With 768 MiB and 75% of it for the heap, the kernel killed it within that
minute.

### Database connections

Each instance opens up to `DB_POOL_SIZE` connections (10). Keep *maximum replicas × `DB_POOL_SIZE`* below the
server's `max_connections`, or put PgBouncer in front of it. Every connection has `statement_timeout` (30 s) and
`idle_in_transaction_session_timeout` (60 s), so a runaway query or a forgotten transaction cannot exhaust the pool.

### Client IP behind a proxy

The rate limit, the login lockout and the audit log key on the client's IP address. Behind a load balancer or
ingress, the app only sees the client's address if every hop passes it on; otherwise all users share the proxy's
address, one user's failed logins lock everyone out and the audit log shows only the proxy. In the `prod` profile
the app counts requests from private, loopback and link-local addresses as `client_address_not_public_total` and
logs a warning for the first one.

1. **Load balancer to ingress controller:** keep the client's address on the way in. On Kubernetes, set
   `externalTrafficPolicy: Local` on the ingress controller's `LoadBalancer` Service (the default, `Cluster`, replaces
   the source address with a node's), or turn on the PROXY protocol at both the cloud load balancer and the controller
   (`use-proxy-protocol: "true"` in the ingress-nginx ConfigMap).
2. **Ingress controller to app:** the controller adds the client's address to `X-Forwarded-For`. Set
   `FORWARD_HEADERS_STRATEGY=native` (`server.forward-headers-strategy`, already set in `deploy/kubernetes`), so
   Tomcat takes the client address from that header.
3. **Trusted proxies:** Tomcat reads `X-Forwarded-For` only from a proxy matching
   `server.tomcat.remoteip.internal-proxies`, a regular expression that matches the private, loopback and link-local
   ranges by default, and uses the rightmost entry that is not such a proxy. If your ingress reaches the app from a
   public address, or you want to trust only the ingress pods' range, set it, e.g.
   `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES='10\.42\.\d{1,3}\.\d{1,3}'`. Never set it empty (that trusts every
   sender), and keep the API port reachable only from the proxy (the NetworkPolicy does this), since anything that
   can reach it from a trusted range can claim any client address.

Calls from other services on the private network also count as non-public; the counter then only says that such
calls happen.

### Mail encryption

The prod profile sends mail only over TLS, so neither the emails (with their reset links) nor the SMTP password cross
the network in clear. SMTP starts TLS in one of two ways, and both work:

| Port | How TLS starts | Settings |
|------|----------------|----------|
| 587 (used in `deploy/kubernetes`) | STARTTLS: the connection starts in plain text and is upgraded before the login | `MAIL_PORT=587` |
| 465 | Implicit TLS: encrypted from the first byte | `MAIL_PORT=465` and `SPRING_MAIL_PROPERTIES_MAIL_SMTP_SSL_ENABLE=true` |

Prefer 465 when your provider offers it: it has no plain-text phase, which is what RFC 8314 recommends. STARTTLS on
587 is still safe here because the prod profile requires it (`MAIL_STARTTLS_REQUIRED=true`): if the server, or an
attacker on the path, drops the upgrade, the email fails and is retried instead of going out unencrypted. On 465 the
STARTTLS step is skipped, because the connection is already encrypted, so the setting can stay on.

Set `MAIL_STARTTLS_REQUIRED=false` only for a relay without TLS on the same host or private network. The other
profiles use STARTTLS when the server offers it, so the local Mailpit, which has no TLS, keeps working.

### Bulk sender rules

Gmail and Yahoo require senders of optional email to offer one-click unsubscribe (RFC 8058), honour it within two
days and keep the spam rate under 0.3 %. Optional emails meet the first two out of the box: each carries
`List-Unsubscribe` and `List-Unsubscribe-Post` headers pointing to `MAIL_UNSUBSCRIBE_BASE_URL`, and the opt-out
applies at once, even to emails still waiting in the outbox. Set `MAIL_UNSUBSCRIBE_BASE_URL` to the API's public
HTTPS URL (providers call it server to server), and set up SPF, DKIM and DMARC for the `MAIL_FROM` domain at your
provider. Account and security emails are transactional and carry no unsubscribe link.

Owner broadcasts drain after every other email waiting. Each instance sends one email per transaction, as fast as
SMTP accepts them, until the outbox is empty; a run lasts about one `MAIL_OUTBOX_POLL_INTERVAL` (10 s) and the next
one takes over. The outbox has no rate limit of its own. Check that this stays under your provider's sending rate, and as volume grows,
send from a separate subdomain so the reputation of broadcasts cannot hurt password resets.

## Checklist

- [ ] Set real values for `CORS_ALLOWED_ORIGINS`, `MAIL_LINK_BASE_URL` and `MAIL_UNSUBSCRIBE_BASE_URL`.
- [ ] Use an SMTP server (`MAIL_HOST`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD`) over TLS on 465 or 587 (see
      [Mail encryption](#mail-encryption)) and a sender of your own domain (`MAIL_FROM`).
- [ ] Use a Redis with a password and TLS (`REDIS_PASSWORD`, `REDIS_SSL_ENABLED=true`).
- [ ] Reach a remote PostgreSQL over verified TLS: add `?sslmode=verify-full` to `DB_URL` (with the server's CA in
      `sslrootcert`).
- [ ] Behind a proxy, set `FORWARD_HEADERS_STRATEGY=native`, keep the client's address up to the ingress and allow
      only the proxy to reach the API port (see [Client IP behind a proxy](#client-ip-behind-a-proxy)).
- [ ] Check the startup log for `Production setting:` warnings.
- [ ] Keep port `8081` internal and scrape metrics there.
- [ ] Load `ops/prometheus/alerts.yml` and route the alerts to someone.
- [ ] Ship the `audit` logger to long-term storage.
- [ ] Generate a long random `JWT_SECRET` and store it in your secret manager.
- [ ] Generate a separate random `MFA_ENCRYPTION_KEY`, store it in your secret manager (not with the database
      backups) and back it up: losing it breaks every user's two-factor authentication. To rotate it, list the new
      key before the old one (see the Security guide).
- [ ] Generate another random `WEBHOOK_ENCRYPTION_KEY` (not the same as `MFA_ENCRYPTION_KEY`) and keep it like that
      one; losing it turns every webhook endpoint off until its owner rotates the secret. Rotate it the same way.
- [ ] With `FILES_ENABLED=true`: block public access to the bucket, limit its key to it, and back it up together with the
      database (see [File uploads](../files/#production)).
- [ ] Back up PostgreSQL (point-in-time recovery) and test a restore (see the
      [restore drill](../runbooks/#restore-drill)).
- [ ] Deploy only signed images: pin the digest, and install the Sigstore policy-controller with
      `deploy/kubernetes/policy/` (or check with `cosign verify` before each deployment).
- [ ] Run migrations with the schema owner's role (`migrate-job.yaml`) and the app with a role that may only read and
      write rows (see [Database roles](#database-roles)).

## Trade-offs to revisit

- **Fail-open on Redis outages.** The cache, rate limit and access-token revocation keep the API available when
  Redis is down, at the cost of briefly disabling those protections; new logins fail with `503` until it is back.
  Refresh tokens live in PostgreSQL and are unaffected. Each fail-open is counted in `security_fail_open_total` and
  raises the `SecurityControlFailingOpen` alert. Run Redis with high availability, or change the handlers to fail
  closed.
- **Redis memory.** Redis holds security state, so it runs with `noeviction`. Size it for your traffic; every key has
  a TTL.
- **Access tokens after logout of other sessions.** Revoking a session deletes its refresh token immediately; its
  access token is rejected through Redis. If Redis was unavailable at that moment, the access token stays valid until
  it expires, at most `JWT_ACCESS_TOKEN_TTL`. Keep that value short.
- **Concurrent refreshes.** Two simultaneous refreshes with the same token count as reuse and end the session. Clients
  must serialise refreshes (see [Security](../security/#rotation-and-reuse-detection)).
- **Audit trail after account deletion.** `audit_events` keeps each event's `user_id` and `client_ip` for
  `AUDIT_RETENTION` (365 days, at least 90) by design, also after the account is deleted: the table is append-only
  and only the retention job removes rows. Name this period and its purpose (security, abuse investigation) in your
  privacy notice, or shorten `AUDIT_RETENTION`.
- **Single sign-on.** For SSO or many services, consider an external identity provider and keep only the
  resource-server part.
- **Dependency overrides.** When a security fix lands before Spring Boot manages it, pin the patched version in
  `pom.xml` (a `*.version` property) and remove the pin once a Spring Boot upgrade manages an equal or newer version.
