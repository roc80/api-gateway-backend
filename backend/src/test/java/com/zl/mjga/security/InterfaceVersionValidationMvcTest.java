package com.zl.mjga.security;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zl.mjga.controller.InterfaceVersionController;
import com.zl.mjga.exception.GlobalExceptionHandler;
import com.zl.mjga.service.InterfaceCallReportServiceImpl;
import com.zl.mjga.service.InterfaceQueryServiceImpl;
import com.zl.mjga.service.InterfaceVersionService;
import com.zl.mjga.service.UserAuthServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 接口版本"方法 + 路径"入参校验测试：网关按字面值匹配，写进库的值必须是网关能匹配到、且留在站内的形式
 *
 * @author roc
 * @since 2026/12/5
 */
@WebMvcTest(value = {InterfaceVersionController.class})
@Import({GlobalExceptionHandler.class})
@WithMockUser
class InterfaceVersionValidationMvcTest {

    // @DubboService 会被 Dubbo 注册进 WebMvcTest 切片，mock 实现类以隔离其构造依赖
    @MockBean private UserAuthServiceImpl userAuthServiceImpl;

    @MockBean private InterfaceQueryServiceImpl interfaceQueryServiceImpl;

    @MockBean private InterfaceCallReportServiceImpl interfaceCallReportService;

    @MockBean private InterfaceVersionService interfaceVersionService;

    @Autowired private MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(
            strings = {"//evil/api", "http://evil/api", "api/name", "/api/na me", "/", "api//x"})
    void createVersion_givenPathGatewayCannotMatchSafely_shouldReturn400(String path)
            throws Exception {
        mockMvc.perform(
                        post("/interfaces/versions")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"apiId\":1,\"version\":\"v1\",\"httpMethod\":\"POST\","
                                                + "\"path\":"
                                                + jsonString(path)
                                                + "}"))
                .andExpect(status().isBadRequest());

        verify(interfaceVersionService, never()).createInterfaceVersion(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"post", "get", "HEAD", "FETCH", "GET,POST"})
    void createVersion_givenUnsupportedHttpMethod_shouldReturn400(String httpMethod)
            throws Exception {
        mockMvc.perform(
                        post("/interfaces/versions")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"apiId\":1,\"version\":\"v1\",\"httpMethod\":"
                                                + jsonString(httpMethod)
                                                + ",\"path\":\"/api/name\"}"))
                .andExpect(status().isBadRequest());

        verify(interfaceVersionService, never()).createInterfaceVersion(any());
    }

    @Test
    void createVersion_givenValidMethodAndPath_shouldReachService() throws Exception {
        when(interfaceVersionService.createInterfaceVersion(any())).thenReturn(null);

        mockMvc.perform(
                        post("/interfaces/versions")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"apiId\":1,\"version\":\"v1\",\"httpMethod\":\"DELETE\","
                                                + "\"path\":\"/api/items/id\"}"))
                .andExpect(status().isOk());

        verify(interfaceVersionService).createInterfaceVersion(any());
    }

    @Test
    void updateVersion_givenNetworkPathReference_shouldReturn400() throws Exception {
        // 更新是部分更新：path 为 null 表示不修改，合法；给了值就必须合法
        mockMvc.perform(
                        post("/interfaces/versions/5")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"path\":\"//evil/api\"}"))
                .andExpect(status().isBadRequest());

        verify(interfaceVersionService, never()).updateInterfaceVersion(any(), any());
    }

    @Test
    void updateVersion_givenLowercaseMethod_shouldReturn400WithMessage() throws Exception {
        mockMvc.perform(
                        post("/interfaces/versions/5")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"httpMethod\":\"post\"}"))
                .andExpect(status().isBadRequest())
                // 现有的参数校验处理器把整段校验异常信息放进 detail，这里只断言其中带上了规则说明
                .andExpect(
                        jsonPath("$.detail")
                                .value(
                                        org.hamcrest.Matchers.containsString(
                                                "HTTP请求方法仅支持 GET/POST/PUT/DELETE/PATCH")));
    }

    private static String jsonString(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
