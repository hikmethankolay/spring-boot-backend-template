package com.hikmethankolay.template.passkey;

import com.hikmethankolay.template.common.ApiException;
import com.hikmethankolay.template.common.ProblemType;
import com.hikmethankolay.template.common.SecureTokens;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * The random challenges passkeys sign, kept in Redis until they are answered. Each works once and only for the purpose
 * it was issued for, so a recorded answer cannot be replayed. Without Redis passkeys answer 503, like logins.
 */
@Component
public class PasskeyChallenges {

    private static final Logger log = LoggerFactory.getLogger(PasskeyChallenges.class);

    private final StringRedisTemplate redis;

    private final String keyPrefix;

    private final Duration ttl;

    /**
     * Creates the store.
     *
     * @param redis           Redis client
     * @param properties      the challenge lifetime
     * @param applicationName prefix of the Redis keys
     */
    public PasskeyChallenges(
            StringRedisTemplate redis,
            PasskeyProperties properties,
            @Value("${spring.application.name}") String applicationName) {
        this.redis = redis;
        this.keyPrefix = applicationName + ":passkey-challenge:";
        this.ttl = properties.challengeTtl();
    }

    /**
     * Issues a challenge.
     *
     * @param purpose what the answer may be used for
     * @return 256 random bits, Base64URL encoded
     */
    String issue(String purpose) {
        String challenge = SecureTokens.generate();
        try {
            redis.opsForValue().set(key(challenge), purpose, ttl);
        } catch (DataAccessException ex) {
            throw unavailable(ex);
        }
        return challenge;
    }

    /**
     * Uses a challenge up.
     *
     * @param challenge the challenge that was signed
     * @param purpose   what the answer is used for now
     * @return {@code true} if this server issued it for that purpose, it has not expired and this is its first use
     */
    boolean consume(String challenge, String purpose) {
        try {
            return purpose.equals(redis.opsForValue().getAndDelete(key(challenge)));
        } catch (DataAccessException ex) {
            throw unavailable(ex);
        }
    }

    private String key(String challenge) {
        return keyPrefix + SecureTokens.hash(challenge);
    }

    private static ApiException unavailable(DataAccessException ex) {
        log.warn("Could not access the passkey challenges, refusing the request: {}", ex.getMessage());
        return new ApiException(
                HttpStatus.SERVICE_UNAVAILABLE,
                ProblemType.LOGIN_UNAVAILABLE,
                "Passkeys are temporarily unavailable. Please try again later.");
    }
}
