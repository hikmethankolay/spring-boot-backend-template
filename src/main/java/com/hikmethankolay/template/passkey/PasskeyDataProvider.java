package com.hikmethankolay.template.passkey;

import com.hikmethankolay.template.user.PersonalDataProvider;
import org.springframework.stereotype.Component;

/** Adds the user's passkeys to the personal data export. */
@Component
public class PasskeyDataProvider implements PersonalDataProvider {

    private final PasskeyService passkeys;

    /**
     * Creates the provider.
     *
     * @param passkeys lists the passkeys
     */
    public PasskeyDataProvider(PasskeyService passkeys) {
        this.passkeys = passkeys;
    }

    /**
     * Returns the section name.
     *
     * @return {@code passkeys}
     */
    @Override
    public String section() {
        return "passkeys";
    }

    /**
     * Lists the user's passkeys.
     *
     * @param userId the user
     * @return one entry per passkey: name, whether it is synced, when it was added and last used
     */
    @Override
    public Object export(long userId) {
        return passkeys.list(userId);
    }
}
