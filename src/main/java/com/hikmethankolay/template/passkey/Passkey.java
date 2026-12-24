package com.hikmethankolay.template.passkey;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** A passkey of a user ({@code passkeys} table). It holds the public key only, so it is no secret. */
@Entity
@Table(name = "passkeys")
public class Passkey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(nullable = false, updatable = false, length = 100)
    private String name;

    @Column(name = "credential_id", nullable = false, updatable = false)
    private byte[] credentialId;

    @Column(name = "credential_data", nullable = false, updatable = false)
    private byte[] credentialData;

    @Column(name = "sign_count", nullable = false)
    private long signCount;

    @Column(name = "backup_eligible", nullable = false, updatable = false)
    private boolean backupEligible;

    @Column(name = "backed_up", nullable = false)
    private boolean backedUp;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    /** Constructor required by JPA. */
    protected Passkey() {}

    /**
     * Creates a passkey that was never used.
     *
     * @param userId         the owner
     * @param name           the owner's label for it
     * @param credentialId   the id the authenticator chose
     * @param credentialData the attested credential data: authenticator model, credential id and public key
     * @param signCount      the authenticator's signature counter; 0 if it keeps none
     * @param backupEligible whether the passkey can be synced to other devices
     * @param backedUp       whether it is synced now
     */
    Passkey(
            long userId,
            String name,
            byte[] credentialId,
            byte[] credentialData,
            long signCount,
            boolean backupEligible,
            boolean backedUp) {
        this.userId = userId;
        this.name = name;
        this.credentialId = credentialId.clone();
        this.credentialData = credentialData.clone();
        this.signCount = signCount;
        this.backupEligible = backupEligible;
        this.backedUp = backedUp;
    }

    /**
     * Records a sign-in.
     *
     * @param newSignCount the counter the authenticator sent
     * @param nowBackedUp  whether the passkey is synced now
     */
    void used(long newSignCount, boolean nowBackedUp) {
        this.signCount = newSignCount;
        this.backedUp = nowBackedUp;
        this.lastUsedAt = Instant.now();
    }

    /**
     * Returns the passkey's id.
     *
     * @return the id, or {@code null} before it is saved
     */
    public Long getId() {
        return id;
    }

    /**
     * Returns the owner.
     *
     * @return the user id
     */
    public Long getUserId() {
        return userId;
    }

    /**
     * Returns the owner's label.
     *
     * @return the name
     */
    public String getName() {
        return name;
    }

    /**
     * Returns the id the authenticator chose.
     *
     * @return the credential id
     */
    public byte[] getCredentialId() {
        return credentialId.clone();
    }

    /**
     * Returns the attested credential data, which holds the public key.
     *
     * @return the bytes stored when the passkey was added
     */
    public byte[] getCredentialData() {
        return credentialData.clone();
    }

    /**
     * Returns the signature counter of the last use.
     *
     * @return the counter; 0 if the authenticator keeps none
     */
    public long getSignCount() {
        return signCount;
    }

    /**
     * Tells whether the passkey can be synced.
     *
     * @return {@code true} if it is not bound to one device
     */
    public boolean isBackupEligible() {
        return backupEligible;
    }

    /**
     * Tells whether the passkey was synced at its last use.
     *
     * @return {@code true} if a copy exists outside the device
     */
    public boolean isBackedUp() {
        return backedUp;
    }

    /**
     * Returns when the passkey was added.
     *
     * @return the time
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * Returns the last sign-in with it.
     *
     * @return the time, or {@code null} if it was never used
     */
    public Instant getLastUsedAt() {
        return lastUsedAt;
    }
}
