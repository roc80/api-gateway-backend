package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.zl.mjga.client.GatewayApiClient;
import com.zl.mjga.client.GatewayApiClientProperties;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClient;

/**
 * 网关调用客户端的出口防护测试：接口路径只能是在网关站内，带签名的请求不能被发到别的主机
 *
 * @author roc
 * @since 2026/12/5
 */
class GatewayApiClientPathGuardTest {

    private HttpServer server;

    private final AtomicInteger requestsReceived = new AtomicInteger();

    private GatewayApiClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    requestsReceived.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();
                    exchange.sendResponseHeaders(200, 2);
                    exchange.getResponseBody().write("{}".getBytes());
                    exchange.close();
                });
        server.start();
        baseUrlPort = server.getAddress().getPort();
        // 故意把 baseUrl 指向一个没有服务的端口：如果某个路径能让请求"离开"网关地址，下面的用例能直接看出来
        client =
                new GatewayApiClient(
                        new GatewayApiClientProperties(
                                "http://127.0.0.1:1", Duration.ofSeconds(2), Duration.ofSeconds(2)),
                        RestClient.builder());
    }

    private int baseUrlPort;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "//evil/api",
                "http://evil/api",
                "https://evil/api",
                "api/name",
                "",
                "///evil/api"
            })
    void postForBody_givenPathOutsideGatewaySite_shouldBeRejectedBeforeSending(String apiPath) {
        // 这里不真正连接外部主机，只验证请求在发出前就被拒绝
        assertThatThrownBy(() -> client.postForBody(apiPath, "{}", "ak", "sk"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("站内相对路径");

        assertThat(requestsReceived.get()).isZero();
    }

    @Test
    void postForBody_givenLegacyPathWithDots_shouldStillBeSentToGateway() {
        // 出口防护只拦"会离开网关"的写法：早先由管理员存入、带点号的合法路径不能被误拦
        assertThatThrownBy(() -> client.postForBody("/api/v1.0/name", "{}", "ak", "sk"))
                .isNotInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void getForBody_givenNetworkPathReferencePointingAtThisHost_shouldBeRejected() {
        // "//127.0.0.1:port/x" 会让 RestClient 丢掉 baseUrl、直连本机这台服务器：没有防护时它会收到请求
        String networkPathReference = "//127.0.0.1:" + baseUrlPort + "/steal";

        assertThatThrownBy(() -> client.getForBody(networkPathReference, "ak", "sk"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(requestsReceived.get()).isZero();
    }
}
