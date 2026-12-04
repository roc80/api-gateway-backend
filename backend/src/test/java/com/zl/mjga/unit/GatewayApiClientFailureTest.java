package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.zl.mjga.client.GatewayApiClient;
import com.zl.mjga.client.GatewayApiClientProperties;
import com.zl.mjga.exception.GatewayInvocationException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * 网关调用客户端的失败路径测试：上游非 2xx 或不可达时，要把"上游返回了什么"带出来，而不是抛出裸的 RestClient 异常
 *
 * @author roc
 * @since 2026/12/4
 */
class GatewayApiClientFailureTest {

    private static final String BODY_JSON = "{\"username\":\"dave\"}";

    private HttpServer server;

    private String gatewayBaseUrl;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(
                "/api/rejected", exchange -> respond(exchange, 403, "{\"msg\":\"forbidden\"}"));
        server.createContext(
                "/api/broken", exchange -> respond(exchange, 503, "{\"msg\":\"unavailable\"}"));
        server.start();
        gatewayBaseUrl =
                "http://"
                        + server.getAddress().getAddress().getHostAddress()
                        + ":"
                        + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void postForBody_whenGatewayRejects_shouldCarryUpstreamStatusAndBody() {
        // 网关拒绝（如接口未启用被 404、签名过期 408、调用方被禁用 403）
        assertThatThrownBy(
                        () ->
                                clientFor(gatewayBaseUrl)
                                        .postForBody("/api/rejected", BODY_JSON, "ak", "sk"))
                .isInstanceOf(GatewayInvocationException.class)
                .satisfies(
                        thrown -> {
                            GatewayInvocationException ex = (GatewayInvocationException) thrown;
                            assertThat(ex.isAnswered()).isTrue();
                            assertThat(ex.getUpstreamStatus().value()).isEqualTo(403);
                            assertThat(ex.getUpstreamBody()).isEqualTo("{\"msg\":\"forbidden\"}");
                        });
    }

    @Test
    void postForBody_whenUpstreamReturnsServerError_shouldCarryUpstreamStatus() {
        assertThatThrownBy(
                        () ->
                                clientFor(gatewayBaseUrl)
                                        .postForBody("/api/broken", BODY_JSON, "ak", "sk"))
                .isInstanceOf(GatewayInvocationException.class)
                .satisfies(
                        thrown -> {
                            GatewayInvocationException ex = (GatewayInvocationException) thrown;
                            assertThat(ex.getUpstreamStatus().value()).isEqualTo(503);
                            assertThat(ex.getUpstreamBody()).isEqualTo("{\"msg\":\"unavailable\"}");
                        });
    }

    @Test
    void postForBody_whenGatewayUnreachable_shouldReportThatNoAnswerWasReceived() {
        // 端口 1 上没有服务：连接被拒绝，请求没有得到任何应答
        assertThatThrownBy(
                        () ->
                                clientFor("http://127.0.0.1:1")
                                        .postForBody("/api/name", BODY_JSON, "ak", "sk"))
                .isInstanceOf(GatewayInvocationException.class)
                .satisfies(
                        thrown ->
                                assertThat(((GatewayInvocationException) thrown).isAnswered())
                                        .isFalse());
    }

    private static GatewayApiClient clientFor(String baseUrl) {
        return new GatewayApiClient(
                new GatewayApiClientProperties(
                        baseUrl, Duration.ofSeconds(3), Duration.ofSeconds(3)),
                RestClient.builder());
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        exchange.getRequestBody().readAllBytes();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
