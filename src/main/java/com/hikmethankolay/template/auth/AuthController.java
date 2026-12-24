package com.hikmethankolay.template.auth;

import com.hikmethankolay.template.auth.dto.CompleteRegistrationRequest;
import com.hikmethankolay.template.auth.dto.LoginRequest;
import com.hikmethankolay.template.auth.dto.MfaChallengeResponse;
import com.hikmethankolay.template.auth.dto.MfaLoginRequest;
import com.hikmethankolay.template.auth.dto.PasskeyLoginRequest;
import com.hikmethankolay.template.auth.dto.RefreshRequest;
import com.hikmethankolay.template.auth.dto.RegisterRequest;
import com.hikmethankolay.template.auth.dto.SocialLoginRequest;
import com.hikmethankolay.template.auth.dto.SocialProviderResponse;
import com.hikmethankolay.template.auth.dto.TokenResponse;
import com.hikmethankolay.template.common.ApiDocs;
import com.hikmethankolay.template.config.AppProperties;
import com.hikmethankolay.template.user.dto.UserResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.WebUtils;

/**
 * Authentication endpoints under {@code /api/v1/auth}.
 *
 * <p>Login and refresh return a short-lived access token and a single-use refresh token, both in the
 * body (for API clients, as in an OAuth 2.0 token response) and as HttpOnly cookies (for browsers).
 * The refresh cookie is only sent to {@code /api/v1/auth}. Remember-me sessions get persistent
 * cookies, others session cookies.</p>
 *
 * <table>
 *   <caption>Endpoints</caption>
 *   <tr><th>Method</th><th>Path</th><th>Access</th><th>Success</th></tr>
 *   <tr><td>POST</td><td>/register</td><td>public</td><td>202</td></tr>
 *   <tr><td>POST</td><td>/register/complete</td><td>sign-up link</td><td>201 + Location</td></tr>
 *   <tr><td>POST</td><td>/login</td><td>public</td><td>200, or 202 when a second factor is needed</td></tr>
 *   <tr><td>POST</td><td>/login/mfa</td><td>MFA token</td><td>200</td></tr>
 *   <tr><td>GET</td><td>/oauth2/providers</td><td>public</td><td>200</td></tr>
 *   <tr><td>POST</td><td>/oauth2/{provider}</td><td>public</td><td>200, or 202 when a second factor is needed</td></tr>
 *   <tr><td>POST</td><td>/refresh</td><td>refresh token</td><td>200</td></tr>
 *   <tr><td>POST</td><td>/logout</td><td>public</td><td>204</td></tr>
 * </table>
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication")
public class AuthController {

    private final AuthService authService;

    private static final String SET_COOKIES =
            "The access token cookie (path /) and the refresh token cookie (path /api/v1/auth)";

    private static final String LOGIN_UNAVAILABLE =
            "Login is temporarily unavailable because the failed-login counters or MFA tokens cannot be checked";

    /** Lifetime of the device cookie; devices unused for the shorter new-login lookback are forgotten anyway. */
    private static final Duration DEVICE_COOKIE_AGE = Duration.ofDays(365);

    private final AppProperties.Cookie cookieProperties;

    private final BearerTokenResolver bearerTokenResolver;

    /**
     * Creates the controller.
     *
     * @param authService         authentication business logic
     * @param properties          application properties holding the cookie settings
     * @param bearerTokenResolver reads the token from the header or the auth cookie
     */
    public AuthController(AuthService authService, AppProperties properties, BearerTokenResolver bearerTokenResolver) {
        this.authService = authService;
        this.cookieProperties = properties.cookie();
        this.bearerTokenResolver = bearerTokenResolver;
    }

    /**
     * Starts a sign-up: emails a link to finish it, or a notice if the address already has an account.
     *
     * @param request the address to sign up
     */
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
            operationId = "registerUser",
            summary = "Start a sign-up",
            description = "Emails the address a link to finish the sign-up (POST /api/v1/auth/register/complete), "
                    + "or, if it already has an account, a notice. The response is the same either way and nothing "
                    + "is created, so it does not tell whether an address is registered.")
    @ApiResponse(responseCode = "202", description = "Check the inbox")
    public void register(@Valid @RequestBody RegisterRequest request) {
        authService.register(request);
    }

    /**
     * Finishes a sign-up with the token from the emailed link.
     *
     * @param request the token, username and password
     * @return 201 with the created user and its URL
     */
    @PostMapping("/register/complete")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
            operationId = "completeRegistration",
            summary = "Finish a sign-up",
            description = "Creates the account (USER role, email already verified) for the address the sign-up link "
                    + "was sent to, with the chosen username and password.")
    @ApiResponse(
            responseCode = "201",
            description = "User created",
            headers =
                    @Header(
                            name = HttpHeaders.LOCATION,
                            description = "URL of the new user",
                            schema = @Schema(type = "string", format = "uri")),
            content = @Content(schema = @Schema(implementation = UserResponse.class)))
    @ApiResponse(
            responseCode = "400",
            description = "Invalid or expired link, or an invalid username or password",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "409",
            description = "Username taken, or the address already has an account",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public ResponseEntity<UserResponse> completeRegistration(@Valid @RequestBody CompleteRegistrationRequest request) {
        UserResponse user = authService.completeRegistration(request);
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/users/{id}")
                .buildAndExpand(user.id())
                .toUri();
        return ResponseEntity.created(location).body(user);
    }

    /**
     * Logs in with username or email and password.
     *
     * @param request     credentials and remember-me flag
     * @param httpRequest the servlet request, used for the client IP
     * @return {@code 200 OK} with the tokens in the body and in cookies
     */
    @PostMapping("/login")
    @Operation(
            operationId = "login",
            summary = "Log in and obtain tokens",
            description =
                    "Accepts a username or an email address. Repeated failures lock the IP and the account (429).")
    @ApiResponse(
            responseCode = "200",
            description = "Logged in; the tokens are also set as HttpOnly cookies",
            headers =
                    @Header(
                            name = HttpHeaders.SET_COOKIE,
                            description = SET_COOKIES,
                            schema = @Schema(type = "string")),
            content = @Content(schema = @Schema(implementation = TokenResponse.class)))
    @ApiResponse(
            responseCode = "202",
            description = "Correct password, but the user has two-factor authentication: no tokens yet. Send the "
                    + "`mfaToken` with a code to `POST /api/v1/auth/login/mfa`.",
            content = @Content(schema = @Schema(implementation = MfaChallengeResponse.class)))
    @ApiResponse(
            responseCode = "401",
            description = "Wrong username, email or password",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "403",
            description =
                    "The account is suspended, or its email address is not verified (when verification is required)",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "503",
            description = LOGIN_UNAVAILABLE,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        // getRemoteAddr() honours X-Forwarded-For only when server.forward-headers-strategy is framework or native.
        return loginResponse(authService.login(request, httpRequest.getRemoteAddr()));
    }

    /**
     * Finishes a login with the second factor.
     *
     * @param request     the MFA token from the login response and a code
     * @param httpRequest the servlet request, used for the client IP
     * @return {@code 200 OK} with the tokens in the body and in cookies
     */
    @PostMapping("/login/mfa")
    @Operation(
            operationId = "loginWithMfa",
            summary = "Finish a login with an authenticator or recovery code",
            description = "Wrong codes count as failed logins: repeated failures lock the IP and the account (429).")
    @ApiResponse(
            responseCode = "200",
            description = "Logged in; the tokens are also set as HttpOnly cookies",
            headers =
                    @Header(
                            name = HttpHeaders.SET_COOKIE,
                            description = SET_COOKIES,
                            schema = @Schema(type = "string")),
            content = @Content(schema = @Schema(implementation = TokenResponse.class)))
    @ApiResponse(
            responseCode = "401",
            description = "Wrong, expired or used code (retry with the same `mfaToken`), or an unknown or expired "
                    + "`mfaToken` (log in again)",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "403",
            description = "The account was suspended after the password was checked",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "503",
            description = LOGIN_UNAVAILABLE,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public ResponseEntity<TokenResponse> loginWithMfa(
            @Valid @RequestBody MfaLoginRequest request, HttpServletRequest httpRequest) {
        return tokenResponse(authService.loginWithMfa(request.mfaToken(), request.code(), httpRequest.getRemoteAddr()));
    }

    /**
     * Starts a login with a passkey.
     *
     * @return the browser's options
     */
    @PostMapping("/login/passkey/options")
    @Operation(
            operationId = "createPasskeyLoginOptions",
            summary = "Start a login with a passkey",
            description = "Pass the response to `PublicKeyCredential.parseRequestOptionsFromJSON()` and the result to "
                    + "`navigator.credentials.get()`, then send the answer to `POST /api/v1/auth/login/passkey` within "
                    + "5 minutes. It names no account: the browser offers the passkeys it has.")
    @ApiResponse(
            responseCode = "200",
            description = "The WebAuthn request options, as JSON",
            content = @Content(schema = @Schema(type = "object")))
    @ApiResponse(
            responseCode = "503",
            description = LOGIN_UNAVAILABLE,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public Map<String, Object> passkeyLoginOptions() {
        return authService.passkeyLoginOptions();
    }

    /**
     * Finishes a login with a passkey.
     *
     * @param request the browser's answer
     * @return the tokens, also set as cookies
     */
    @PostMapping("/login/passkey")
    @Operation(
            operationId = "loginWithPasskey",
            summary = "Finish a login with a passkey",
            description = "Never asks for an authenticator code: the passkey already checked a PIN, fingerprint or "
                    + "face on top of the device.")
    @ApiResponse(
            responseCode = "200",
            description = "Logged in; the tokens are also set as HttpOnly cookies",
            headers =
                    @Header(
                            name = HttpHeaders.SET_COOKIE,
                            description = SET_COOKIES,
                            schema = @Schema(type = "string")),
            content = @Content(schema = @Schema(implementation = TokenResponse.class)))
    @ApiResponse(
            responseCode = "401",
            description = "The passkey is unknown or does not verify, or the options expired or were used",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "403",
            description =
                    "The account is suspended, or its email address is not verified (when verification is required)",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "503",
            description = LOGIN_UNAVAILABLE,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public ResponseEntity<TokenResponse> loginWithPasskey(@Valid @RequestBody PasskeyLoginRequest request) {
        return tokenResponse(authService.loginWithPasskey(request.credential().toString(), request.isRememberMe()));
    }

    /**
     * Lists the configured login providers.
     *
     * @return the providers and where to send users to log in with them
     */
    @GetMapping("/oauth2/providers")
    @Operation(
            operationId = "listLoginProviders",
            summary = "List the configured login providers (GitHub, Google)",
            description = "Empty when none is configured. Send the user to `authorizationUri` with a random `state` "
                    + "and a PKCE `code_challenge` added; the provider redirects back to the frontend with a `code`.")
    @ApiResponse(responseCode = "200", description = "The configured providers")
    public List<SocialProviderResponse> loginProviders() {
        return authService.socialProviders();
    }

    /**
     * Logs in with an authorization code from GitHub or Google.
     *
     * @param provider {@code github} or {@code google}
     * @param request  the code and the PKCE verifier
     * @return {@code 200 OK} with the tokens, or {@code 202 Accepted} with an MFA token
     */
    @PostMapping("/oauth2/{provider}")
    @Operation(
            operationId = "loginWithProvider",
            summary = "Log in with GitHub or Google",
            description = "Exchanges the authorization code the provider sent to the frontend. The first login with "
                    + "a provider account links it to the user with the same verified email, or creates a user.")
    @ApiResponse(
            responseCode = "200",
            description = "Logged in; the tokens are also set as HttpOnly cookies",
            headers =
                    @Header(
                            name = HttpHeaders.SET_COOKIE,
                            description = SET_COOKIES,
                            schema = @Schema(type = "string")),
            content = @Content(schema = @Schema(implementation = TokenResponse.class)))
    @ApiResponse(
            responseCode = "202",
            description = "The user has two-factor authentication: send the `mfaToken` with a code to "
                    + "`POST /api/v1/auth/login/mfa`",
            content = @Content(schema = @Schema(implementation = MfaChallengeResponse.class)))
    @ApiResponse(
            responseCode = "401",
            description = "The provider rejected the code (expired, used, wrong redirect URI or PKCE verifier)",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "403",
            description = "The account is suspended, or the provider account has no verified email address",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "404",
            description = "The provider is not configured",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "409",
            description = "The email belongs to an account that has not verified it",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    @ApiResponse(
            responseCode = "503",
            description = LOGIN_UNAVAILABLE,
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public ResponseEntity<?> loginWithProvider(
            @PathVariable String provider, @Valid @RequestBody SocialLoginRequest request) {
        return loginResponse(authService.socialLogin(provider, request.code(), request.codeVerifier()));
    }

    /**
     * Exchanges a refresh token for new tokens. The presented refresh token can no longer be used;
     * presenting it again ends the session.
     *
     * @param request     optional body carrying the refresh token; without it the refresh cookie is used
     * @param httpRequest the servlet request carrying the refresh cookie
     * @return {@code 200 OK} with the new tokens in the body and in cookies
     */
    @PostMapping("/refresh")
    @Operation(
            operationId = "refreshTokens",
            summary = "Exchange a refresh token for new tokens",
            description = "Takes the refresh token from the body or the refresh token cookie. Each refresh token works "
                    + "once; presenting a used one ends the whole session.")
    @ApiResponse(
            responseCode = "200",
            description = "New tokens; also set as HttpOnly cookies",
            headers =
                    @Header(
                            name = HttpHeaders.SET_COOKIE,
                            description = SET_COOKIES,
                            schema = @Schema(type = "string")),
            content = @Content(schema = @Schema(implementation = TokenResponse.class)))
    @ApiResponse(
            responseCode = "401",
            description = "Refresh token missing, invalid, expired or already used",
            content = @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.PROBLEM_SCHEMA)))
    public ResponseEntity<TokenResponse> refresh(
            @Valid @RequestBody(required = false) RefreshRequest request, HttpServletRequest httpRequest) {
        return tokenResponse(authService.refresh(refreshToken(request, httpRequest)));
    }

    /**
     * Logs out: revokes the access token (header or cookie) and the refresh token's session (body or
     * cookie), and expires both cookies. Calling it without tokens, or with invalid ones, still succeeds.
     *
     * @param request     optional body carrying the refresh token
     * @param httpRequest the servlet request carrying the tokens
     * @return {@code 204 No Content} with expired cookies
     */
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(operationId = "logout", summary = "Log out (revoke the tokens and clear the auth cookies)")
    @ApiResponse(
            responseCode = "204",
            description = "Logged out, also when no or invalid tokens were sent",
            headers =
                    @Header(
                            name = HttpHeaders.SET_COOKIE,
                            description = "Expires both auth cookies",
                            schema = @Schema(type = "string")))
    public ResponseEntity<Void> logout(
            @Valid @RequestBody(required = false) RefreshRequest request, HttpServletRequest httpRequest) {
        String accessToken;
        try {
            accessToken = bearerTokenResolver.resolve(httpRequest);
        } catch (AuthenticationException ex) {
            accessToken = null; // Malformed Authorization header: nothing to revoke.
        }
        authService.logout(accessToken, refreshToken(request, httpRequest));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, accessCookie("", Duration.ZERO).toString())
                .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString())
                .build();
    }

    /**
     * Reads the refresh token from the body, falling back to the refresh cookie.
     *
     * @param request     the optional body
     * @param httpRequest the servlet request
     * @return the refresh token, or {@code null} if neither carries one
     */
    private String refreshToken(RefreshRequest request, HttpServletRequest httpRequest) {
        if (request != null && request.refreshToken() != null) {
            return request.refreshToken();
        }
        Cookie cookie = WebUtils.getCookie(httpRequest, cookieProperties.refreshCookieName());
        return cookie != null ? cookie.getValue() : null;
    }

    /**
     * Builds the response of a first factor: the tokens, or {@code 202 Accepted} with an MFA token.
     *
     * @param result the login outcome
     * @return the response
     */
    private ResponseEntity<?> loginResponse(LoginResult result) {
        return switch (result) {
            case AuthTokens tokens -> tokenResponse(tokens);
            case LoginResult.MfaRequired challenge ->
                ResponseEntity.accepted()
                        .cacheControl(CacheControl.noStore())
                        .body(new MfaChallengeResponse(
                                challenge.mfaToken(), challenge.ttl().toSeconds()));
        };
    }

    /**
     * Builds a token response; {@code Cache-Control: no-store} as required for token responses by RFC 6749.
     *
     * @param tokens the issued tokens
     * @return {@code 200 OK} with body and cookies
     */
    private ResponseEntity<TokenResponse> tokenResponse(AuthTokens tokens) {
        boolean persistent = tokens.refreshToken().rememberMe();
        Duration session = Duration.ofSeconds(-1);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (tokens.deviceToken() != null) {
            // Outlives logout: it names the browser, not the session, and is sent only to /api/v1/auth.
            response.header(
                    HttpHeaders.SET_COOKIE,
                    cookie(cookieProperties.deviceCookieName(), tokens.deviceToken(), "/api/v1/auth", DEVICE_COOKIE_AGE)
                            .toString());
        }
        return response.cacheControl(CacheControl.noStore())
                .header(
                        HttpHeaders.SET_COOKIE,
                        accessCookie(
                                        tokens.accessToken().value(),
                                        persistent ? tokens.accessToken().ttl() : session)
                                .toString())
                .header(
                        HttpHeaders.SET_COOKIE,
                        refreshCookie(
                                        tokens.refreshToken().value(),
                                        persistent ? tokens.refreshToken().ttl() : session)
                                .toString())
                .body(TokenResponse.bearer(
                        tokens.accessToken().value(),
                        tokens.accessToken().ttl(),
                        tokens.refreshToken().value()));
    }

    /**
     * Builds the HttpOnly access token cookie, sent with every request.
     *
     * @param value  the token, or an empty string to clear the cookie
     * @param maxAge cookie lifetime; negative for a session cookie, zero to delete it
     * @return the cookie
     */
    private ResponseCookie accessCookie(String value, Duration maxAge) {
        return cookie(cookieProperties.accessCookieName(), value, "/", maxAge);
    }

    /**
     * Builds the HttpOnly refresh token cookie, sent only to the authentication endpoints.
     *
     * @param value  the token, or an empty string to clear the cookie
     * @param maxAge cookie lifetime; negative for a session cookie, zero to delete it
     * @return the cookie
     */
    private ResponseCookie refreshCookie(String value, Duration maxAge) {
        return cookie(cookieProperties.refreshCookieName(), value, "/api/v1/auth", maxAge);
    }

    /**
     * Builds an HttpOnly cookie with the configured {@code Secure} and {@code SameSite} attributes.
     *
     * @param name   cookie name
     * @param value  cookie value
     * @param path   paths the browser sends the cookie to
     * @param maxAge cookie lifetime; negative for a session cookie, zero to delete it
     * @return the cookie
     */
    private ResponseCookie cookie(String name, String value, String path, Duration maxAge) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(cookieProperties.secure())
                .sameSite(cookieProperties.sameSite())
                .path(path)
                .maxAge(maxAge)
                .build();
    }
}
