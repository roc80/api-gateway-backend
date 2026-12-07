package com.zl.mjga.service;

import java.security.SecureRandom;
import java.util.Base64;
import org.jooq.generated.api_gateway.tables.pojos.User;
import org.springframework.stereotype.Component;

/**
 * 生成用户经网关调用所需的 accessKey / secretKey。
 *
 * <p>注册流程与管理员创建用户必须产出同一种凭证，否则一边能调网关一边不能。
 *
 * @author roc
 * @since 2026/12/5
 */
@Component
public class AccessKeyGenerator {

    private final SecureRandom random = new SecureRandom();

    /** 为用户生成 accessKey 与 secretKey（应在持久化之前调用） */
    public void applyTo(User user) {
        user.setAccessKey(base64Url(20));
        user.setSecretKey(base64Url(32));
    }

    private String base64Url(int bytes) {
        byte[] raw = new byte[bytes];
        random.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }
}
