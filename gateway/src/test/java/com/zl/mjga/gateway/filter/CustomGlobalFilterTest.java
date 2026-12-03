package com.zl.mjga.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.roc.api.dto.InvokeTargetInfo;
import com.roc.api.dto.UserAuthInfo;
import com.roc.contract.SignUtil;
import com.zl.mjga.gateway.auth.service.InterfaceCallReporter;
import com.zl.mjga.gateway.auth.service.InterfaceTargetProvider;
import com.zl.mjga.gateway.auth.service.NonceService;
import com.zl.mjga.gateway.auth.service.UserAuthProvider;
import java.net.InetSocketAddress;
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
 * 网关全局过滤器测试：覆盖 ak 查询、用户启用校验、防重放与验签的完整链路
 *
 * @author roc
 * @since 2026/10/2
 */
@ExtendWith(MockitoExtension.class)
class CustomGlobalFilterTest {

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
    void givenValidSign_shouldForwardToDownstream() {
        String timestamp = String.valueOf(System.currentTimeMillis());
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(true));
        when(interfaceTargetProvider.getInvokeTarget("POST", "/api/name"))
                .thenReturn(Mono.just(new InvokeTargetInfo(1L, 1L)));
        when(chain.filter(any())).thenReturn(Mono.empty());
        when(interfaceCallReporter.report(any())).thenReturn(Mono.empty());
        MockServerWebExchange exchange = exchange(timestamp, validSign(timestamp, SECRET_KEY));

        filter.filter(exchange, chain).block();

        // mock 的 chain 不写响应：成功路径的断言点是"已转发且未设置任何错误状态"
        assertThat(exchange.getResponse().getStatusCode()).isNull();
        verify(chain).filter(any(ServerWebExchange.class));
    }

    @Test
    void givenForwardedCall_shouldReportCallMetricWithTargetAndCaller() {
        String timestamp = String.valueOf(System.currentTimeMillis());
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(true));
        when(interfaceTargetProvider.getInvokeTarget("POST", "/api/name"))
                .thenReturn(Mono.just(new InvokeTargetInfo(3L, 7L)));
        when(chain.filter(any())).thenReturn(Mono.empty());
        when(interfaceCallReporter.report(any())).thenReturn(Mono.empty());
        MockServerWebExchange exchange = exchange(timestamp, validSign(timestamp, SECRET_KEY));

        filter.filter(exchange, chain).block();

        // 转发结束后必须上报埋点：调用方、目标接口与请求体来自验签链路解析结果
        verify(interfaceCallReporter)
                .report(
                        argThat(
                                report ->
                                        report.getApiId() == 3L
                                                && report.getVersionId() == 7L
                                                && "dave".equals(report.getCaller())
                                                && BODY_JSON.equals(report.getRequestData())
                                                && report.getDurationMs() != null
                                                && report.getDurationMs() >= 0));
    }

    @Test
    void givenUnregisteredInterface_shouldReturn404() {
        String timestamp = String.valueOf(System.currentTimeMillis());
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(true));
        when(interfaceTargetProvider.getInvokeTarget("POST", "/api/name")).thenReturn(Mono.empty());
        MockServerWebExchange exchange = exchange(timestamp, validSign(timestamp, SECRET_KEY));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        verify(chain, never()).filter(any());
        // 未注册接口被拒绝转发，不产生调用埋点
        verify(interfaceCallReporter, never()).report(any());
    }

    @Test
    void givenWrongSecretKey_shouldReturnForbidden() {
        String timestamp = String.valueOf(System.currentTimeMillis());
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(true));
        MockServerWebExchange exchange = exchange(timestamp, validSign(timestamp, "sk-other"));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenUnknownAccessKey_shouldReturnForbidden() {
        String timestamp = String.valueOf(System.currentTimeMillis());
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY)).thenReturn(Mono.empty());
        MockServerWebExchange exchange = exchange(timestamp, validSign(timestamp, SECRET_KEY));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenDisabledUser_shouldReturnForbidden() {
        String timestamp = String.valueOf(System.currentTimeMillis());
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, false)));
        MockServerWebExchange exchange = exchange(timestamp, validSign(timestamp, SECRET_KEY));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenExpiredTimestamp_shouldReturnRequestTimeout() {
        String expiredTimestamp = String.valueOf(System.currentTimeMillis() - 10 * 60 * 1000L);
        MockServerWebExchange exchange =
                exchange(expiredTimestamp, validSign(expiredTimestamp, SECRET_KEY));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.REQUEST_TIMEOUT);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenDuplicateNonce_shouldReturnForbidden() {
        String timestamp = String.valueOf(System.currentTimeMillis());
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(false));
        MockServerWebExchange exchange = exchange(timestamp, validSign(timestamp, SECRET_KEY));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenUntrustedPeerWithSpoofedForwardedHeader_shouldReturnForbidden() {
        // X-Forwarded-For / X-Real-IP 是请求方可以随便写的头：非白名单来源伪造它们不能获得访问权
        String timestamp = String.valueOf(System.currentTimeMillis());
        MockServerWebExchange exchange =
                exchangeFrom(
                        new InetSocketAddress("203.0.113.8", 50000),
                        timestamp,
                        SECRET_KEY,
                        "127.0.0.1");

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(userAuthProvider, never()).getAuthByAccessKey(any());
        verify(chain, never()).filter(any());
    }

    @Test
    void givenUntrustedPeerWithoutForwardedHeader_shouldReturnForbidden() {
        String timestamp = String.valueOf(System.currentTimeMillis());
        MockServerWebExchange exchange =
                exchangeFrom(
                        new InetSocketAddress("203.0.113.8", 50000), timestamp, SECRET_KEY, null);

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenLoopbackPeerWithForeignForwardedHeader_shouldBeJudgedByPeerAddress() {
        // 白名单只看对端地址：本机进程带什么 X-Forwarded-For 都不影响判定
        String timestamp = String.valueOf(System.currentTimeMillis());
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(true));
        when(interfaceTargetProvider.getInvokeTarget("POST", "/api/name"))
                .thenReturn(Mono.just(new InvokeTargetInfo(1L, 1L)));
        when(chain.filter(any())).thenReturn(Mono.empty());
        when(interfaceCallReporter.report(any())).thenReturn(Mono.empty());
        MockServerWebExchange exchange =
                exchangeFrom(
                        new InetSocketAddress("127.0.0.1", 50000),
                        timestamp,
                        SECRET_KEY,
                        "203.0.113.8");

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isNull();
        verify(chain).filter(any(ServerWebExchange.class));
    }

    /** 构造指定对端地址（并可附带伪造的 X-Forwarded-For / X-Real-IP）的已签名请求 */
    private MockServerWebExchange exchangeFrom(
            InetSocketAddress remoteAddress,
            String timestamp,
            String secretKey,
            String forwardedFor) {
        MockServerHttpRequest.BodyBuilder request =
                MockServerHttpRequest.post("http://localhost:9090/api/name")
                        .remoteAddress(remoteAddress)
                        .header("access-key", ACCESS_KEY)
                        .header("nonce", NONCE)
                        .header("timestamp", timestamp)
                        .header("sign", validSign(timestamp, secretKey))
                        .contentType(MediaType.APPLICATION_JSON);
        if (forwardedFor != null) {
            request.header("X-Forwarded-For", forwardedFor).header("X-Real-IP", forwardedFor);
        }
        return MockServerWebExchange.from(request.body(BODY_JSON));
    }

    private MockServerWebExchange exchange(String timestamp, String sign) {
        MockServerHttpRequest request =
                MockServerHttpRequest.post("http://localhost:9090/api/name")
                        .remoteAddress(new InetSocketAddress("127.0.0.1", 50000))
                        .header("access-key", ACCESS_KEY)
                        .header("nonce", NONCE)
                        .header("timestamp", timestamp)
                        .header("sign", sign)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(BODY_JSON);
        return MockServerWebExchange.from(request);
    }

    private String validSign(String timestamp, String secretKey) {
        return SignUtil.genSignString(ACCESS_KEY, NONCE, timestamp, secretKey, BODY_JSON);
    }
}
