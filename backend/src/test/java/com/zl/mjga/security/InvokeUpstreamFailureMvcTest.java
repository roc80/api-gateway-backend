package com.zl.mjga.security;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zl.mjga.client.GatewayApiClient;
import com.zl.mjga.config.security.HttpFireWallConfig;
import com.zl.mjga.controller.InterfaceController;
import com.zl.mjga.dto.api.InterfaceDto;
import com.zl.mjga.exception.GatewayInvocationException;
import com.zl.mjga.exception.GlobalExceptionHandler;
import com.zl.mjga.repository.RoleRepository;
import com.zl.mjga.repository.UserRepository;
import com.zl.mjga.service.InterfaceCallLogService;
import com.zl.mjga.service.InterfaceCallReportServiceImpl;
import com.zl.mjga.service.InterfaceQueryServiceImpl;
import com.zl.mjga.service.InterfaceService;
import com.zl.mjga.service.InterfaceVersionService;
import com.zl.mjga.service.UserAuthServiceImpl;
import org.jooq.generated.api_gateway.tables.pojos.ApiInterfaceVersion;
import org.jooq.generated.api_gateway.tables.pojos.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 在线调用接口的上游失败测试：网关拒绝或不可达时返回可解释的 4xx/502，而不是兜底的 500
 *
 * @author roc
 * @since 2026/12/4
 */
@WebMvcTest(value = {InterfaceController.class})
@Import({HttpFireWallConfig.class, GlobalExceptionHandler.class})
@WithMockUser
class InvokeUpstreamFailureMvcTest {

    private static final String INVOKE_BODY = "{\"username\":\"dave\"}";

    // @DubboService 会被 Dubbo 注册进 WebMvcTest 切片，mock 实现类以隔离其构造依赖
    @MockBean private UserAuthServiceImpl userAuthServiceImpl;

    @MockBean private InterfaceQueryServiceImpl interfaceQueryServiceImpl;

    @MockBean private InterfaceCallReportServiceImpl interfaceCallReportService;

    @MockBean private InterfaceService interfaceService;

    @MockBean private InterfaceVersionService interfaceVersionService;

    @MockBean private InterfaceCallLogService interfaceCallLogService;

    @MockBean private GatewayApiClient gatewayApiClient;

    @MockBean private UserRepository userRepository;

    @MockBean private RoleRepository roleRepository;

    @Autowired private MockMvc mockMvc;

    @BeforeEach
    void stubEnabledInvocableInterface() {
        User me = new User();
        me.setId(1L);
        me.setUsername("user");
        me.setAccessKey("ak-invoke");
        me.setSecretKey("sk-invoke");
        when(userRepository.fetchOneByUsername(anyString())).thenReturn(me);
        when(interfaceService.getInterfaceById(1L))
                .thenReturn(
                        new InterfaceDto(
                                1L,
                                "模拟用户名接口",
                                "mock-name-api",
                                null,
                                true,
                                "mock",
                                "platform",
                                null,
                                null));
        ApiInterfaceVersion currentVersion = new ApiInterfaceVersion();
        currentVersion.setId(7L);
        currentVersion.setApiId(1L);
        currentVersion.setVersion("v1");
        currentVersion.setIsCurrent(true);
        currentVersion.setHttpMethod("POST");
        currentVersion.setPath("/api/name");
        when(interfaceVersionService.fetchCurrentVersion(1L)).thenReturn(currentVersion);
    }

    @Test
    void givenGatewayRejectsInvocation_shouldReturn400ExplainingUpstreamStatus() throws Exception {
        // 例如接口在网关侧已不可调用（404）、调用方被禁用（403）
        when(gatewayApiClient.postForBody(
                        anyString(), anyString(), eq("ak-invoke"), eq("sk-invoke")))
                .thenThrow(new GatewayInvocationException(HttpStatus.NOT_FOUND, "", null));

        mockMvc.perform(invokeRequest())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("调用失败，网关返回 404"));
    }

    @Test
    void givenDownstreamServerError_shouldReturn502() throws Exception {
        when(gatewayApiClient.postForBody(
                        anyString(), anyString(), eq("ak-invoke"), eq("sk-invoke")))
                .thenThrow(
                        new GatewayInvocationException(
                                HttpStatus.BAD_GATEWAY, "{\"msg\":\"bad gateway\"}", null));

        mockMvc.perform(invokeRequest())
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail").value("调用失败，网关返回 502：{\"msg\":\"bad gateway\"}"));
    }

    @Test
    void givenGatewayUnreachable_shouldReturn502WithRetryHint() throws Exception {
        when(gatewayApiClient.postForBody(
                        anyString(), anyString(), eq("ak-invoke"), eq("sk-invoke")))
                .thenThrow(new GatewayInvocationException(null, "Connection refused", null));

        mockMvc.perform(invokeRequest())
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail").value("网关暂时不可用，请稍后重试"));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
            invokeRequest() {
        return post("/interfaces/invoke/1")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(INVOKE_BODY);
    }
}
