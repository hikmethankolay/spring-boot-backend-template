package com.hikmethankolay.template.passkey.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/v1/users/me/passkeys/options}.
 *
 * @param currentPassword the caller's password, so a stolen access token alone cannot add a way to sign in
 * @param code            a code from the authenticator app; required when two-factor authentication is on
 */
public record PasskeyOptionsRequest(
        @NotBlank @Size(max = 128) String currentPassword,

        @Schema(example = "123456", description = "Required when two-factor authentication is on") @Size(max = 20)
        String code) {}
