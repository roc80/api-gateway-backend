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
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.reactivestreams.Publisher;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * @author roc
 */
@Order(-100)
@Component
@Slf4j
@RequiredArgsConstructor
public class CustomGlobalFilter implements GlobalFilter {

    /** 网关接收请求的时间戳属性键，用于埋点计算耗时 */
    private static final String START_TIME_ATTR = "gatewayStartTime";

    /** 每个响应最多保留多少字节用于日志与埋点。捕获是为了排查问题，不是为了搬运响应体； 设上限可以保证同时进行的响应再多，网关为捕获付出的内存也是有限的。 */
    static final int MAX_CAPTURED_BODY_BYTES = 256 * 1024;

    private final NonceService nonceService;

    private final UserAuthProvider userAuthProvider;

    private final InterfaceTargetProvider interfaceTargetProvider;

    private final InterfaceCallReporter interfaceCallReporter;

    /** 请求体大小上限的缺省值（KB） */
    private static final int DEFAULT_MAX_BODY_BYTES_KB = 256;

    /**
     * 请求体大小上限，配置项 gateway.request.max-body-bytes（支持 256KB 这类写法）。
     *
     * <p>签名覆盖请求体，网关必须把请求体完整读入内存才能验签，因此必须有上限。
     *
     * <p>字段带初始值：由 Spring 创建时配置会覆盖它；不经 Spring 直接构造（如单元测试）时取缺省值， 不必感知这个设置。
     */
    @Value("${gateway.request.max-body-bytes:" + DEFAULT_MAX_BODY_BYTES_KB + "KB}")
    private DataSize maxBodyBytes = DataSize.ofKilobytes(DEFAULT_MAX_BODY_BYTES_KB);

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
        // 签名覆盖请求体，必须把请求体完整读入内存才能验签，因此必须有上限：否则一个超大上传就能把网关的堆打满
        int maxBodyBytes = (int) Math.min(Integer.MAX_VALUE, this.maxBodyBytes.toBytes());
        return DataBufferUtils.join(exchange.getRequest().getBody(), maxBodyBytes)
                .map(CustomGlobalFilter::toBytes)
                // 空请求体（例如 chunked 编码的空 POST）不会发出任何元素。这里要按空字符串继续走认证并转发：
                // 原先直接跳过 flatMap，链路"空完成"，既不转发也不应答，调用方得到一个 200 空响应
                .defaultIfEmpty(new byte[0])
                .flatMap(
                        bytes -> {
                            String bodyJson = new String(bytes, StandardCharsets.UTF_8);
                            log.info("[{}] [HAS-BODY] Request body: {}", requestId, bodyJson);

                            return authenticateAndForward(
                                    headers,
                                    bodyJson,
                                    exchange,
                                    chain,
                                    requestId,
                                    bytes.length == 0 ? null : bytes);
                        })
                .onErrorResume(
                        DataBufferLimitException.class,
                        error -> {
                            log.warn(
                                    "[{}] Request body exceeds {} bytes, returning {}",
                                    requestId,
                                    maxBodyBytes,
                                    HttpStatus.PAYLOAD_TOO_LARGE);
                            return requestError(exchange, requestId, HttpStatus.PAYLOAD_TOO_LARGE);
                        })
                .doOnError(error -> log.error("[{}] ERROR in processWithBody", requestId, error));
    }

    private static byte[] toBytes(DataBuffer dataBuffer) {
        byte[] bytes = new byte[dataBuffer.readableByteCount()];
        dataBuffer.read(bytes);
        DataBufferUtils.release(dataBuffer);
        return bytes;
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
        long requestTime = Long.parseLong(headers.timestamp);
        long timeDiff = System.currentTimeMillis() - requestTime;
        long expiredMs = ApiSignConstant.REQUEST_VALID_MINUTES * 60 * 1000;
        if (timeDiff > expiredMs) {
            log.warn("[{}] Request expired: {}ms > {}ms", requestId, timeDiff, expiredMs);
            return requestError(exchange, requestId, HttpStatus.REQUEST_TIMEOUT);
        }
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
        // 捕获响应体供日志与埋点使用。必须边到边地"偷看"每个分片：原来的做法是 buffer() 攒齐全部响应再一次性下发，
        // SSE 等流式响应会被攒到结束才输出，大响应也会整体进堆且没有任何上限
        BoundedBodyCapture responseCapture = new BoundedBodyCapture(MAX_CAPTURED_BODY_BYTES);
        ServerHttpResponse decoratedResponse =
                new ServerHttpResponseDecorator(exchange.getResponse()) {
                    @Override
                    @NonNull public Mono<Void> writeWith(@NonNull Publisher<? extends DataBuffer> body) {
                        if (body instanceof Flux<? extends DataBuffer> fluxBody) {
                            return super.writeWith(
                                    fluxBody.doOnNext(responseCapture::capture)
                                            .doFinally(
                                                    signal ->
                                                            log.info(
                                                                    "[{}] Response:"
                                                                            + " status={},"
                                                                            + " body={}",
                                                                    requestId,
                                                                    getStatusCode(),
                                                                    responseCapture)));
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
                                responseCapture.content()));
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
                headers.getFirst("access-key"));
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
        if (timestamp == null || timestamp.isEmpty()) {
            log.warn("[{}] Timestamp is null or empty", requestId);
            return ApiResponse.fail("Header: timestamp must not be null or empty");
        }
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

    private record RequestHeaders(String nonce, String timestamp, String sign, String accessKey) {}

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
