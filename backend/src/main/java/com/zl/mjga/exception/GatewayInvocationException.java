package com.zl.mjga.exception;

import lombok.Getter;
import org.springframework.http.HttpStatusCode;

/**
 * 经网关调用接口失败：网关（或其下游）返回了非 2xx，或者请求根本没有得到应答。
 *
 * <p>它与 backend 自身的处理失败是两回事，不能落进兜底的 500：需要把"上游返回了什么"带给调用方。
 *
 * @author roc
 * @since 2026/12/4
 */
@Getter
public class GatewayInvocationException extends RuntimeException {

    @java.io.Serial private static final long serialVersionUID = 1L;

    /** 上游应答的状态码；请求没有得到任何应答（连接失败、读超时）时为 null */
    private final HttpStatusCode upstreamStatus;

    /** 上游应答体；没有应答时为失败原因 */
    private final String upstreamBody;

    public GatewayInvocationException(
            HttpStatusCode upstreamStatus, String upstreamBody, Throwable cause) {
        super(
                upstreamStatus == null
                        ? "gateway unreachable: " + upstreamBody
                        : "gateway responded " + upstreamStatus.value() + ": " + upstreamBody,
                cause);
        this.upstreamStatus = upstreamStatus;
        this.upstreamBody = upstreamBody;
    }

    /** 请求是否得到了上游的应答 */
    public boolean isAnswered() {
        return upstreamStatus != null;
    }
}
