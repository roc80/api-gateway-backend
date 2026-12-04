package com.zl.mjga.exception;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.lang.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    @SuppressWarnings("NullableProblems")
    @Override
    @Nullable public ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        log.error("MethodArgumentNotValidException Handled  ===> ", ex);
        ErrorResponseException errorResponseException =
                new ErrorResponseException(
                        status,
                        ProblemDetail.forStatusAndDetail(status, ex.getMessage()),
                        ex.getCause());
        return handleExceptionInternal(
                errorResponseException,
                errorResponseException.getBody(),
                errorResponseException.getHeaders(),
                errorResponseException.getStatusCode(),
                request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            @NonNull HttpMessageNotReadableException ex,
            @NonNull HttpHeaders headers,
            @NonNull HttpStatusCode status,
            @NonNull WebRequest request) {
        log.error("HttpMessageNotReadableException Handled  ===> ", ex);
        ErrorResponseException exception =
                new ErrorResponseException(
                        status,
                        ProblemDetail.forStatusAndDetail(status, ex.getMessage()),
                        ex.getCause());
        return handleExceptionInternal(
                exception,
                exception.getBody(),
                exception.getHeaders(),
                exception.getStatusCode(),
                request);
    }

    // ======================下面需要手动指定异常处理逻辑，上面扩展父类逻辑===================================================

    @ExceptionHandler(
            value = {IllegalArgumentException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Object> handleBadRequestException(Exception ex, WebRequest request) {
        log.error("Bad Request Handled  ===> ", ex);
        ErrorResponseException errorResponseException =
                new ErrorResponseException(
                        HttpStatus.BAD_REQUEST,
                        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage()),
                        ex.getCause());
        return handleExceptionInternal(
                errorResponseException,
                errorResponseException.getBody(),
                errorResponseException.getHeaders(),
                errorResponseException.getStatusCode(),
                request);
    }

    @ExceptionHandler(value = {BusinessException.class})
    public ResponseEntity<Object> handleBusinessException(
            BusinessException ex, WebRequest request) {
        log.error("Business Error Handled  ===> ", ex);
        ErrorResponseException errorResponseException =
                new ErrorResponseException(
                        HttpStatus.BAD_REQUEST,
                        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage()),
                        ex.getCause());
        return handleExceptionInternal(
                errorResponseException,
                errorResponseException.getBody(),
                errorResponseException.getHeaders(),
                errorResponseException.getStatusCode(),
                request);
    }

    @ExceptionHandler(value = {RequestRejectedException.class})
    public ResponseEntity<Object> handleRequestRejectedException(
            RequestRejectedException ex, WebRequest request) {
        log.error("RequestRejectedException Handled  ===> ", ex);
        ErrorResponseException errorResponseException =
                new ErrorResponseException(
                        HttpStatus.BAD_REQUEST,
                        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage()),
                        ex.getCause());
        return handleExceptionInternal(
                errorResponseException,
                errorResponseException.getBody(),
                errorResponseException.getHeaders(),
                errorResponseException.getStatusCode(),
                request);
    }

    @ExceptionHandler(value = {AccessDeniedException.class})
    public ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex) {
        throw ex;
    }

    /** 响应体摘录的最大长度：只为定位问题，不搬运上游的完整响应 */
    private static final int UPSTREAM_BODY_EXCERPT_LIMIT = 500;

    /**
     * 经网关调用失败。这是上游的问题而不是 backend 自身出错，不能落进兜底的 500： 那会让调用方以为是我们服务端崩了，却看不到真正的原因（接口未启用被网关 404、签名过期
     * 408、网关不可达……）。
     */
    @ExceptionHandler(value = {GatewayInvocationException.class})
    public ResponseEntity<Object> handleGatewayInvocation(
            GatewayInvocationException ex, WebRequest request) {
        HttpStatusCode upstreamStatus = ex.getUpstreamStatus();
        // 没有应答，或上游 5xx：上游故障 → 502；上游 4xx：这次调用的入参或状态有问题 → 400
        HttpStatus status =
                upstreamStatus == null || upstreamStatus.is5xxServerError()
                        ? HttpStatus.BAD_GATEWAY
                        : HttpStatus.BAD_REQUEST;
        log.warn(
                "Gateway invocation failed Handled  ===> upstream status: {}, body: {}",
                upstreamStatus,
                StringUtils.abbreviate(ex.getUpstreamBody(), UPSTREAM_BODY_EXCERPT_LIMIT));
        ErrorResponseException errorResponseException =
                new ErrorResponseException(
                        status,
                        ProblemDetail.forStatusAndDetail(status, describeGatewayFailure(ex)),
                        ex.getCause());
        return handleExceptionInternal(
                errorResponseException,
                errorResponseException.getBody(),
                errorResponseException.getHeaders(),
                errorResponseException.getStatusCode(),
                request);
    }

    private static String describeGatewayFailure(GatewayInvocationException ex) {
        if (!ex.isAnswered()) {
            return "网关暂时不可用，请稍后重试";
        }
        String detail = "调用失败，网关返回 " + ex.getUpstreamStatus().value();
        if (StringUtils.isNotBlank(ex.getUpstreamBody())) {
            detail +=
                    "：" + StringUtils.abbreviate(ex.getUpstreamBody(), UPSTREAM_BODY_EXCERPT_LIMIT);
        }
        return detail;
    }

    @ExceptionHandler(value = {Throwable.class})
    public ResponseEntity<Object> handleException(Throwable ex, WebRequest request) {
        log.error("System Error Handled  ===> ", ex);
        ErrorResponseException errorResponseException =
                new ErrorResponseException(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        ProblemDetail.forStatusAndDetail(
                                HttpStatus.INTERNAL_SERVER_ERROR, "System Error"),
                        ex.getCause());
        return handleExceptionInternal(
                errorResponseException,
                errorResponseException.getBody(),
                errorResponseException.getHeaders(),
                errorResponseException.getStatusCode(),
                request);
    }
}
