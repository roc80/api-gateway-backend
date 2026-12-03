package com.zl.mjga.gateway.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zl.mjga.gateway.auth.constant.ApiSignConstant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ReactiveRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;

/**
 * 防重放 nonce 记录测试：记录保留时长必须覆盖签名有效的整个区间
 *
 * @author roc
 * @since 2026/12/3
 */
@ExtendWith(MockitoExtension.class)
class NonceServiceTest {

    @Mock private ReactiveRedisTemplate<String, String> reactiveRedisTemplate;

    @InjectMocks private NonceService nonceService;

    @Test
    void verifyAndRecordNonce_givenNewNonce_shouldRecordForValidityWindowPlusClockSkew() {
        // 请求允许比网关快 CLOCK_SKEW_SECONDS，其签名在 "有效窗口 + 时钟偏移" 内都有效；
        // nonce 记录若只保留一个有效窗口（原先的 300 秒），最后 60 秒就成了重放窗口
        when(reactiveRedisTemplate.execute(
                        any(RedisScript.class),
                        eq(List.of("api:nonce:new-nonce")),
                        ArgumentMatchers.<String>any()))
                .thenReturn(Flux.just(1L));

        assertThat(nonceService.verifyAndRecordNonce("new-nonce").block()).isTrue();

        assertThat(ApiSignConstant.NONCE_TTL_SECONDS)
                .isEqualTo(
                        ApiSignConstant.REQUEST_VALID_MINUTES * 60
                                + ApiSignConstant.CLOCK_SKEW_SECONDS);
        verify(reactiveRedisTemplate)
                .execute(
                        any(RedisScript.class),
                        eq(List.of("api:nonce:new-nonce")),
                        eq(String.valueOf(ApiSignConstant.NONCE_TTL_SECONDS)));
    }

    @Test
    void verifyAndRecordNonce_givenKnownNonce_shouldReportDuplicate() {
        when(reactiveRedisTemplate.execute(
                        any(RedisScript.class),
                        eq(List.of("api:nonce:replayed")),
                        ArgumentMatchers.<String>any()))
                .thenReturn(Flux.just(0L));

        assertThat(nonceService.verifyAndRecordNonce("replayed").block()).isFalse();
    }

    @Test
    void verifyAndRecordNonce_givenBlankNonce_shouldRejectWithoutTouchingRedis() {
        assertThat(nonceService.verifyAndRecordNonce("").block()).isFalse();
        assertThat(nonceService.verifyAndRecordNonce(null).block()).isFalse();
    }
}
