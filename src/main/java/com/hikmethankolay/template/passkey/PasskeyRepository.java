package com.hikmethankolay.template.passkey;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Data access for {@link Passkey}. */
public interface PasskeyRepository extends JpaRepository<Passkey, Long> {

    /**
     * Finds a passkey by the id its authenticator chose.
     *
     * @param credentialId the credential id
     * @return the passkey, or empty if it is unknown
     */
    Optional<Passkey> findByCredentialId(byte[] credentialId);

    /**
     * Lists a user's passkeys.
     *
     * @param userId the user
     * @return the passkeys, oldest first
     */
    List<Passkey> findAllByUserIdOrderByIdAsc(long userId);

    /**
     * Finds a passkey if it belongs to the user.
     *
     * @param id     the passkey's id
     * @param userId the user
     * @return the passkey, or empty if the user has none with this id
     */
    Optional<Passkey> findByIdAndUserId(long id, long userId);
}
