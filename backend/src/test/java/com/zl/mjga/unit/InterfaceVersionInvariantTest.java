package com.zl.mjga.unit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zl.mjga.dto.api.InterfaceVersionCreateDto;
import com.zl.mjga.dto.api.InterfaceVersionUpdateDto;
import com.zl.mjga.exception.BusinessException;
import com.zl.mjga.repository.api.InterfaceRepository;
import com.zl.mjga.repository.api.InterfaceVersionRepository;
import com.zl.mjga.service.InterfaceVersionService;
import org.jooq.generated.api_gateway.tables.pojos.ApiInterface;
import org.jooq.generated.api_gateway.tables.pojos.ApiInterfaceVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 版本不变量测试：版本被设为当前版本时，同接口内 current 唯一，且不与其它可路由的当前版本撞方法 + 路径
 *
 * @author roc
 * @since 2026/12/4
 */
@ExtendWith(MockitoExtension.class)
class InterfaceVersionInvariantTest {

    private static final Long API_ID = 1L;

    @Mock private InterfaceVersionRepository interfaceVersionRepository;

    @Mock private InterfaceRepository interfaceRepository;

    private InterfaceVersionService interfaceVersionService;

    @BeforeEach
    void setUp() {
        interfaceVersionService =
                new InterfaceVersionService(interfaceVersionRepository, interfaceRepository);
    }

    /** 新增版本前置校验：父接口存在，且版本号未被占用 */
    private void stubCreatableVersion() {
        when(interfaceRepository.findById(API_ID)).thenReturn(new ApiInterface());
        when(interfaceVersionRepository.findByApiIdAndVersion(API_ID, "v2")).thenReturn(null);
    }

    @Test
    void createVersion_givenCurrentAndPathFree_shouldDemoteOtherCurrentVersions() {
        stubCreatableVersion();
        when(interfaceVersionRepository.existsOtherInvocableCurrent("POST", "/api/free", null))
                .thenReturn(false);

        interfaceVersionService.createInterfaceVersion(currentVersionDto("v2", "/api/free"));

        // 原先新增 current 版本不会动已有的 current 版本：接口下出现两个"当前版本"
        verify(interfaceVersionRepository).clearCurrentExcept(API_ID, null);
        verify(interfaceVersionRepository).insert(any(ApiInterfaceVersion.class));
    }

    @Test
    void createVersion_givenCurrentButPathTaken_shouldRejectWithoutWriting() {
        stubCreatableVersion();
        when(interfaceVersionRepository.existsOtherInvocableCurrent("POST", "/api/taken", null))
                .thenReturn(true);

        assertThatThrownBy(
                        () ->
                                interfaceVersionService.createInterfaceVersion(
                                        currentVersionDto("v2", "/api/taken")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已被占用");
        verify(interfaceVersionRepository, never()).insert(any(ApiInterfaceVersion.class));
        verify(interfaceVersionRepository, never()).clearCurrentExcept(anyLong(), any());
    }

    @Test
    void createVersion_givenNonCurrentVersion_shouldNotTouchCurrentVersions() {
        stubCreatableVersion();
        InterfaceVersionCreateDto nonCurrent =
                new InterfaceVersionCreateDto(
                        API_ID,
                        "v2",
                        false,
                        "POST",
                        "/api/anything",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null);

        interfaceVersionService.createInterfaceVersion(nonCurrent);

        // 非当前版本不参与路由：不占用路径，也不影响已有的当前版本
        verify(interfaceVersionRepository, never())
                .existsOtherInvocableCurrent(anyString(), anyString(), any());
        verify(interfaceVersionRepository, never()).clearCurrentExcept(anyLong(), any());
    }

    @Test
    void updateVersion_givenPromotedToCurrent_shouldDemoteOtherCurrentVersions() {
        ApiInterfaceVersion version = storedVersion(7L, false);
        when(interfaceVersionRepository.fetchOneById(7L)).thenReturn(version);
        when(interfaceVersionRepository.existsOtherInvocableCurrent("POST", "/api/promoted", 7L))
                .thenReturn(false);

        interfaceVersionService.updateInterfaceVersion(
                7L,
                new InterfaceVersionUpdateDto(
                        true,
                        "POST",
                        "/api/promoted",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));

        assertThatVersionIs(version, true, "/api/promoted");
        verify(interfaceVersionRepository).clearCurrentExcept(API_ID, 7L);
        verify(interfaceVersionRepository).update(version);
    }

    @Test
    void updateVersion_givenCurrentVersionMovedOntoOccupiedPath_shouldRejectWithoutWriting() {
        ApiInterfaceVersion version = storedVersion(7L, true);
        when(interfaceVersionRepository.fetchOneById(7L)).thenReturn(version);
        when(interfaceVersionRepository.existsOtherInvocableCurrent("GET", "/api/taken", 7L))
                .thenReturn(true);

        assertThatThrownBy(
                        () ->
                                interfaceVersionService.updateInterfaceVersion(
                                        7L,
                                        new InterfaceVersionUpdateDto(
                                                null,
                                                "GET",
                                                "/api/taken",
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null,
                                                null)))
                .isInstanceOf(BusinessException.class);
        verify(interfaceVersionRepository, never()).update(any(ApiInterfaceVersion.class));
        verify(interfaceVersionRepository, never()).clearCurrentExcept(anyLong(), any());
    }

    @Test
    void updateVersion_givenNonCurrentVersionStaysNonCurrent_shouldNotCheckInvariants() {
        ApiInterfaceVersion version = storedVersion(7L, false);
        when(interfaceVersionRepository.fetchOneById(7L)).thenReturn(version);

        interfaceVersionService.updateInterfaceVersion(
                7L,
                new InterfaceVersionUpdateDto(
                        null,
                        "GET",
                        "/api/taken-by-someone-else",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));

        verify(interfaceVersionRepository, never())
                .existsOtherInvocableCurrent(anyString(), anyString(), any());
        verify(interfaceVersionRepository).update(version);
    }

    private static InterfaceVersionCreateDto currentVersionDto(String version, String path) {
        return new InterfaceVersionCreateDto(
                API_ID, version, true, "POST", path, null, null, null, null, null, null, null,
                null);
    }

    private static ApiInterfaceVersion storedVersion(Long id, boolean current) {
        return new ApiInterfaceVersion()
                .setId(id)
                .setApiId(API_ID)
                .setVersion("v1")
                .setIsCurrent(current)
                .setHttpMethod("POST")
                .setPath("/api/original");
    }

    private static void assertThatVersionIs(
            ApiInterfaceVersion version, boolean current, String path) {
        org.assertj.core.api.Assertions.assertThat(version.getIsCurrent()).isEqualTo(current);
        org.assertj.core.api.Assertions.assertThat(version.getPath()).isEqualTo(path);
    }
}
