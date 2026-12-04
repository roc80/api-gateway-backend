package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.zl.mjga.dto.api.InterfaceRouteRules;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 接口路径格式规则测试：网关按字面值匹配路径，且路径必须留在站内
 *
 * @author roc
 * @since 2026/12/5
 */
class InterfaceRouteRulesTest {

    @ParameterizedTest
    @ValueSource(strings = {"/api/name", "/api/user-echo", "/a/b_c/1", "/x"})
    void pathPattern_givenNormalPath_shouldAccept(String path) {
        assertThat(Pattern.matches(InterfaceRouteRules.PATH_PATTERN, path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "api/name",
                // 网络路径引用：HTTP 客户端会把它解析到另一台主机
                "//evil/api",
                "//evil",
                "http://evil/api",
                "/api/na me",
                "/api?x=1"
            })
    void pathPattern_givenPathGatewayCannotMatchOrLeavingSite_shouldReject(String path) {
        assertThat(Pattern.matches(InterfaceRouteRules.PATH_PATTERN, path)).isFalse();
    }

    @Test
    void pathPattern_givenNullOrEmpty_shouldReject() {
        assertThat(Pattern.matches(InterfaceRouteRules.PATH_PATTERN, "")).isFalse();
        assertThat(Pattern.matches(InterfaceRouteRules.PATH_PATTERN, "/")).isFalse();
    }

    @Test
    void httpMethodPattern_shouldAcceptOnlySupportedUppercaseMethods() {
        for (String method : new String[] {"GET", "POST", "PUT", "DELETE", "PATCH"}) {
            assertThat(method.matches(InterfaceRouteRules.HTTP_METHOD_PATTERN)).isTrue();
        }
        for (String method : new String[] {"get", "HEAD", "OPTIONS", "FETCH", "GET POST"}) {
            assertThat(method.matches(InterfaceRouteRules.HTTP_METHOD_PATTERN)).isFalse();
        }
    }
}
