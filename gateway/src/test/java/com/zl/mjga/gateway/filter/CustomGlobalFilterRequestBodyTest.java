package com.zl.mjga.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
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
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 网关请求体处理测试：空请求体也要走认证并转发，请求体大小有上限
 *
 * @author roc
 * @since 2026/12/4
 */
@ExtendWith(MockitoExtension.class)
class CustomGlobalFilterRequestBodyTest {

    private static final String ACCESS_KEY = "ak-user-01";

    private static final String SECRET_KEY = "sk-secret-01";

    private static final String NONCE = "9f3k2";

    /** 用一个很小的上限，避免测试里构造大字符串 */
    private static final int MAX_BODY_BYTES = 1024;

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
        // 用一个很小的上限，避免测试里构造大字符串
        ReflectionTestUtils.setField(filter, "maxBodyBytes", DataSize.ofBytes(MAX_BODY_BYTES));
    }

    @Test
    void givenPostWithoutBody_shouldAuthenticateAndForwardInsteadOfCompletingSilently() {
        stubVerifiedRequest("");
        MockServerWebExchange exchange = signedPost(null);

        filter.filter(exchange, chain).block();

        // 平台自带的调用客户端对"无请求体的 POST"发出的就是不带 Content-Length 的空请求体。
        // 原先 join 不到任何分片会直接跳过后续步骤：既不转发，也不写任何应答
        verify(chain).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @Test
    void givenPostWithContentLengthZero_shouldAuthenticateAndForward() {
        stubVerifiedRequest("");
        MockServerWebExchange exchange = signedPost(null, 0L);

        filter.filter(exchange, chain).block();

        // 空请求体是合法请求：按空字符串验签后转发，而不是一律 403
        verify(chain).filter(any(ServerWebExchange.class));
        assertThat(exchange.getResponse().getStatusCode()).isNull();
    }

    @Test
    void givenEmptyPostWithSignatureOverAnotherBody_shouldBeRejected() {
        // 空请求体同样受签名保护
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        // 验签失败是否还会走到 nonce 校验取决于验签与 nonce 登记的先后顺序，这里两种顺序都要能通过
        lenient().when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(true));
        String timestamp = String.valueOf(System.currentTimeMillis());
        MockServerWebExchange exchange =
                MockServerWebExchange.from(
                        MockServerHttpRequest.post("http://localhost:9090/api/name")
                                .remoteAddress(new InetSocketAddress("127.0.0.1", 50000))
                                .header("access-key", ACCESS_KEY)
                                .header("nonce", NONCE)
                                .header("timestamp", timestamp)
                                .header(
                                        "sign",
                                        SignUtil.genSignString(
                                                ACCESS_KEY,
                                                NONCE,
                                                timestamp,
                                                SECRET_KEY,
                                                "{\"forged\":true}"))
                                .contentType(MediaType.APPLICATION_JSON));

        filter.filter(exchange, chain).block();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(chain, never()).filter(any());
    }

    @Test
    void givenBodyExceedingLimit_shouldReturnPayloadTooLargeWithoutAuthenticating() {
        MockServerWebExchange exchange = signedPost("x".repeat(MAX_BODY_BYTES + 1));

        filter.filter(exchange, chain).block();

        // 请求体会被完整读入内存用于验签，必须有上限，否则一个超大上传就能打满网关的堆
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        verify(userAuthProvider, never()).getAuthByAccessKey(any());
        verify(chain, never()).filter(any());
    }

    @Test
    void givenBodyWithinLimit_shouldForwardBodyIntact() {
        String body = "{\"username\":\"" + "d".repeat(MAX_BODY_BYTES - 20) + "\"}";
        stubVerifiedRequest(body);
        MockServerWebExchange exchange = signedPost(body);

        filter.filter(exchange, chain).block();

        ArgumentCaptor<ServerWebExchange> captor = ArgumentCaptor.forClass(ServerWebExchange.class);
        verify(chain).filter(captor.capture());
        assertThat(bodyOf(captor.getValue().getRequest().getBody())).isEqualTo(body);
    }

    private void stubVerifiedRequest(String bodyJson) {
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(true));
        when(interfaceTargetProvider.getInvokeTarget("POST", "/api/name"))
                .thenReturn(Mono.just(new InvokeTargetInfo(1L, 1L)));
        when(chain.filter(any())).thenReturn(Mono.empty());
        when(interfaceCallReporter.report(any())).thenReturn(Mono.empty());
    }

    /** 构造已签名的 POST；body 为 null 表示不带请求体，签名按空字符串计算 */
    private MockServerWebExchange signedPost(String body) {
        return signedPost(body, null);
    }

    private MockServerWebExchange signedPost(String body, Long contentLength) {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String signedContent = body == null ? "" : body;
        MockServerHttpRequest.BodyBuilder request =
                MockServerHttpRequest.post("http://localhost:9090/api/name")
                        .remoteAddress(new InetSocketAddress("127.0.0.1", 50000))
                        .header("access-key", ACCESS_KEY)
                        .header("nonce", NONCE)
                        .header("timestamp", timestamp)
                        .header(
                                "sign",
                                SignUtil.genSignString(
                                        ACCESS_KEY, NONCE, timestamp, SECRET_KEY, signedContent))
                        .contentType(MediaType.APPLICATION_JSON);
        if (contentLength != null) {
            request = request.contentLength(contentLength);
        }
        if (body == null) {
            return MockServerWebExchange.from(request);
        }
        return MockServerWebExchange.from(request.body(body));
    }

    private static String bodyOf(org.reactivestreams.Publisher<DataBuffer> body) {
        DataBuffer joined = DataBufferUtils.join(body).block();
        assertThat(joined).isNotNull();
        byte[] bytes = new byte[joined.readableByteCount()];
        joined.read(bytes);
        DataBufferUtils.release(joined);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
