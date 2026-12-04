package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.zl.mjga.exception.GatewayInvocationException;
import com.zl.mjga.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;

/**
 * 经网关调用失败时的 HTTP 映射测试：上游的问题不能表现成 backend 自己的 500
 *
 * @author roc
 * @since 2026/12/4
 */
class GlobalExceptionHandlerGatewayInvocationTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    private final WebRequest request = new ServletWebRequest(new MockHttpServletRequest());

    @Test
    void givenUpstreamClientError_shouldReturn400WithUpstreamStatus() {
        // 网关只写状态码不写响应体
        ResponseEntity<Object> response =
                handler.handleGatewayInvocation(
                        new GatewayInvocationException(HttpStatus.NOT_FOUND, "", null), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((ProblemDetail) response.getBody()).getDetail()).isEqualTo("调用失败，网关返回 404");
    }

    @Test
    void givenUpstreamClientErrorWithBody_shouldReturnUpstreamBodyExcerpt() {
        ResponseEntity<Object> response =
                handler.handleGatewayInvocation(
                        new GatewayInvocationException(
                                HttpStatus.BAD_REQUEST, "{\"error\":\"bad request\"}", null),
                        request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((ProblemDetail) response.getBody()).getDetail())
                .isEqualTo("调用失败，网关返回 400：{\"error\":\"bad request\"}");
    }

    @Test
    void givenUpstreamServerError_shouldReturn502() {
        ResponseEntity<Object> response =
                handler.handleGatewayInvocation(
                        new GatewayInvocationException(
                                HttpStatus.SERVICE_UNAVAILABLE, "{\"msg\":\"unavailable\"}", null),
                        request);

        // 上游故障：属于网关/下游的问题，用 502 而不是暗示 backend 自身出错的 500
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(((ProblemDetail) response.getBody()).getDetail())
                .isEqualTo("调用失败，网关返回 503：{\"msg\":\"unavailable\"}");
    }

    @Test
    void givenNoAnswerFromGateway_shouldReturn502WithRetryHint() {
        ResponseEntity<Object> response =
                handler.handleGatewayInvocation(
                        new GatewayInvocationException(null, "Connection refused", null), request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(((ProblemDetail) response.getBody()).getDetail()).isEqualTo("网关暂时不可用，请稍后重试");
    }

    @Test
    void givenHugeUpstreamBody_shouldTruncateExcerpt() {
        String hugeBody = "x".repeat(5000);

        ResponseEntity<Object> response =
                handler.handleGatewayInvocation(
                        new GatewayInvocationException(HttpStatus.BAD_REQUEST, hugeBody, null),
                        request);

        assertThat(((ProblemDetail) response.getBody()).getDetail()).hasSizeLessThan(600);
    }
}
