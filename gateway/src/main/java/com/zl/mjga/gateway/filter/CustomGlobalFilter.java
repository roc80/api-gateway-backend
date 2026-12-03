package com.zl.mjga.gateway.filter;

import com.roc.api.dto.InterfaceCallReport;
import com.roc.api.dto.InvokeTargetInfo;
import com.roc.api.dto.UserAuthInfo;
import com.roc.contract.ApiResponse;
import com.roc.contract.SignUtil;
import com.zl.mjga.gateway.auth.constant.ApiSignConstant;
import com.zl.mjga.gateway.auth.service.InterfaceCallReporter;
import com.zl.mjga.gateway.auth.service.InterfaceTargetProvider;
import com.zl.mjga.gateway.auth.service.NonceService;
import com.zl.mjga.gateway.auth.service.UserAuthProvider;
import com.zl.mjga.gateway.auth.util.IPUtil;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import lombok.AllArgsConstructor;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * @author roc
 */
@Order(-100)
@Component
@Slf4j
@AllArgsConstructor
public class CustomGlobalFilter implements GlobalFilter {

    /** 网关接收请求的时间戳属性键，用于埋点计算耗时 */
    private static final String START_TIME_ATTR = "gatewayStartTime";

    private final NonceService nonceService;

    private final UserAuthProvider userAuthProvider;

    private final InterfaceTargetProvider interfaceTargetProvider;

    private final InterfaceCallReporter interfaceCallReporter;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String requestId = java.util.UUID.randomUUID().toString().substring(0, 8);
        exchange.getAttributes().put("requestId", requestId);
        exchange.getAttributes().put(START_TIME_ATTR, System.currentTimeMillis());

        log.info("[{}] >>> CustomGlobalFilter.filter START", requestId);
        ServerHttpRequest originalRequest = exchange.getRequest();

        logRequest(originalRequest, requestId);
        if (!isInWhiteList(originalRequest)) {
            log.warn("[{}] IP NOT in whitelist, returning FORBIDDEN", requestId);
            return requestError(exchange, requestId, HttpStatus.FORBIDDEN);
        }

        return processRequest(exchange, chain, requestId, originalRequest);
    }

    private Mono<Void> processRequest(
            ServerWebExchange exchange,
            GatewayFilterChain chain,
            String requestId,
            ServerHttpRequest request) {
        RequestHeaders headers = extractHeaders(request);
        HttpStatus rejection = validateSignHeaders(headers);
        if (rejection != null) {
            log.warn(
                    "[{}] Rejecting request with invalid timestamp '{}', returning {}",
                    requestId,
                    headers.timestamp(),
                    rejection);
            return requestError(exchange, requestId, rejection);
        }
        boolean hasBody = isRequestBodyMethod(request.getMethod().name());
        if (hasBody) {
            return processWithBody(exchange, chain, requestId, headers);
        } else {
            return processWithoutBody(exchange, chain, requestId, headers);
        }
    }

    private Mono<Void> processWithBody(
            ServerWebExchange exchange,
            GatewayFilterChain chain,
            String requestId,
            RequestHeaders headers) {
        if ("0".equals(headers.contentLength)) {
            log.warn("[{}] [EMPTY-CONTENT] POST request with Content-Length=0", requestId);
            return requestError(exchange, requestId, HttpStatus.FORBIDDEN);
        }

        return DataBufferUtils.join(exchange.getRequest().getBody())
                .flatMap(
                        dataBuffer -> {
                            byte[] bytes = new byte[dataBuffer.readableByteCount()];
                            dataBuffer.read(bytes);
                            DataBufferUtils.release(dataBuffer);

                            String bodyJson = new String(bytes, StandardCharsets.UTF_8);
                            log.info("[{}] [HAS-BODY] Request body: {}", requestId, bodyJson);

                            return authenticateAndForward(
                                    headers, bodyJson, exchange, chain, requestId, bytes);
                        })
                .doOnError(error -> log.error("[{}] ERROR in processWithBody", requestId, error));
    }

    private Mono<Void> processWithoutBody(
            ServerWebExchange exchange,
            GatewayFilterChain chain,
            String requestId,
            RequestHeaders headers) {
        return authenticateAndForward(headers, "", exchange, chain, requestId, null);
    }

    private Mono<Void> authenticateAndForward(
            RequestHeaders headers,
            String bodyJson,
            ServerWebExchange exchange,
            GatewayFilterChain chain,
            String requestId,
            byte[] bodyBytes) {
        // 时间戳的格式与有效期已在 processRequest 中预检（validateSignHeaders）
        // 按 ak 查询调用方认证信息（sk + 启用状态），替代原先硬编码的 secretKey
        return userAuthProvider
                .getAuthByAccessKey(headers.accessKey)
                .switchIfEmpty(Mono.error(new UnknownAccessKeyException(headers.accessKey)))
                .flatMap(
                        auth -> {
                            if (!Boolean.TRUE.equals(auth.getEnabled())) {
                                log.warn(
                                        "[{}] User {} is disabled, rejecting",
                                        requestId,
                                        auth.getUsername());
                                return requestError(exchange, requestId, HttpStatus.FORBIDDEN);
                            }
                            return verifyAndForward(
                                    headers, auth, bodyJson, exchange, chain, requestId, bodyBytes);
                        })
                .onErrorResume(
                        error -> {
                            if (error instanceof UnknownAccessKeyException) {
                                log.warn(
                                        "[{}] Unknown accessKey: {}", requestId, headers.accessKey);
                                return requestError(exchange, requestId, HttpStatus.FORBIDDEN);
                            }
                            if (error instanceof UnknownInterfaceException) {
                                log.warn(
                                        "[{}] Interface not registered or not invokable: {}",
                                        requestId,
                                        error.getMessage());
                                return requestError(exchange, requestId, HttpStatus.NOT_FOUND);
                            }
                            log.error("[{}] Failed to authenticate caller", requestId, error);
                            return requestError(
                                    exchange, requestId, HttpStatus.SERVICE_UNAVAILABLE);
                        });
    }

    private Mono<Void> verifyAndForward(
            RequestHeaders headers,
            UserAuthInfo auth,
            String bodyJson,
            ServerWebExchange exchange,
            GatewayFilterChain chain,
            String requestId,
            byte[] bodyBytes) {
        return nonceService
                .verifyAndRecordNonce(headers.nonce)
                .flatMap(
                        nonceValid -> {
                            if (!nonceValid) {
                                log.warn(
                                        "[{}] Duplicate nonce detected: {}",
                                        requestId,
                                        headers.nonce);
                                return requestError(exchange, requestId, HttpStatus.FORBIDDEN);
                            }
                            ApiResponse authResult =
                                    verifySign(
                                            headers.accessKey,
                                            auth.getSecretKey(),
                                            headers.sign,
                                            headers.nonce,
                                            headers.timestamp,
                                            bodyJson,
                                            requestId);
                            if (!authResult.isSuccess()) {
                                log.warn(
                                        "[{}] Authentication failed: {}",
                                        requestId,
                                        authResult.getMessage());
                                return requestError(exchange, requestId, HttpStatus.FORBIDDEN);
                            }
                            log.info(
                                    "[{}] Authentication SUCCESS, checking invoke target",
                                    requestId);
                            String httpMethod = exchange.getRequest().getMethod().name();
                            String path = exchange.getRequest().getURI().getPath();
                            // 接口存在性校验：仅转发已注册、已审核启用且允许调用的接口
                            return interfaceTargetProvider
                                    .getInvokeTarget(httpMethod, path)
                                    .switchIfEmpty(
                                            Mono.error(
                                                    new UnknownInterfaceException(
                                                            httpMethod + " " + path)))
                                    .flatMap(
                                            target ->
                                                    forward(
                                                            exchange, chain, requestId, bodyBytes,
                                                            auth, target, bodyJson));
                        });
    }

    /** 装饰请求/响应并转发下游，响应完成后异步上报调用埋点 */
    private Mono<Void> forward(
            ServerWebExchange exchange,
            GatewayFilterChain chain,
            String requestId,
            byte[] bodyBytes,
            UserAuthInfo callerAuth,
            InvokeTargetInfo target,
            String bodyJson) {
        // 装饰响应对象，用于记录响应日志；同时捕获响应体供埋点上报
        AtomicReference<String> capturedResponseBody = new AtomicReference<>();
        ServerHttpResponse decoratedResponse =
                new ServerHttpResponseDecorator(exchange.getResponse()) {
                    @Override
                    @NonNull public Mono<Void> writeWith(@NonNull Publisher<? extends DataBuffer> body) {
                        if (body instanceof Flux<? extends DataBuffer> fluxBody) {
                            return super.writeWith(
                                    fluxBody.buffer()
                                            .map(
                                                    dataBuffers -> {
                                                        DataBufferFactory bufferFactory =
                                                                bufferFactory();
                                                        DataBuffer join =
                                                                bufferFactory.join(dataBuffers);
                                                        byte[] content =
                                                                new byte[join.readableByteCount()];
                                                        join.read(content);
                                                        DataBufferUtils.release(join);
                                                        String responseBody =
                                                                new String(
                                                                        content,
                                                                        StandardCharsets.UTF_8);
                                                        capturedResponseBody.set(responseBody);
                                                        log.info(
                                                                "[{}] Response:"
                                                                        + " status={},"
                                                                        + " body={}",
                                                                requestId,
                                                                getStatusCode(),
                                                                responseBody);
                                                        return bufferFactory.wrap(content);
                                                    }));
                        }
                        return super.writeWith(body);
                    }
                };

        Mono<Void> forwardMono =
                (bodyBytes != null)
                        ? chain.filter(
                                exchange.mutate()
                                        .request(decoratedRequest(exchange, bodyBytes))
                                        .response(decoratedResponse)
                                        .build())
                        : chain.filter(exchange.mutate().response(decoratedResponse).build());
        // 网关侧调用埋点：转发结束后（成功/失败/取消均计入）异步上报真实状态码与耗时
        return forwardMono.doFinally(
                signal ->
                        reportCall(
                                exchange,
                                requestId,
                                callerAuth,
                                target,
                                bodyJson,
                                capturedResponseBody.get()));
    }

    /** 装饰请求体，防止下游读不到请求体 */
    private ServerHttpRequest decoratedRequest(ServerWebExchange exchange, byte[] bodyBytes) {
        return new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override
            @NonNull public Flux<DataBuffer> getBody() {
                return Flux.just(
                        // response和request的BufferFactory共享
                        exchange.getResponse().bufferFactory().wrap(bodyBytes));
            }
        };
    }

    /** 构造并异步上报一次接口调用埋点，失败不影响响应 */
    private void reportCall(
            ServerWebExchange exchange,
            String requestId,
            UserAuthInfo callerAuth,
            InvokeTargetInfo target,
            String bodyJson,
            String responseBody) {
        Object startTimeAttr = exchange.getAttributes().get(START_TIME_ATTR);
        long startTime = startTimeAttr instanceof Long value ? value : System.currentTimeMillis();
        HttpStatusCode status = exchange.getResponse().getStatusCode();
        Integer statusCode = status != null ? status.value() : null;
        Boolean success = statusCode != null ? statusCode >= 200 && statusCode < 300 : null;
        int durationMs = (int) Math.max(0, System.currentTimeMillis() - startTime);
        InterfaceCallReport report =
                new InterfaceCallReport(
                        target.getApiId(),
                        target.getVersionId(),
                        callerAuth.getUsername(),
                        bodyJson,
                        responseBody,
                        statusCode,
                        success,
                        durationMs);
        log.info(
                "[{}] Reporting interface call: apiId={}, caller={}, status={}, durationMs={}",
                requestId,
                report.getApiId(),
                report.getCaller(),
                statusCode,
                durationMs);
        interfaceCallReporter.report(report).subscribe();
    }

    private RequestHeaders extractHeaders(ServerHttpRequest request) {
        HttpHeaders headers = request.getHeaders();
        return new RequestHeaders(
                headers.getFirst("nonce"),
                headers.getFirst("timestamp"),
                headers.getFirst("sign"),
                headers.getFirst("access-key"),
                headers.getFirst("Content-Length"));
    }

    /**
     * 签名头预检。放在读取请求体、查询调用方之前，格式不合法的请求不应消耗任何后端资源。
     *
     * <p>时间戳除了"不能太旧"，还必须"不能太超前"。防重放依赖 nonce 记录，而 nonce 记录只保留一个有效窗口；
     * 如果对未来的时间戳不设下限，那么一个时间戳为遥远未来的请求，其签名在 nonce 记录过期之后依然有效， 可以被原样重放，防重放形同虚设。这里只容忍一个很小的时钟偏移量。
     *
     * @return 需要拒绝时返回应写出的状态码；合法时返回 null
     */
    private static HttpStatus validateSignHeaders(RequestHeaders headers) {
        final long requestTime;
        try {
            requestTime = Long.parseLong(headers.timestamp());
        } catch (NumberFormatException e) {
            // timestamp 缺失或非数字
            return HttpStatus.BAD_REQUEST;
        }
        long timeDiff = System.currentTimeMillis() - requestTime;
        long validMs = ApiSignConstant.REQUEST_VALID_MINUTES * 60 * 1000;
        if (timeDiff > validMs || -timeDiff > ApiSignConstant.CLOCK_SKEW_SECONDS * 1000L) {
            return HttpStatus.REQUEST_TIMEOUT;
        }
        return null;
    }

    /**
     * 验签
     *
     * @param accessKey 用户ak
     * @param secretKey 用户sk
     * @param sign 请求头 sign 防篡改
     * @param nonce 请求头 nonce 防重放
     * @param timestamp 请求头 timestamp 防止nonce池过大，定义请求有效期
     * @param bodyJson 请求体 JSON字符串
     * @param requestId 请求id 用于请求traceId
     * @return 封装的验签结果
     */
    private ApiResponse verifySign(
            String accessKey,
            String secretKey,
            String sign,
            String nonce,
            String timestamp,
            String bodyJson,
            String requestId) {
        log.debug(
                "[{}] Authenticating: accessKey={}, nonce={}, timestamp={}, bodyLength={}",
                requestId,
                accessKey,
                nonce,
                timestamp,
                bodyJson.length());
        String expectedSign =
                SignUtil.genSignString(accessKey, nonce, timestamp, secretKey, bodyJson);
        if (!expectedSign.equals(sign)) {
            log.warn("[{}] Sign mismatch: expected={}, got={}", requestId, expectedSign, sign);
            return ApiResponse.fail("验签失败");
        }
        log.debug("[{}] Sign verified successfully", requestId);
        return ApiResponse.success(null);
    }

    private Mono<Void> requestError(
            ServerWebExchange exchange, String requestId, HttpStatus responseCode) {
        log.warn("[{}] Returning {}", requestId, responseCode);
        exchange.getResponse().setStatusCode(responseCode);
        return exchange.getResponse().setComplete();
    }

    /** 记录请求日志 */
    private void logRequest(ServerHttpRequest request, String requestId) {
        log.info(
                "[{}] Request: {} {} from {}",
                requestId,
                request.getMethod(),
                request.getURI().getPath(),
                IPUtil.getClientIp(request));
    }

    private boolean isRequestBodyMethod(String method) {
        return "POST".equals(method) || "PUT".equals(method) || "PATCH".equals(method);
    }

    /** 请求源IP白名单校验 */
    private boolean isInWhiteList(ServerHttpRequest request) {
        String clientIp = IPUtil.getClientIp(request);
        log.debug("Checking IP: {}", clientIp);
        List<String> ipWhitelist = Arrays.asList("127.0.0.1", "0:0:0:0:0:0:0:1", "::1");
        return ipWhitelist.contains(clientIp);
    }

    private record RequestHeaders(
            String nonce, String timestamp, String sign, String accessKey, String contentLength) {}

    /** accessKey 在用户表中不存在，用于在响应式链路中区分"未知调用方"与系统错误 */
    private static final class UnknownAccessKeyException extends RuntimeException {
        private UnknownAccessKeyException(String accessKey) {
            super("unknown accessKey: " + accessKey);
        }
    }

    /** 请求对应的接口未注册、未审核启用或不允许调用 */
    private static final class UnknownInterfaceException extends RuntimeException {
        private UnknownInterfaceException(String target) {
            super("interface not registered or not invokable: " + target);
        }
    }
}
