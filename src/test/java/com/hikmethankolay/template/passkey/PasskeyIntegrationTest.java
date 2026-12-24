package com.hikmethankolay.template.passkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.hikmethankolay.template.IntegrationTest;
import com.hikmethankolay.template.mfa.Totp;
import com.jayway.jsonpath.JsonPath;
import com.webauthn4j.converter.util.ObjectConverter;
import com.webauthn4j.data.PublicKeyCredentialCreationOptions;
import com.webauthn4j.data.PublicKeyCredentialRequestOptions;
import com.webauthn4j.data.client.Origin;
import com.webauthn4j.test.EmulatorUtil;
import com.webauthn4j.test.authenticator.webauthn.NoneAttestationAuthenticator;
import com.webauthn4j.test.client.ClientPlatform;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Base64;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;

/** Users add passkeys and sign in with them. A software authenticator plays the browser. */
class PasskeyIntegrationTest extends IntegrationTest {

    private static final String PASSKEYS = "/api/v1/users/me/passkeys";

    private static final String LOGIN = "/api/v1/auth/login/passkey";

    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();

    private final ObjectConverter converter = new ObjectConverter();

    private final ClientPlatform browser = EmulatorUtil.createClientPlatform(new NoneAttestationAuthenticator());

    @Autowired
    private JdbcTemplate jdbc;

    private String username;

    private long userId;

    private String token;

    @BeforeEach
    void signUp() throws Exception {
        browser.setOrigin(new Origin("http://localhost:3000"));
        username = uniqueUsername();
        userId = register(username);
        token = login(username, PASSWORD);
    }

    @Test
    void aPasskeySignsInUntilItIsRemoved() throws Exception {
        int id = JsonPath.read(content(addPasskey().andExpect(status().isCreated())), "$.id");

        String accessToken = JsonPath.read(
                content(signIn(assertion(loginOptions()))
                        .andExpect(status().isOk())
                        .andExpect(cookie().exists("refresh_token"))),
                "$.accessToken");
        mockMvc.perform(get("/api/v1/users/me").with(bearer(accessToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(username));
        mockMvc.perform(get(PASSKEYS).with(bearer(token)))
                .andExpect(jsonPath("$[*].name", Matchers.contains("Laptop")))
                .andExpect(jsonPath("$[0].lastUsedAt").exists());

        mockMvc.perform(remove(token, id, "wrong-password-here"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:problem:wrong-password"));
        mockMvc.perform(remove(token, id, PASSWORD)).andExpect(status().isNoContent());

        signIn(assertion(loginOptions())).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForList(
                        "SELECT action FROM audit_events WHERE user_id = ? AND action LIKE 'user.passkey%' ORDER BY id",
                        String.class, userId))
                .containsExactly("user.passkey_added", "user.passkey_removed");
    }

    @Test
    void anAnswerWorksOnce() throws Exception {
        addPasskey().andExpect(status().isCreated());
        String answer = assertion(loginOptions());

        signIn(answer).andExpect(status().isOk());
        signIn(answer)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("urn:problem:invalid-credentials"));
    }

    @Test
    void anAnswerGivenToAnotherSiteIsRefused() throws Exception {
        browser.setOrigin(new Origin("https://phishing.example"));
        addPasskey()
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:problem:invalid-passkey"));

        browser.setOrigin(new Origin("http://localhost:3000"));
        addPasskey().andExpect(status().isCreated());
        browser.setOrigin(new Origin("https://phishing.example"));
        signIn(assertion(loginOptions())).andExpect(status().isUnauthorized());
    }

    @Test
    void aForgedSignatureOrUserIsRefused() throws Exception {
        addPasskey().andExpect(status().isCreated());

        String forged = assertion(loginOptions())
                .replaceFirst(
                        "\"signature\":\"[^\"]*\"", "\"signature\":\"" + BASE64.encodeToString(new byte[70]) + "\"");
        signIn(forged).andExpect(status().isUnauthorized());

        String otherUser = BASE64.encodeToString(
                ByteBuffer.allocate(Long.BYTES).putLong(userId + 1).array());
        signIn(assertion(loginOptions())
                        .replaceFirst("\"userHandle\":\"[^\"]*\"", "\"userHandle\":\"" + otherUser + "\""))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aPasskeyWithoutUserVerificationIsRefused() throws Exception {
        addPasskey().andExpect(status().isCreated());

        // The page asked the authenticator to skip the PIN or fingerprint.
        signIn(assertion(loginOptions().replace("\"required\"", "\"discouraged\"")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aCopiedAuthenticatorIsRefused() throws Exception {
        addPasskey().andExpect(status().isCreated());
        // The original was used more often than this copy knows.
        jdbc.update("UPDATE passkeys SET sign_count = 1000 WHERE user_id = ?", userId);

        signIn(assertion(loginOptions())).andExpect(status().isUnauthorized());
    }

    @Test
    void optionsOfOneUserDoNotAddAPasskeyToAnother() throws Exception {
        String credential = newCredential(content(options(token, PASSWORD, null).andExpect(status().isOk())));
        String other = registerAndLogin(uniqueUsername());

        mockMvc.perform(add(other, credential))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:problem:invalid-passkey"));
    }

    @Test
    void addingNeedsThePassword() throws Exception {
        options(token, "wrong-password-here", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:problem:wrong-password"));
        mockMvc.perform(get(PASSKEYS)).andExpect(status().isUnauthorized());
    }

    @Test
    void withTwoFactorAuthenticationAddingNeedsACodeButSigningInDoesNot() throws Exception {
        String secret = JsonPath.read(
                content(mockMvc.perform(post("/api/v1/users/me/mfa/totp").with(bearer(token)))
                        .andExpect(status().isOk())),
                "$.secret");
        byte[] key = base32Decode(secret);
        long step = Totp.step(Instant.now().getEpochSecond());
        mockMvc.perform(post("/api/v1/users/me/mfa/totp/confirm")
                        .with(bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("""
                                {"currentPassword":"%s","code":"%s"}""", PASSWORD, Totp.code(key, step))))
                .andExpect(status().isOk());

        options(token, PASSWORD, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:problem:invalid-mfa-code"));
        String created =
                content(options(token, PASSWORD, Totp.code(key, step + 1)).andExpect(status().isOk()));
        mockMvc.perform(add(token, newCredential(created))).andExpect(status().isCreated());

        signIn(assertion(loginOptions()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").exists());
    }

    @Test
    void aSuspendedUserCannotSignIn() throws Exception {
        addPasskey().andExpect(status().isCreated());
        jdbc.update("UPDATE users SET suspended_at = now() WHERE id = ?", userId);

        signIn(assertion(loginOptions()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("urn:problem:account-suspended"));
    }

    @Test
    void theNumberOfPasskeysIsLimited() throws Exception {
        jdbc.update("""
                INSERT INTO passkeys (user_id, name, credential_id, credential_data, sign_count, backup_eligible, backed_up)
                SELECT ?, 'Key', decode(md5(? || ':' || n), 'hex'), '', 0, false, false FROM generate_series(1, 20) n
                """, userId, userId);

        options(token, PASSWORD, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("urn:problem:passkey-limit-reached"));
    }

    @Test
    void malformedCredentialsAreRefused() throws Exception {
        for (String credential : new String[] {"{}", "[]", "\"x\"", """
                {"id":"AA","rawId":"AA","type":"public-key","response":{}}""", """
                {"id":"AA","rawId":"AA","type":"public-key","clientExtensionResults":{},"response":{"clientDataJSON":"e30",
                "authenticatorData":"AA","signature":"AA","userHandle":"AA","attestationObject":"AA"}}"""}) {
            signIn(credential).andExpect(status().isUnauthorized());
            mockMvc.perform(add(token, credential))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value("urn:problem:invalid-passkey"));
        }
    }

    @Test
    void anotherUsersPasskeyIsNotFound() throws Exception {
        int id = JsonPath.read(content(addPasskey().andExpect(status().isCreated())), "$.id");
        String intruder = registerAndLogin(uniqueUsername());

        mockMvc.perform(remove(intruder, id, PASSWORD))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("urn:problem:passkey-not-found"));
        mockMvc.perform(get(PASSKEYS).with(bearer(intruder)))
                .andExpect(jsonPath("$").isEmpty());
    }

    private ResultActions addPasskey() throws Exception {
        return mockMvc.perform(
                add(token, newCredential(content(options(token, PASSWORD, null).andExpect(status().isOk())))));
    }

    private ResultActions options(String bearer, String password, String code) throws Exception {
        return mockMvc.perform(post(PASSKEYS + "/options")
                .with(bearer(bearer))
                .with(fromIp("10.0.24.1"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("""
                        {"currentPassword":"%s","code":%s}""", password, code == null ? null : '"' + code + '"')));
    }

    private static RequestBuilder add(String bearer, String credential) {
        return post(PASSKEYS)
                .with(bearer(bearer))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("""
                        {"name":" Laptop ","credential":%s}""", credential));
    }

    private static RequestBuilder remove(String bearer, long id, String password) {
        return delete(PASSKEYS + "/{id}", id)
                .with(bearer(bearer))
                .with(fromIp("10.0.24.2"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("""
                        {"currentPassword":"%s"}""", password));
    }

    private String loginOptions() throws Exception {
        return content(mockMvc.perform(post(LOGIN + "/options")).andExpect(status().isOk()));
    }

    private ResultActions signIn(String credential) throws Exception {
        return mockMvc.perform(
                post(LOGIN).contentType(MediaType.APPLICATION_JSON).content(json("""
                        {"credential":%s}""", credential)));
    }

    /** What the browser's {@code navigator.credentials.create()} returns for these options, as JSON. */
    private String newCredential(String options) {
        var credential = browser.create(
                converter.getJsonConverter().readValue(options, PublicKeyCredentialCreationOptions.class));
        return json(
                """
                {"id":"%1$s","rawId":"%1$s","type":"public-key","clientExtensionResults":{},
                "response":{"clientDataJSON":"%2$s","attestationObject":"%3$s","transports":["internal"]}}""",
                credential.getId(),
                BASE64.encodeToString(credential.getResponse().getClientDataJSON()),
                BASE64.encodeToString(credential.getResponse().getAttestationObject()));
    }

    /** What the browser's {@code navigator.credentials.get()} returns for these options, as JSON. */
    private String assertion(String options) {
        var credential =
                browser.get(converter.getJsonConverter().readValue(options, PublicKeyCredentialRequestOptions.class));
        var response = credential.getResponse();
        return json(
                """
                {"id":"%1$s","rawId":"%1$s","type":"public-key","clientExtensionResults":{},
                "response":{"clientDataJSON":"%2$s","authenticatorData":"%3$s","signature":"%4$s","userHandle":"%5$s"}}""",
                credential.getId(),
                BASE64.encodeToString(response.getClientDataJSON()),
                BASE64.encodeToString(response.getAuthenticatorData()),
                BASE64.encodeToString(response.getSignature()),
                BASE64.encodeToString(response.getUserHandle()));
    }

    private static String content(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }
}
