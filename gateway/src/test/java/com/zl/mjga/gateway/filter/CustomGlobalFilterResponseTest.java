package com.zl.mjga.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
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
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.reactivestreams.Publisher;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.adapter.DefaultServerWebExchange;
import org.springframework.web.server.i18n.AcceptHeaderLocaleContextResolver;
import org.springframework.web.server.session.DefaultWebSessionManager;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

/**
 * 网关响应捕获测试：响应体要边到边透传（流式响应不被攒到结束），捕获内容有上限
 *
 * @author roc
 * @since 2026/12/4
 */
@ExtendWith(MockitoExtension.class)
class CustomGlobalFilterResponseTest {

    private static final String ACCESS_KEY = "ak-user-01";

    private static final String SECRET_KEY = "sk-secret-01";

    private static final String NONCE = "9f3k2";

    private static final String BODY_JSON = "{\"username\":\"dave\"}";

    @Mock private NonceService nonceService;

    @Mock private UserAuthProvider userAuthProvider;

    @Mock private InterfaceTargetProvider interfaceTargetProvider;

    @Mock private InterfaceCallReporter interfaceCallReporter;

    @Mock private GatewayFilterChain chain;

    /** 真正消费写入的响应分片的底层响应，记录每个写给客户端的分片内容 */
    @Mock private ServerHttpResponse underlyingResponse;

    private final List<String> writtenChunks = new CopyOnWriteArrayList<>();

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
    void givenStreamedResponse_shouldWriteEachChunkBeforeDownstreamCompletes() {
        stubVerifiedRequest();
        stubUnderlyingResponse();
        Sinks.Many<DataBuffer> downstream = Sinks.many().unicast().onBackpressureBuffer();
        when(chain.filter(any()))
                .thenAnswer(
                        invocation ->
                                exchangePassedToChain(invocation.getArgument(0))
                                        .writeWith(downstream.asFlux()));
        when(interfaceCallReporter.report(any())).thenReturn(Mono.empty());

        StepVerifier.create(filter.filter(exchangeWithUnderlyingResponse(), chain))
                .then(() -> downstream.tryEmitNext(buffer("chunk-1")))
                // 下游尚未结束：第一个分片必须已经写给客户端，SSE 这类流式响应才有意义
                .then(() -> assertThat(writtenChunks).containsExactly("chunk-1"))
                .then(() -> downstream.tryEmitNext(buffer("chunk-2")))
                .then(() -> downstream.tryEmitComplete())
                .verifyComplete();

        assertThat(writtenChunks).containsExactly("chunk-1", "chunk-2");
        verify(interfaceCallReporter)
                .report(argThat(report -> "chunk-1chunk-2".equals(report.getResponseData())));
    }

    @Test
    void givenOversizedResponse_shouldForwardEverythingButCaptureOnlyUpToLimit() {
        stubVerifiedRequest();
        stubUnderlyingResponse();
        int limit = CustomGlobalFilter.MAX_CAPTURED_BODY_BYTES;
        String head = "a".repeat(limit);
        String tail = "b".repeat(1024);
        when(chain.filter(any()))
                .thenAnswer(
                        invocation ->
                                exchangePassedToChain(invocation.getArgument(0))
                                        .writeWith(Flux.just(buffer(head), buffer(tail))));
        when(interfaceCallReporter.report(any())).thenReturn(Mono.empty());

        filter.filter(exchangeWithUnderlyingResponse(), chain).block();

        // 客户端拿到的是完整响应；用于日志与埋点的捕获有上限
        assertThat(writtenChunks).containsExactly(head, tail);
        verify(interfaceCallReporter)
                .report(
                        argThat(
                                report ->
                                        report.getResponseData() != null
                                                && report.getResponseData().length() == limit));
    }

    @Test
    void givenResponseWithoutBody_shouldStillReportCall() {
        stubVerifiedRequest();
        when(chain.filter(any())).thenReturn(Mono.empty());
        when(interfaceCallReporter.report(any())).thenReturn(Mono.empty());

        filter.filter(exchangeWithUnderlyingResponse(), chain).block();

        // 没有响应体（如 204）也要上报这次调用
        verify(interfaceCallReporter).report(argThat(report -> report.getApiId() == 3L));
    }

    private static ServerHttpResponse exchangePassedToChain(Object exchangeArgument) {
        return ((ServerWebExchange) exchangeArgument).getResponse();
    }

    private void stubVerifiedRequest() {
        when(userAuthProvider.getAuthByAccessKey(ACCESS_KEY))
                .thenReturn(Mono.just(new UserAuthInfo("dave", SECRET_KEY, true)));
        when(nonceService.verifyAndRecordNonce(NONCE)).thenReturn(Mono.just(true));
        when(interfaceTargetProvider.getInvokeTarget("POST", "/api/name"))
                .thenReturn(Mono.just(new InvokeTargetInfo(3L, 7L)));
    }

    private void stubUnderlyingResponse() {
        when(underlyingResponse.writeWith(any(Publisher.class)))
                .thenAnswer(
                        invocation -> {
                            Publisher<? extends DataBuffer> body = invocation.getArgument(0);
                            return Flux.from(body)
                                    .doOnNext(buffer -> writtenChunks.add(asText(buffer)))
                                    .then();
                        });
    }

    private ServerWebExchange exchangeWithUnderlyingResponse() {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String sign = SignUtil.genSignString(ACCESS_KEY, NONCE, timestamp, SECRET_KEY, BODY_JSON);
        MockServerHttpRequest request =
                MockServerHttpRequest.post("http://localhost:9090/api/name")
                        .remoteAddress(new InetSocketAddress("127.0.0.1", 50000))
                        .header("access-key", ACCESS_KEY)
                        .header("nonce", NONCE)
                        .header("timestamp", timestamp)
                        .header("sign", sign)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(BODY_JSON);
        // 直接装配一个使用自定义响应的 exchange：MockServerWebExchange 的响应只有在有人订阅 getBody() 时才真正"写出"，
        // 无法用来断言"分片在下游结束前已写给客户端"
        return new DefaultServerWebExchange(
                request,
                underlyingResponse,
                new DefaultWebSessionManager(),
                ServerCodecConfigurer.create(),
                new AcceptHeaderLocaleContextResolver());
    }

    private static DataBuffer buffer(String content) {
        return DefaultDataBufferFactory.sharedInstance.wrap(
                content.getBytes(StandardCharsets.UTF_8));
    }

    private static String asText(DataBuffer buffer) {
        byte[] bytes = new byte[buffer.readableByteCount()];
        buffer.read(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
