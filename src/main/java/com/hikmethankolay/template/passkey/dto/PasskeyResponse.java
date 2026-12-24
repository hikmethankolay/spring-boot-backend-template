package com.hikmethankolay.template.passkey.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.hikmethankolay.template.passkey.Passkey;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * A passkey of the caller.
 *
 * @param id         the passkey's id, for removing it
 * @param name       the caller's label for it
 * @param synced     whether it is synced to the caller's other devices, or lives on one device only
 * @param createdAt  when it was added
 * @param lastUsedAt the last sign-in with it; left out if never
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(requiredProperties = {"id", "name", "synced", "createdAt"})
public record PasskeyResponse(long id, String name, boolean synced, Instant createdAt, Instant lastUsedAt) {

    /**
     * Creates the response for a passkey.
     *
     * @param passkey the passkey
     * @return its public view
     */
    public static PasskeyResponse from(Passkey passkey) {
        return new PasskeyResponse(
                passkey.getId(),
                passkey.getName(),
                passkey.isBackedUp(),
                passkey.getCreatedAt(),
                passkey.getLastUsedAt());
    }
}
