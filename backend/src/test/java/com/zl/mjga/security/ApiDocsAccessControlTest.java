package com.zl.mjga.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 接口文档的访问控制测试：文档会完整列出所有管理接口，只能在开发/测试环境匿名访问
 *
 * @author roc
 * @since 2026/12/4
 */
@WebMvcTest(value = {SignController.class})
@Import({WebSecurityConfig.class, HttpFireWallConfig.class})
class ApiDocsAccessControlTest {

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
    void givenNoDevOrTestProfile_shouldRejectAnonymousAccessToApiDocs() throws Exception {
        // 非 dev/test 环境：接口文档不得对外匿名开放
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/v3/api-docs/interfaces")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/swagger-ui.html")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/doc.html")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/webjars/swagger-ui/index.html")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser
    void givenNoDevOrTestProfile_shouldAllowAuthenticatedAccessToApiDocs() throws Exception {
        // 切片里没有 springdoc 的处理器，状态码取决于兜底处理；这里只关心请求没有被安全链拒绝
        MvcResult result = mockMvc.perform(get("/v3/api-docs")).andReturn();
        assertThat(result.getResponse().getStatus())
                .isNotIn(HttpStatus.UNAUTHORIZED.value(), HttpStatus.FORBIDDEN.value());
    }
}
