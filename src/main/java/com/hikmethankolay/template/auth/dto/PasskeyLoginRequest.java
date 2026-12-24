package com.hikmethankolay.template.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.JsonNode;

/**
 * Body of {@code POST /api/v1/auth/login/passkey}.
 *
 * @param credential what {@code navigator.credentials.get()} returned, as {@code credential.toJSON()}
 * @param rememberMe keep the session across browser restarts; {@code false} if absent
 */
public record PasskeyLoginRequest(
        @Schema(type = "object", description = "`credential.toJSON()` of the browser's answer") @NotNull
        JsonNode credential,

        Boolean rememberMe) {

    /**
     * Tells whether the session outlives the browser.
     *
     * @return {@code true} if the client asked for it
     */
    @Schema(hidden = true)
    public boolean isRememberMe() {
        return Boolean.TRUE.equals(rememberMe);
    }
}
