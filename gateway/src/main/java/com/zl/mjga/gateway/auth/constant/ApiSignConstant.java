package com.zl.mjga.gateway.auth.constant;

/**
 * @author roc
 * @since 2026/2/26 8:34
 */
public class ApiSignConstant {
    /** 请求时间戳距离当前时间的最大值（分钟），超过即视为过期 */
    public static final Long REQUEST_VALID_MINUTES = 5L;

    /** 容忍的客户端时钟偏移（秒）：客户端略快于网关时不应该被直接拒绝 */
    public static final long CLOCK_SKEW_SECONDS = 60L;

    /**
     * nonce 防重放记录的保留时长（秒）。
     *
     * <p>必须覆盖"有效窗口 + 时钟偏移"的整个区间：一个时间戳略超前的请求，其签名在整个区间内都有效， nonce 记录若提前过期，就可以在该区间内被原样重放。
     */
    public static final long NONCE_TTL_SECONDS = REQUEST_VALID_MINUTES * 60 + CLOCK_SKEW_SECONDS;
}
