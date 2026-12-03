package com.zl.mjga.integration.mvc;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.zl.mjga.config.security.HttpFireWallConfig;
import com.zl.mjga.controller.UserRolePermissionController;
import com.zl.mjga.dto.PageRequestDto;
import com.zl.mjga.dto.PageResponseDto;
import com.zl.mjga.dto.urp.RoleQueryDto;
import com.zl.mjga.exception.GlobalExceptionHandler;
import com.zl.mjga.repository.PermissionRepository;
import com.zl.mjga.repository.RoleRepository;
import com.zl.mjga.repository.UserRepository;
import com.zl.mjga.service.InterfaceCallReportServiceImpl;
import com.zl.mjga.service.InterfaceQueryServiceImpl;
import com.zl.mjga.service.UserAuthServiceImpl;
import com.zl.mjga.service.UserRolePermissionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 分页参数经 query string 绑定的边界测试：缺省时落到默认页大小，非法值返回 400 而不是进入 SQL
 *
 * @author roc
 * @since 2026/12/3
 */
@WebMvcTest(value = {UserRolePermissionController.class})
@Import({HttpFireWallConfig.class, GlobalExceptionHandler.class})
class PageRequestBindingMvcTest {

    // @DubboService 会被 Dubbo 注册进 WebMvcTest 切片，mock 实现类以隔离其构造依赖
    @MockBean private UserAuthServiceImpl userAuthServiceImpl;

    @MockBean private InterfaceQueryServiceImpl interfaceQueryServiceImpl;

    @MockBean private InterfaceCallReportServiceImpl interfaceCallReportService;

    @MockBean private UserRolePermissionService userRolePermissionService;

    @Autowired private MockMvc mockMvc;

    @MockBean private UserRepository userRepository;

    @MockBean private RoleRepository roleRepository;

    @MockBean private PermissionRepository permissionRepository;

    @Test
    @WithMockUser
    void pageQueryRole_givenNoPagingParams_shouldQueryWithDefaultPageSize() throws Exception {
        PageRequestDto<?> defaultPaging = PageRequestDto.of(0, PageRequestDto.DEFAULT_SIZE);
        when(userRolePermissionService.pageQueryRoleAgg(defaultPaging, new RoleQueryDto()))
                .thenReturn(new PageResponseDto<>(0, null));

        mockMvc.perform(get("/urp/roles")).andExpect(status().isOk());

        // 以前不带 size 会以 size=0 进入 SQL（LIMIT 0），列表接口对缺省调用方恒为空
        org.mockito.Mockito.verify(userRolePermissionService)
                .pageQueryRoleAgg(defaultPaging, new RoleQueryDto());
    }

    @Test
    @WithMockUser
    void pageQueryRole_givenZeroSize_shouldReturn400WithoutQuerying() throws Exception {
        mockMvc.perform(get("/urp/roles?page=0&size=0")).andExpect(status().isBadRequest());

        verifyNoInteractions(userRolePermissionService);
    }

    @Test
    @WithMockUser
    void pageQueryRole_givenNegativePage_shouldReturn400WithoutQuerying() throws Exception {
        mockMvc.perform(get("/urp/roles?page=-1&size=10")).andExpect(status().isBadRequest());

        verifyNoInteractions(userRolePermissionService);
    }
}
