---
title: 'ADR 19: Passkeys'
description: Why passkeys are verified with WebAuthn4J instead of Spring Security's filters, count as two factors, and outlive a password change.
---

**Status:** accepted

## Context

Passwords get phished, and so do authenticator codes. A passkey (WebAuthn) signs a challenge with a key that never
leaves the user's device or password manager, and only for the site it was made for.

Spring Security has passkey support (`http.webAuthn()`), but its filters keep the challenge and the login in an HTTP
session. This API is stateless: a login ends in a JWT and a refresh token.

## Decision

**WebAuthn4J, called directly.** It is the library Spring Security wraps, and it takes the browser's own JSON
(`credential.toJSON()`), so no request types copy the WebAuthn structures. `PasskeyService` holds all of it.

**Single-use challenges in Redis.** Each is stored under its hash with the purpose it was issued for (`login`, or
`add` for one user) and is deleted when an answer arrives, right or wrong. The answer itself names its challenge, so
the client has no extra token to carry. Without Redis passkeys answer `503`, like other logins.

**A passkey is two factors.** User verification (PIN, fingerprint, face) is required, so the device and its owner are
both checked and no authenticator code follows. Adding a passkey therefore needs the password, and a code when
two-factor authentication is on: otherwise a stolen password would be enough to get around the second factor.

**No account is named at login.** Only discoverable passkeys are created, and the options for a login are the same for
everyone, so they do not reveal who has an account.

**Failures lock nothing.** A signature cannot be guessed, so a failed passkey login does not count against the account,
and an account locked by password guessing stays open to its owner's passkey. The rate limit of
`/api/v1/auth/login/**` applies.

**The password stays.** Every account keeps one: it confirms sensitive changes, including removing a passkey.

## Consequences

- Passkeys belong to one domain, the relying party id. It defaults to the host of `MAIL_LINK_BASE_URL`; changing it
  makes every stored passkey unusable, so set `PASSKEY_RP_ID` to the parent domain first if the frontend may move.
- A password change or reset ends the sessions but keeps the passkeys. Someone who had the password and added a
  passkey keeps that way in until it is removed; the email sent for each new passkey is the warning, and it says to
  remove it.
- Attestation is not requested, so the server cannot insist on certain authenticator models.
- Native Android apps sign with an `android:apk-key-hash:` origin, which `CORS_ALLOWED_ORIGINS` does not cover.
