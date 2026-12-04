package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zl.mjga.dto.api.InterfaceUpdateDto;
import com.zl.mjga.dto.api.InterfaceVersionCreateDto;
import com.zl.mjga.dto.api.InterfaceVersionUpdateDto;
import com.zl.mjga.repository.api.InterfaceRepository;
import com.zl.mjga.repository.api.InterfaceVersionRepository;
import com.zl.mjga.service.InterfaceService;
import com.zl.mjga.service.InterfaceVersionService;
import org.jooq.generated.api_gateway.tables.pojos.ApiInterface;
import org.jooq.generated.api_gateway.tables.pojos.ApiInterfaceVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 逻辑删除一致性测试：已删除的接口/版本对读、写、挂载来说都应当等同于"不存在"
 *
 * @author roc
 * @since 2026/12/4
 */
@ExtendWith(MockitoExtension.class)
class InterfaceLogicalDeleteConsistencyTest {

    private static final Long DELETED_INTERFACE_ID = 2L;

    private static final Long DELETED_VERSION_ID = 12L;

    @Mock private InterfaceRepository interfaceRepository;

    @Mock private InterfaceVersionRepository interfaceVersionRepository;

    private InterfaceService interfaceService;

    private InterfaceVersionService interfaceVersionService;

    @BeforeEach
    void setUp() {
        interfaceService = new InterfaceService(interfaceRepository, interfaceVersionRepository);
        interfaceVersionService =
                new InterfaceVersionService(interfaceVersionRepository, interfaceRepository);
    }

    @Test
    void getInterfaceById_givenDeletedInterface_shouldReportNotFound() {
        when(interfaceRepository.fetchOneById(DELETED_INTERFACE_ID))
                .thenReturn(new ApiInterface().setId(DELETED_INTERFACE_ID).setDeleted(true));

        // 原先只判断是否为 null：已删除的接口照样能被查出来，也能继续被调用
        assertThatThrownBy(() -> interfaceService.getInterfaceById(DELETED_INTERFACE_ID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不存在");
    }

    @Test
    void updateInterface_givenDeletedInterface_shouldRejectWithoutWriting() {
        when(interfaceRepository.fetchOneById(DELETED_INTERFACE_ID))
                .thenReturn(new ApiInterface().setDeleted(true));

        assertThatThrownBy(
                        () ->
                                interfaceService.updateInterface(
                                        DELETED_INTERFACE_ID,
                                        new InterfaceUpdateDto("new", null, null)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(interfaceRepository, never()).update(any(ApiInterface.class));
    }

    @Test
    void updateEnabled_givenDeletedInterface_shouldRejectWithoutWriting() {
        when(interfaceRepository.fetchOneById(DELETED_INTERFACE_ID))
                .thenReturn(new ApiInterface().setDeleted(true));

        // 重新启用一个已删除的接口没有意义：网关不会把请求路由到已删除的接口
        assertThatThrownBy(() -> interfaceService.updateEnabled(DELETED_INTERFACE_ID, true))
                .isInstanceOf(IllegalArgumentException.class);
        verify(interfaceRepository, never()).update(any(ApiInterface.class));
    }

    @Test
    void updateEnabled_givenActiveInterface_shouldUpdate() {
        ApiInterface active = new ApiInterface().setId(1L).setEnabled(false).setDeleted(false);
        when(interfaceRepository.fetchOneById(1L)).thenReturn(active);

        interfaceService.updateEnabled(1L, true);

        assertThat(active.getEnabled()).isTrue();
        verify(interfaceRepository).update(active);
    }

    @Test
    void getInterfaceVersionById_givenDeletedVersion_shouldReportNotFound() {
        when(interfaceVersionRepository.findById(DELETED_VERSION_ID))
                .thenReturn(new ApiInterfaceVersion().setId(DELETED_VERSION_ID).setDeleted(true));

        assertThatThrownBy(
                        () -> interfaceVersionService.getInterfaceVersionById(DELETED_VERSION_ID))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不存在");
    }

    @Test
    void updateInterfaceVersion_givenDeletedVersion_shouldRejectWithoutWriting() {
        when(interfaceVersionRepository.fetchOneById(DELETED_VERSION_ID))
                .thenReturn(new ApiInterfaceVersion().setDeleted(true));

        assertThatThrownBy(
                        () ->
                                interfaceVersionService.updateInterfaceVersion(
                                        DELETED_VERSION_ID,
                                        new InterfaceVersionUpdateDto(
                                                true,
                                                "GET",
                                                "/api/deleted",
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(interfaceVersionRepository, never()).update(any(ApiInterfaceVersion.class));
    }

    @Test
    void createInterfaceVersion_givenDeletedParentInterface_shouldRejectWithoutWriting() {
        when(interfaceRepository.findById(DELETED_INTERFACE_ID))
                .thenReturn(new ApiInterface().setDeleted(true));

        // 已删除的接口下不应该还能继续新增版本
        assertThatThrownBy(
                        () ->
                                interfaceVersionService.createInterfaceVersion(
                                        new InterfaceVersionCreateDto(
                                                DELETED_INTERFACE_ID,
                                                "v2",
                                                false,
                                                "GET",
                                                "/api/deleted",
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(interfaceVersionRepository, never()).insert(any(ApiInterfaceVersion.class));
    }
}
