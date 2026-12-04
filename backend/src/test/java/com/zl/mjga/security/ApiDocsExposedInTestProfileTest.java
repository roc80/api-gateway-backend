package com.zl.mjga.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.zl.mjga.config.security.HttpFireWallConfig;
import com.zl.mjga.config.security.Jwt;
import com.zl.mjga.config.security.UserDetailsServiceImpl;
import com.zl.mjga.config.security.WebSecurityConfig;
import com.zl.mjga.controller.SignController;
import com.zl.mjga.service.InterfaceCallReportServiceImpl;
import com.zl.mjga.service.InterfaceQueryServiceImpl;
import com.zl.mjga.service.SignService;
import com.zl.mjga.service.UserAuthServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * 开发/测试环境下接口文档保持匿名可访问（与原先的行为一致）
 *
 * @author roc
 * @since 2026/12/4
 */
@WebMvcTest(value = {SignController.class})
@Import({WebSecurityConfig.class, HttpFireWallConfig.class})
@ActiveProfiles("test")
class ApiDocsExposedInTestProfileTest {

    // @DubboService 会被 Dubbo 注册进 WebMvcTest 切片，mock 实现类以隔离其构造依赖
    @MockBean private UserAuthServiceImpl userAuthServiceImpl;

    @MockBean private InterfaceQueryServiceImpl interfaceQueryServiceImpl;

    @MockBean private InterfaceCallReportServiceImpl interfaceCallReportService;

    @MockBean private SignService signService;

    @MockBean private Jwt jwt;

    @MockBean private UserDetailsServiceImpl userDetailsService;

    @Autowired private MockMvc mockMvc;

    @Test
    @WithAnonymousUser
    void givenTestProfile_shouldExposeApiDocsAnonymously() throws Exception {
        assertNotBlockedBySecurity(get("/v3/api-docs"));
        assertNotBlockedBySecurity(get("/doc.html"));
        assertNotBlockedBySecurity(get("/swagger-ui/index.html"));
    }

    /** 切片里没有 springdoc 的处理器，状态码取决于兜底处理；这里只关心请求没有被安全链拒绝 */
    private void assertNotBlockedBySecurity(MockHttpServletRequestBuilder request)
            throws Exception {
        MvcResult result = mockMvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus())
                .isNotIn(HttpStatus.UNAUTHORIZED.value(), HttpStatus.FORBIDDEN.value());
    }
}
