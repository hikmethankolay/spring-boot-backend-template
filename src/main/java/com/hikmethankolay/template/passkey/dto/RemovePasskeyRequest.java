package com.hikmethankolay.template.passkey.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code DELETE /api/v1/users/me/passkeys/{id}}.
 *
 * @param currentPassword the caller's password
 */
public record RemovePasskeyRequest(
        @NotBlank @Size(max = 128) String currentPassword) {}
