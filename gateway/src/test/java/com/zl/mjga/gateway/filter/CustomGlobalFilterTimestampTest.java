package com.zl.mjga.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.roc.api.dto.InvokeTargetInfo;
import com.roc.api.dto.UserAuthInfo;
import com.roc.contract.SignUtil;
import com.zl.mjga.gateway.auth.constant.ApiSignConstant;
import com.zl.mjga.gateway.auth.service.InterfaceCallReporter;
import com.zl.mjga.gateway.auth.service.InterfaceTargetProvider;
import com.zl.mjga.gateway.auth.service.NonceService;
import com.zl.mjga.gateway.auth.service.UserAuthProvider;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 网关时间戳预检测试：时间戳必须落在"当前时间 ± 有效窗口"内，格式不合法的请求不消耗任何后端资源
 *
 * @author roc
 * @since 2026/12/3
 */
@ExtendWith(MockitoExtension.class)
class CustomGlobalFilterTimestampTest {

    private static final String ACCESS_KEY = "ak-user-01";

    private static final String SECRET_KEY = "sk-secret-01";

    private static final String NONCE = "9f3k2";

    private static final String BODY_JSON = "{\"username\":\"dave\"}";

    @Mock private NonceService nonceService;

    @Mock private UserAuthProvider userAuthProvider;

    @Mock private InterfaceTargetProvider interfaceTargetProvider;

    @Mock private InterfaceCallReporter interfaceCallReporter;

    @Mock private GatewayFilterChain chain;

    private CustomGlobalFilter filter;

    @BeforeEach
    void setUp() {
        filter =
                new CustomGlobalFilter(
                        nonceService,
                        userAuthProvider,
                        interfaceTargetProvider,
                        interfaceCallReporter);
    }

    @Test
    void givenExpiredTimestamp_shouldReturnRequestTimeout() {
        String expiredTimestamp =
                String.valueOf(
                        System.currentTimeMillis()
                                - TimeUnit.MINUTES.toMillis(
                                        ApiSignConstant.REQUEST_VALID_MINUTES + 5));
        MockServerWebExchange exchange =
                exchange(expiredTimestamp, validSign(expiredTimestamp, SECRET_KEY), NONCE);

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.REQUEST_TIMEOUT);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenMissingTimestamp_shouldReturnBadRequestWithoutLookingUpCaller() {
        MockServerWebExchange exchange = exchange(null, validSign("", SECRET_KEY), NONCE);

        filter.filter(exchange, chain).block();

        // timestamp 缺失时原先在 parseLong 处抛出未捕获异常，落入网关兜底处理返回 500
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(userAuthProvider, nonceService, interfaceTargetProvider);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenNonNumericTimestamp_shouldReturnBadRequestWithoutLookingUpCaller() {
        MockServerWebExchange exchange =
                exchange("not-a-timestamp", validSign("not-a-timestamp", SECRET_KEY), NONCE);

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(userAuthProvider, nonceService, interfaceTargetProvider);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenFutureTimestampBeyondClockSkew_shouldReturnRequestTimeoutWithoutLookingUpCaller() {
        // 落在"有效窗口 + 时钟偏移"之外的未来时间戳：签名对该 nonce 永远有效，nonce 记录过期后即可原样重放
        String farFutureTimestamp =
                String.valueOf(
                        System.currentTimeMillis()
                                + TimeUnit.MINUTES.toMillis(ApiSignConstant.REQUEST_VALID_MINUTES)
                                + TimeUnit.SECONDS.toMillis(ApiSignConstant.CLOCK_SKEW_SECONDS)
                                + TimeUnit.SECONDS.toMillis(30));
        MockServerWebExchange exchange =
                exchange(farFutureTimestamp, validSign(farFutureTimestamp, SECRET_KEY), NONCE);

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.REQUEST_TIMEOUT);
        verifyNoInteractions(userAuthProvider, nonceService, interfaceTargetProvider);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenTimestampWithinClockSkew_shouldBeForwarded() {
        // 客户端时钟略快于网关属于正常现象，不能因此被拒绝
        String slightlyAheadTimestamp =
                String.valueOf(
                        System.currentTimeMillis()
                                + TimeUnit.SECONDS.toMillis(
                                        ApiSignConstant.CLOCK_SKEW_SECONDS / 2));
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(true));
        when(interfaceTargetProvider.getInvokeTarget("POST", "/api/name"))
                .thenReturn(Mono.just(new InvokeTargetInfo(1L, 1L)));
        when(chain.filter(any())).thenReturn(Mono.empty());
        when(interfaceCallReporter.report(any())).thenReturn(Mono.empty());
        MockServerWebExchange exchange =
                exchange(
                        slightlyAheadTimestamp,
                        validSign(slightlyAheadTimestamp, SECRET_KEY),
                        NONCE);

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isNull();
        verify(chain).filter(any(ServerWebExchange.class));
    }

    /** 构造已签名的 POST；timestamp 为 null 表示不带 timestamp 请求头 */
    private MockServerWebExchange exchange(String timestamp, String sign, String nonce) {
        MockServerHttpRequest.BodyBuilder request =
                MockServerHttpRequest.post("http://localhost:9090/api/name")
                        .remoteAddress(new InetSocketAddress("127.0.0.1", 50000))
                        .header("access-key", ACCESS_KEY)
                        .header("nonce", nonce)
                        .header("sign", sign)
                        .contentType(MediaType.APPLICATION_JSON);
        if (timestamp != null) {
            request = request.header("timestamp", timestamp);
        }
        return MockServerWebExchange.from(request.body(BODY_JSON));
    }

    private String validSign(String timestamp, String secretKey) {
        return SignUtil.genSignString(ACCESS_KEY, NONCE, timestamp, secretKey, BODY_JSON);
    }
}
