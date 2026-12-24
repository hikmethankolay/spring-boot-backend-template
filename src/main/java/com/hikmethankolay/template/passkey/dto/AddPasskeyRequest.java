package com.hikmethankolay.template.passkey.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/**
 * Body of {@code POST /api/v1/users/me/passkeys}.
 *
 * @param name       a label to recognise the passkey by, e.g. {@code Work laptop}
 * @param credential what {@code navigator.credentials.create()} returned, as {@code credential.toJSON()}
 */
public record AddPasskeyRequest(
        @NotBlank @Size(max = 100) String name,

        @Schema(type = "object", description = "`credential.toJSON()` of the browser's new credential") @NotNull
        JsonNode credential) {}
