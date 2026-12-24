package com.hikmethankolay.template.passkey;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Settings of passkeys ({@code app.passkeys}).
 *
 * @param rpId         the domain passkeys belong to (the WebAuthn relying party id): the frontend's host or a parent
 *                     domain of it. Blank uses the host of {@code app.mail.link-base-url}. Changing it makes every
 *                     existing passkey unusable
 * @param maxPerUser   how many passkeys a user may have
 * @param challengeTtl time to answer the browser's passkey prompt
 */
@Validated
@ConfigurationProperties(prefix = "app.passkeys")
public record PasskeyProperties(
        @DefaultValue("") String rpId,
        @DefaultValue("20") @Positive int maxPerUser,

        @DefaultValue("5m") @NotNull @DurationMin(seconds = 1)
        Duration challengeTtl) {}
