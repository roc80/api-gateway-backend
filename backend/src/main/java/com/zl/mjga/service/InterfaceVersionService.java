package com.zl.mjga.service;

import com.zl.mjga.dto.PageRequestDto;
import com.zl.mjga.dto.PageResponseDto;
import com.zl.mjga.dto.api.InterfaceVersionBatchDeleteDto;
import com.zl.mjga.dto.api.InterfaceVersionCreateDto;
import com.zl.mjga.dto.api.InterfaceVersionDto;
import com.zl.mjga.dto.api.InterfaceVersionQueryDto;
import com.zl.mjga.dto.api.InterfaceVersionUpdateDto;
import com.zl.mjga.exception.BusinessException;
import com.zl.mjga.repository.api.InterfaceRepository;
import com.zl.mjga.repository.api.InterfaceVersionRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jooq.generated.api_gateway.tables.pojos.ApiInterface;
import org.jooq.generated.api_gateway.tables.pojos.ApiInterfaceVersion;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * @author roc
 * @since 2025/12/31 17:17
 */
@Service
@RequiredArgsConstructor
public class InterfaceVersionService {

    private final InterfaceVersionRepository interfaceVersionRepository;
    private final InterfaceRepository interfaceRepository;

    public InterfaceVersionDto getInterfaceVersionById(
            @Positive(message = "接口版本ID必须为正整数") Long id) {
        ApiInterfaceVersion entity = interfaceVersionRepository.findById(id);
        if (entity == null) {
            throw new IllegalArgumentException(id + "对应的接口版本不存在");
        }
        return InterfaceVersionDto.fromEntity(entity);
    }

    public PageResponseDto<List<InterfaceVersionDto>> searchInterfaceVersion(
            @Valid PageRequestDto<InterfaceVersionQueryDto> pageRequestDto) {
        List<ApiInterfaceVersion> entities =
                interfaceVersionRepository.fetchByPageRequestDto(pageRequestDto);
        long total = interfaceVersionRepository.countByQueryDto(pageRequestDto.getRequest());
        return PageResponseDto.fromEntities(total, entities, InterfaceVersionDto::fromEntity);
    }

    @Transactional(rollbackFor = Throwable.class)
    public InterfaceVersionDto createInterfaceVersion(
            @Valid InterfaceVersionCreateDto interfaceVersionCreateDto) {
        Long apiId = interfaceVersionCreateDto.apiId();
        String apiVersion = interfaceVersionCreateDto.version();
        validateInterfaceVersion(apiId, apiVersion);

        ApiInterfaceVersion entity = interfaceVersionCreateDto.toEntity();
        applyCurrentVersionInvariants(entity);
        interfaceVersionRepository.insert(entity);
        return InterfaceVersionDto.fromEntity(entity);
    }

    /** 查询接口的当前版本；不存在抛业务异常（在线调用按 apiId 解析路径使用） */
    public ApiInterfaceVersion fetchCurrentVersion(Long apiId) {
        ApiInterfaceVersion version = interfaceVersionRepository.fetchCurrentByApiId(apiId);
        if (version == null) {
            throw new BusinessException(apiId + "对应的接口没有当前版本");
        }
        return version;
    }

    /** 校验数据库中的约束 */
    private void validateInterfaceVersion(Long apiId, String apiVersion) {
        ApiInterface interfaceEntity = interfaceRepository.findById(apiId);
        if (interfaceEntity == null) {
            throw new IllegalArgumentException("接口id: " + apiId + "不存在");
        }
        ApiInterfaceVersion interfaceVersionEntity =
                interfaceVersionRepository.findByApiIdAndVersion(apiId, apiVersion);
        if (interfaceVersionEntity != null) {
            throw new IllegalArgumentException("接口id: " + apiId + "接口版本: " + apiVersion + "已存在");
        }
    }

    @Transactional(rollbackFor = Throwable.class)
    public InterfaceVersionDto updateInterfaceVersion(
            @Positive(message = "接口版本ID必须为正整数") Long id,
            @Valid InterfaceVersionUpdateDto interfaceVersionUpdateDto) {
        ApiInterfaceVersion entity = interfaceVersionRepository.fetchOneById(id);
        if (entity == null) {
            throw new IllegalArgumentException("id: " + id + " 不存在");
        }
        interfaceVersionUpdateDto.applyTo(entity);
        applyCurrentVersionInvariants(entity);
        interfaceVersionRepository.update(entity);
        return InterfaceVersionDto.fromEntity(entity);
    }

    public void deleteInterfaceVersion(@Positive(message = "接口版本ID必须为正整数") Long id) {
        interfaceVersionRepository.logicDelete(id);
    }

    public void batchDeleteInterfaceVersion(@Valid InterfaceVersionBatchDeleteDto batchDeleteDto) {
        interfaceVersionRepository.logicDelete(batchDeleteDto.ids());
    }

    /**
     * 维护网关路由所依赖的两个不变量。网关用"接口的当前版本"（在线调用）和"方法 + 路径的当前版本"（转发前校验）来定位路由， 这两种查找都假定最多命中一行；出现第二个 current
     * 版本后，查找会抛 TooManyRowsException，对应路径的请求全部失败。
     *
     * <p>版本被设为当前版本时：同一接口下其它版本不再是当前版本；不能与其它可路由的当前版本撞方法 + 路径。
     */
    private void applyCurrentVersionInvariants(ApiInterfaceVersion version) {
        if (!Boolean.TRUE.equals(version.getIsCurrent())) {
            return;
        }
        boolean pathTaken =
                interfaceVersionRepository.existsOtherInvocableCurrent(
                        version.getHttpMethod(), version.getPath(), version.getId());
        if (pathTaken) {
            throw new BusinessException(
                    "请求方法与路径已被占用: " + version.getHttpMethod() + " " + version.getPath());
        }
        interfaceVersionRepository.clearCurrentExcept(version.getApiId(), version.getId());
    }
}
