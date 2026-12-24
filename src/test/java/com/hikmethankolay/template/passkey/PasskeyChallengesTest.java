package com.hikmethankolay.template.passkey;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hikmethankolay.template.common.ApiException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Unit tests of {@link PasskeyChallenges}. */
class PasskeyChallengesTest {

    @Test
    void withoutRedisNothingIsAccepted() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));
        PasskeyChallenges challenges =
                new PasskeyChallenges(redis, new PasskeyProperties("", 20, Duration.ofMinutes(5)), "app");

        assertThatThrownBy(() -> challenges.issue("login"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("temporarily unavailable");
        assertThatThrownBy(() -> challenges.consume("challenge", "login"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("temporarily unavailable");
    }
}
